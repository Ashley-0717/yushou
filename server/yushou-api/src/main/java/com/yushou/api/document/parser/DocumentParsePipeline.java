package com.yushou.api.document.parser;

import com.yushou.api.document.exception.DocumentParseException;
import com.yushou.api.document.model.ParseModels.ParseBlock;
import com.yushou.api.document.model.ParseModels.ParseOutcome;
import com.yushou.api.document.model.ParseModels.ParseWarning;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hslf.usermodel.HSLFShape;
import org.apache.poi.hslf.usermodel.HSLFSlide;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hslf.usermodel.HSLFTextShape;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * 本地文档解析管道（V1.0）：
 *  - TXT/MD：按标题/列表/段落形成结构块；
 *  - DOCX/DOC、PPTX/PPT、XLSX/XLS：Apache POI 提取段落、表格、幻灯片；
 *  - PDF：PDFBox 按页提取文本层；无文本层的扫描件走“OCR 降级”分支：标记 ocrUsed=true，
 *    生成低置信度 IMAGE 块与 warnings（真实 OCR 服务接入后替换本分支即可，结构不变）；
 *  - IMAGE：OCR 降级，生成低置信度 IMAGE 块与 warnings。
 * 输出块字段：blockId / blockType / pageNo / sectionPath / text / confidence / table。
 */
@Service
public class DocumentParsePipeline {

    public static final String PARSER_VERSION = "local-parser-1.0";
    private static final int MAX_BLOCKS = 3000;
    private static final int MAX_BLOCK_TEXT = 8000;
    private static final int MAX_PDF_OCR_PAGES = 200;
    private static final int MAX_TABLE_ROWS = 500;
    private static final int MAX_TABLE_COLS = 60;

    public ParseOutcome parse(String fileType, InputStream in) {
        long startNanos = System.nanoTime();
        String type = fileType == null ? "" : fileType.trim().toUpperCase(Locale.ROOT);
        Collector collector = new Collector();
        int pageCount;
        boolean ocrUsed = false;
        List<ParseWarning> warnings = new ArrayList<>();
        try {
            switch (type) {
                case "TXT", "MD" -> pageCount = parseText(in, collector, "MD".equals(type));
                case "DOCX" -> pageCount = parseDocx(in, collector);
                case "DOC" -> pageCount = parseDoc(in, collector);
                case "XLSX" -> pageCount = parseWorkbook(new XSSFWorkbook(in), collector);
                case "XLS" -> pageCount = parseWorkbook(new HSSFWorkbook(in), collector);
                case "PPTX" -> pageCount = parsePptx(in, collector);
                case "PPT" -> pageCount = parsePpt(in, collector);
                case "PDF" -> pageCount = parsePdf(in, collector, warnings);
                case "IMAGE" -> {
                    pageCount = 1;
                    ocrUsed = true;
                    addOcrPlaceholder(collector, 1, "0.0000");
                    warnings.add(new ParseWarning(1,
                            "图片文档依赖 OCR 识别，当前环境未接入 OCR 服务，未能提取文字，请人工核对或上传含文本层的版本。"));
                }
                default -> throw new DocumentParseException("unsupported file type: " + type);
            }
        } catch (DocumentParseException e) {
            throw e;
        } catch (Exception e) {
            throw new DocumentParseException("document parse failed: " + safeMessage(e), e);
        }
        // 扫描件 PDF：解析器内已替换为 OCR 占位块并返回 warnings，这里根据块类型判断 ocrUsed
        if (!collector.blocks.isEmpty() && "IMAGE".equals(collector.blocks.get(0).blockType())
                && collector.blocks.get(0).confidence() != null && !"MD".equals(type) && !"TXT".equals(type)
                && !"IMAGE".equals(type)) {
            ocrUsed = true;
        } else if ("PDF".equals(type) && warnings.stream().anyMatch(w -> w.message().contains("OCR"))) {
            ocrUsed = true;
        }
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new ParseOutcome(List.copyOf(collector.blocks), Math.max(0, pageCount), ocrUsed,
                PARSER_VERSION, List.copyOf(warnings), elapsedMs);
    }

    // ------------------------------------------------------------------ TXT / MD

    private int parseText(InputStream in, Collector collector, boolean markdown) throws IOException {
        byte[] bytes = in.readAllBytes();
        String text = decodeText(bytes);
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        StringBuilder paragraph = new StringBuilder();
        boolean firstContentSeen = false;
        for (int lineIdx = 0; lineIdx < lines.length; lineIdx++) {
            String line = lines[lineIdx].strip();
            if (line.isEmpty()) {
                flushParagraph(collector, paragraph, 1);
                continue;
            }
            // MD 与常见 TXT 都会使用 # 标题写法，统一识别
            if (line.matches("^#{1,6}\\s+.+$")) {
                flushParagraph(collector, paragraph, 1);
                int level = 0;
                while (level < line.length() && line.charAt(level) == '#') {
                    level++;
                }
                String heading = line.substring(level).trim();
                collector.addHeading(Math.max(1, level), heading, 1);
                firstContentSeen = true;
                continue;
            }
            if (!markdown && !firstContentSeen && isPlainTitle(line, lines, lineIdx)) {
                flushParagraph(collector, paragraph, 1);
                collector.addHeading(1, line, 1);
                firstContentSeen = true;
                continue;
            }
            if (!markdown && firstContentSeen && isPlainSectionHeading(line)) {
                flushParagraph(collector, paragraph, 1);
                collector.addHeading(2, line, 1);
                continue;
            }
            if (isListLine(line)) {
                flushParagraph(collector, paragraph, 1);
                String item = line.replaceFirst("^([-*+]|\\d+[.)、])\\s*", "").trim();
                collector.add("LIST", 1, "", item, null, null);
                firstContentSeen = true;
                continue;
            }
            if (paragraph.length() > 0) {
                paragraph.append('\n');
            }
            paragraph.append(line);
            firstContentSeen = true;
        }
        flushParagraph(collector, paragraph, 1);
        return 1;
    }

    /** 纯文本首行若较短、无句末标点且后面还有内容，视为文档标题 */
    private static boolean isPlainTitle(String line, String[] lines, int lineIdx) {
        if (line.length() > 40 || hasSentenceEnd(line)) {
            return false;
        }
        for (int i = lineIdx + 1; i < lines.length; i++) {
            if (!lines[i].isBlank()) {
                return true;
            }
        }
        return false;
    }

    /** 纯文本常见章节标题：「一、xxx」「第一章 xxx」「1.1 xxx」等，短且不以句末标点结尾 */
    private static boolean isPlainSectionHeading(String line) {
        if (line.length() > 40 || hasSentenceEnd(line)) {
            return false;
        }
        return line.matches("^[一二三四五六七八九十百]+[、.．]\\s*\\S.*$")
                || line.matches("^第[一二三四五六七八九十百\\d]+[章节条部分]\\s*.*$")
                || line.matches("^\\d+(\\.\\d+)+[、.．]?\\s*\\S.*$");
    }

    private static boolean hasSentenceEnd(String line) {
        char last = line.charAt(line.length() - 1);
        return last == '。' || last == '！' || last == '？' || last == '；'
                || last == '.' || last == '!' || last == '?' || last == ';';
    }

    private static boolean isListLine(String line) {
        return line.matches("^([-*+]|\\d+[.)、])\\s+\\S.*$");
    }

    private static void flushParagraph(Collector collector, StringBuilder paragraph, int pageNo) {
        if (paragraph.length() == 0) {
            return;
        }
        String text = paragraph.toString().trim();
        paragraph.setLength(0);
        if (!text.isEmpty()) {
            collector.add("PARAGRAPH", pageNo, "", text, null, null);
        }
    }

    private static String decodeText(byte[] bytes) {
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        if (utf8.indexOf('\uFFFD') < 0) {
            return utf8.startsWith("\uFEFF") ? utf8.substring(1) : utf8;
        }
        // UTF-8 解码出现非法字符时尝试 GB18030（常见中文 txt）
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT);
        try {
            decoder.decode(ByteBuffer.wrap(bytes));
            return utf8;
        } catch (Exception ignored) {
            return new String(bytes, java.nio.charset.Charset.forName("GB18030"));
        }
    }

    // ------------------------------------------------------------------ DOCX / DOC

    private int parseDocx(InputStream in, Collector collector) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(in)) {
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    handleDocxParagraph(paragraph, collector);
                } else if (element instanceof XWPFTable table) {
                    List<List<String>> rows = new ArrayList<>();
                    for (XWPFTableRow row : table.getRows()) {
                        if (rows.size() >= MAX_TABLE_ROWS) {
                            break;
                        }
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            if (cells.size() >= MAX_TABLE_COLS) {
                                break;
                            }
                            cells.add(cell.getText() == null ? "" : cell.getText().trim());
                        }
                        if (cells.stream().anyMatch(v -> !v.isBlank())) {
                            rows.add(cells);
                        }
                    }
                    if (!rows.isEmpty()) {
                        collector.add("TABLE", 1, "", tableToText(rows), null, rows);
                    }
                }
            }
            int pages = Math.max(1, countDocxPageBreaks(doc));
            return pages;
        }
    }

    private static int countDocxPageBreaks(XWPFDocument doc) {
        int breaks = 0;
        for (XWPFParagraph p : doc.getParagraphs()) {
            String xml = p.getCTP().xmlText();
            int idx = 0;
            while ((idx = xml.indexOf("w:br", idx)) >= 0) {
                int typeIdx = xml.indexOf("w:type=\"page\"", idx);
                if (typeIdx >= 0 && typeIdx - idx < 40) {
                    breaks++;
                }
                idx += 4;
            }
        }
        return breaks + 1;
    }

    private void handleDocxParagraph(XWPFParagraph paragraph, Collector collector) {
        String text = paragraph.getText() == null ? "" : paragraph.getText().trim();
        if (text.isEmpty()) {
            return;
        }
        String style = paragraph.getStyleID() == null ? "" : paragraph.getStyleID().toLowerCase(Locale.ROOT);
        int headingLevel = docxHeadingLevel(style);
        if (headingLevel > 0) {
            boolean title = style.contains("title") || style.contains("标题") && headingLevel >= 9;
            if (title) {
                collector.addHeading(1, text, 1);
            } else {
                collector.addHeading(headingLevel, text, 1);
            }
            return;
        }
        if (paragraph.getNumID() != null || style.contains("list")) {
            collector.add("LIST", 1, "", text, null, null);
            return;
        }
        collector.add("PARAGRAPH", 1, "", text, null, null);
    }

    private static int docxHeadingLevel(String style) {
        if (style.isEmpty()) {
            return 0;
        }
        if ("title".equals(style) || style.equals("标题")) {
            return 1;
        }
        if (style.contains("heading") || style.contains("标题")) {
            for (int i = 0; i < style.length(); i++) {
                char ch = style.charAt(i);
                if (ch >= '1' && ch <= '9') {
                    return ch - '0';
                }
            }
            return 1;
        }
        return 0;
    }

    private int parseDoc(InputStream in, Collector collector) throws IOException {
        try (HWPFDocument doc = new HWPFDocument(in);
             WordExtractor extractor = new WordExtractor(doc)) {
            String text = extractor.getText();
            String[] paragraphs = text == null ? new String[0] : text.split("\\r?\\n");
            StringBuilder current = new StringBuilder();
            for (String raw : paragraphs) {
                String line = raw == null ? "" : raw.strip();
                if (line.isEmpty() || line.matches("^[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]+$")) {
                    flushParagraph(collector, current, 1);
                    continue;
                }
                if (current.length() > 0) {
                    current.append('\n');
                }
                current.append(line);
            }
            flushParagraph(collector, current, 1);
            return 1;
        }
    }

    // ------------------------------------------------------------------ XLSX / XLS

    private int parseWorkbook(Workbook workbook, Collector collector) throws IOException {
        try (workbook) {
            DataFormatter formatter = new DataFormatter(Locale.CHINA);
            int sheetCount = Math.max(1, workbook.getNumberOfSheets());
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                if (sheet == null) {
                    continue;
                }
                List<List<String>> rows = new ArrayList<>();
                for (Row row : sheet) {
                    if (rows.size() >= MAX_TABLE_ROWS) {
                        break;
                    }
                    if (row == null) {
                        continue;
                    }
                    List<String> cells = new ArrayList<>();
                    int lastCell = Math.min(Math.max(row.getLastCellNum(), 0), MAX_TABLE_COLS);
                    for (int c = 0; c < lastCell; c++) {
                        Cell cell = row.getCell(c);
                        cells.add(cell == null ? "" : formatter.formatCellValue(cell).trim());
                    }
                    if (cells.stream().anyMatch(v -> !v.isBlank())) {
                        rows.add(cells);
                    }
                }
                if (!rows.isEmpty()) {
                    collector.add("TABLE", s + 1, sheet.getSheetName(), tableToText(rows), null, rows);
                }
            }
            return sheetCount;
        }
    }

    // ------------------------------------------------------------------ PPTX / PPT

    private int parsePptx(InputStream in, Collector collector) throws IOException {
        try (XMLSlideShow slideShow = new XMLSlideShow(in)) {
            int slideNo = 0;
            for (XSLFSlide slide : slideShow.getSlides()) {
                slideNo++;
                String slideTitle = "";
                // 先找标题，标题同时作为该页的 sectionPath
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTextShape textShape && isTitlePlaceholder(textShape.getPlaceholder())) {
                        String title = textShape.getText() == null ? "" : textShape.getText().strip();
                        if (!title.isEmpty()) {
                            slideTitle = firstLine(title);
                            break;
                        }
                    }
                }
                for (XSLFShape shape : slide.getShapes()) {
                    if (!(shape instanceof XSLFTextShape textShape)) {
                        continue;
                    }
                    String text = textShape.getText() == null ? "" : textShape.getText().strip();
                    if (text.isEmpty()) {
                        continue;
                    }
                    boolean title = isTitlePlaceholder(textShape.getPlaceholder());
                    String[] paragraphs = text.split("\\r?\\n");
                    for (String raw : paragraphs) {
                        String line = raw.strip();
                        if (line.isEmpty()) {
                            continue;
                        }
                        if (title && line.equals(slideTitle)) {
                            collector.add("TITLE", slideNo, slideTitle, line, null, null);
                        } else {
                            collector.add("PARAGRAPH", slideNo, slideTitle, line, null, null);
                        }
                    }
                }
            }
            return slideNo;
        }
    }

    private static boolean isTitlePlaceholder(Placeholder placeholder) {
        return placeholder == Placeholder.TITLE || placeholder == Placeholder.CENTERED_TITLE;
    }

    private static String firstLine(String text) {
        int idx = text.indexOf('\n');
        return (idx > 0 ? text.substring(0, idx) : text).trim();
    }

    private int parsePpt(InputStream in, Collector collector) throws IOException {
        try (HSLFSlideShow slideShow = new HSLFSlideShow(in)) {
            int slideNo = 0;
            for (HSLFSlide slide : slideShow.getSlides()) {
                slideNo++;
                String slideTitle = "";
                for (HSLFShape shape : slide.getShapes()) {
                    if (shape instanceof HSLFTextShape textShape) {
                        String text = textShape.getText() == null ? "" : textShape.getText().strip();
                        if (!text.isEmpty() && slideTitle.isEmpty()) {
                            slideTitle = firstLine(text);
                            break;
                        }
                    }
                }
                for (HSLFShape shape : slide.getShapes()) {
                    if (shape instanceof HSLFTextShape textShape) {
                        String text = textShape.getText() == null ? "" : textShape.getText().strip();
                        if (text.isEmpty()) {
                            continue;
                        }
                        String[] paragraphs = text.split("\\r?\\n");
                        for (String raw : paragraphs) {
                            String line = raw.strip();
                            if (line.isEmpty()) {
                                continue;
                            }
                            if (line.equals(slideTitle)) {
                                collector.add("TITLE", slideNo, slideTitle, line, null, null);
                            } else {
                                collector.add("PARAGRAPH", slideNo, slideTitle, line, null, null);
                            }
                        }
                    }
                }
            }
            return slideNo;
        }
    }

    // ------------------------------------------------------------------ PDF

    private int parsePdf(InputStream in, Collector collector, List<ParseWarning> warnings) throws IOException {
        try (PDDocument pdf = PDDocument.load(in)) {
            int pageCount = pdf.getNumberOfPages();
            if (pageCount <= 0) {
                return 0;
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            int[] scannedPages = new int[]{0};
            for (int p = 1; p <= pageCount; p++) {
                String pageText;
                try {
                    stripper.setStartPage(p);
                    stripper.setEndPage(p);
                    pageText = stripper.getText(pdf);
                } catch (Exception e) {
                    pageText = "";
                }
                String normalized = normalizePdfText(pageText);
                if (normalized.isEmpty()) {
                    scannedPages[0]++;
                    continue;
                }
                for (String piece : splitLongParagraph(normalized, 600)) {
                    collector.add("PARAGRAPH", p, "", piece, null, null);
                }
            }
            // 文本层几乎为空：按扫描件处理（OCR 降级）
            int totalChars = collector.blocks.stream()
                    .filter(b -> !"HEADING".equals(b.blockType()) && !"TITLE".equals(b.blockType()))
                    .mapToInt(b -> b.text() == null ? 0 : b.text().length())
                    .sum();
            if (totalChars < Math.max(5, pageCount * 3) || scannedPages[0] * 2 >= pageCount) {
                collector.blocks.clear();
                List<ParseWarning> ocrWarnings = new ArrayList<>();
                int limit = Math.min(pageCount, MAX_PDF_OCR_PAGES);
                for (int p = 1; p <= limit; p++) {
                    addOcrPlaceholder(collector, p, "0.3000");
                    ocrWarnings.add(new ParseWarning(p,
                            "该页未检测到可提取文本，可能为扫描件；当前环境 OCR 置信度较低，请人工核对。"));
                }
                warnings.clear();
                warnings.addAll(ocrWarnings);
            }
            return pageCount;
        }
    }

    private static String normalizePdfText(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n")) {
            String stripped = line.strip();
            if (stripped.isEmpty()) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
                    out.append('\n');
                }
                continue;
            }
            if (out.length() > 0) {
                char prev = out.charAt(out.length() - 1);
                if (prev != '\n' && !isCjk(prev) || prev != '\n' && stripped.length() > 0 && !isCjk(stripped.charAt(0))) {
                    out.append(' ');
                }
            }
            out.append(stripped);
        }
        return out.toString().replaceAll("[\\t\\x0B\\f]+", " ").replaceAll(" {2,}", " ").trim();
    }

    private static boolean isCjk(char ch) {
        return Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN;
    }

    private static List<String> splitLongParagraph(String text, int maxChars) {
        List<String> pieces = new ArrayList<>();
        if (text.length() <= maxChars) {
            pieces.add(text);
            return pieces;
        }
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxChars);
            if (end < text.length()) {
                int boundary = -1;
                for (int i = end; i > start + maxChars / 2; i--) {
                    char ch = text.charAt(i - 1);
                    if (ch == '。' || ch == '；' || ch == '！' || ch == '？' || ch == '.' || ch == '\n') {
                        boundary = i;
                        break;
                    }
                }
                if (boundary > 0) {
                    end = boundary;
                }
            }
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                pieces.add(piece);
            }
            start = end;
        }
        return pieces;
    }

    private void addOcrPlaceholder(Collector collector, int pageNo, String confidence) {
        collector.add("IMAGE", pageNo, "", "", confidence, null, true);
    }

    // ------------------------------------------------------------------ helpers

    private static String tableToText(List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        for (List<String> row : rows) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) {
                    sb.append(" | ");
                }
                sb.append(row.get(i) == null ? "" : row.get(i));
            }
        }
        return sb.toString();
    }

    private static String safeMessage(Exception e) {
        String msg = e.getMessage();
        if (msg == null) {
            return e.getClass().getSimpleName();
        }
        return msg.length() > 200 ? msg.substring(0, 200) : msg;
    }

    private static String confidence4(double value) {
        DecimalFormat fmt = new DecimalFormat("0.0000", DecimalFormatSymbols.getInstance(Locale.ROOT));
        return fmt.format(Math.max(0d, Math.min(1d, value)));
    }

    /** 解析块收集器：维护 blockId 递增、章节层级（sectionPath）与数量上限 */
    private static final class Collector {
        private final List<ParseBlock> blocks = new ArrayList<>();
        private final Deque<Heading> headings = new ArrayDeque<>();
        private int seq = 0;

        void addHeading(int level, String text, int pageNo) {
            String heading = text == null ? "" : text.trim();
            if (heading.isEmpty()) {
                return;
            }
            while (!headings.isEmpty() && headings.peek().level() >= level) {
                headings.pop();
            }
            headings.push(new Heading(level, heading));
            String section = truncate(currentSection(), 512);
            add("HEADING", pageNo, section, heading, null, null);
        }

        String currentSection() {
            if (headings.isEmpty()) {
                return "";
            }
            List<String> parts = new ArrayList<>();
            headings.descendingIterator().forEachRemaining(h -> parts.add(h.text()));
            return String.join(" > ", parts);
        }

        void add(String type, int pageNo, String sectionPathOverride, String text,
                 String confidence, List<List<String>> table) {
            add(type, pageNo, sectionPathOverride, text, confidence, table, false);
        }

        void add(String type, int pageNo, String sectionPathOverride, String text,
                 String confidence, List<List<String>> table, boolean allowEmptyText) {
            if (blocks.size() >= MAX_BLOCKS) {
                return;
            }
            String body = text == null ? "" : text.trim();
            if (body.isEmpty() && !allowEmptyText) {
                return;
            }
            if (body.length() > MAX_BLOCK_TEXT) {
                body = body.substring(0, MAX_BLOCK_TEXT);
            }
            String section = sectionPathOverride != null && !sectionPathOverride.isEmpty()
                    ? truncate(sectionPathOverride, 512)
                    : truncate(currentSection(), 512);
            seq++;
            blocks.add(new ParseBlock("b" + seq, type, Math.max(0, pageNo), section, body,
                    confidence, table));
        }

        private static String truncate(String value, int max) {
            if (value == null) {
                return "";
            }
            return value.length() <= max ? value : value.substring(0, max);
        }
    }

    private record Heading(int level, String text) {
    }
}
