package com.yushou.api.document.service;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 8.8 文档初稿文件渲染：默认生成 DOCX（Apache POI）；请求 PDF 时尝试使用本机 CJK 字体渲染，
 * 找不到字体或渲染失败则回退 DOCX（并在任务 outputRefs 中标注 formatFallback=true）。
 */
@Service
public class DraftFileRenderer {

    private static final Logger log = LoggerFactory.getLogger(DraftFileRenderer.class);

    private static final String DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String PDF_MIME = "application/pdf";
    private static final String[] CJK_FONT_CANDIDATES = {
            "C:/Windows/Fonts/simhei.ttf",
            "C:/Windows/Fonts/simsun.ttf",
            "C:/Windows/Fonts/Deng.ttf",
            "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttf",
            "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
            "/usr/share/fonts/truetype/noto/NotoSansCJK-Regular.ttc"
    };

    public record RenderedFile(byte[] bytes, String format, String ext, String mimeType, boolean fallback) {
    }

    public RenderedFile render(String requestedFormat, List<String> paragraphs) {
        List<String> safeParagraphs = paragraphs == null ? List.of() : paragraphs;
        if ("PDF".equals(requestedFormat)) {
            try {
                return new RenderedFile(renderPdf(safeParagraphs), "PDF", "pdf", PDF_MIME, false);
            } catch (Exception e) {
                log.warn("render pdf failed, fallback to docx: {}", e.getMessage());
            }
        }
        try {
            return new RenderedFile(renderDocx(safeParagraphs), "DOCX", "docx", DOCX_MIME, false);
        } catch (Exception e) {
            throw new BizException(ErrorCode.STORAGE_FAILED, "render draft failed: " + e.getMessage());
        }
    }

    private byte[] renderDocx(List<String> paragraphs) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            int index = 0;
            for (String text : paragraphs) {
                if (!StringUtils.hasText(text)) {
                    continue;
                }
                XWPFParagraph p = doc.createParagraph();
                XWPFRun run = p.createRun();
                run.setText(text);
                if (index == 0) {
                    run.setBold(true);
                    run.setFontSize(18);
                    p.setSpacingAfter(240);
                } else {
                    run.setFontSize(11);
                    p.setSpacingAfter(120);
                }
                index++;
            }
            doc.write(out);
            return out.toByteArray();
        }
    }

    private byte[] renderPdf(List<String> paragraphs) throws Exception {
        File fontFile = findCjkFont();
        if (fontFile == null) {
            throw new IllegalStateException("no CJK font available for PDF rendering");
        }
        try (PDDocument pdf = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream();
             InputStream fontIn = new FileInputStream(fontFile)) {
            PDType0Font titleFont = PDType0Font.load(pdf, fontIn, true);
            PDType0Font bodyFont = titleFont;
            PdfCanvas canvas = new PdfCanvas(pdf, titleFont, bodyFont);
            int index = 0;
            for (String text : paragraphs) {
                if (!StringUtils.hasText(text)) {
                    continue;
                }
                if (index == 0) {
                    canvas.writeParagraph(text, 17f, 27f, 18f);
                } else {
                    canvas.writeParagraph(text, 10.5f, 17f, 0f);
                }
                index++;
            }
            canvas.finish();
            pdf.save(out);
            return out.toByteArray();
        }
    }

    private static File findCjkFont() {
        String configured = System.getenv("YUSHOU_PDF_FONT_PATH");
        if (StringUtils.hasText(configured)) {
            File f = new File(configured);
            if (f.isFile() && f.canRead()) {
                return f;
            }
        }
        for (String path : CJK_FONT_CANDIDATES) {
            File f = new File(path);
            if (f.isFile() && f.canRead()) {
                return f;
            }
        }
        return null;
    }

    /** 简化 PDF 排版：按字符数换行、自动分页 */
    private static final class PdfCanvas {
        private final PDDocument pdf;
        private final PDType0Font titleFont;
        private final PDType0Font bodyFont;
        private PDPageContentStream stream;
        private float y;
        private static final float MARGIN_X = 50f;
        private static final float TOP_Y = 780f;
        private static final float BOTTOM_Y = 60f;
        private static final int BODY_CHARS_PER_LINE = 40;
        private static final int TITLE_CHARS_PER_LINE = 24;

        PdfCanvas(PDDocument pdf, PDType0Font titleFont, PDType0Font bodyFont) throws Exception {
            this.pdf = pdf;
            this.titleFont = titleFont;
            this.bodyFont = bodyFont;
            newPage();
        }

        private void newPage() throws Exception {
            if (stream != null) {
                stream.close();
            }
            PDPage page = new PDPage(PDRectangle.A4);
            pdf.addPage(page);
            stream = new PDPageContentStream(pdf, page);
            y = TOP_Y;
        }

        void writeParagraph(String text, float fontSize, float leading, float spaceAfter) throws Exception {
            int charsPerLine = fontSize > 14f ? TITLE_CHARS_PER_LINE : BODY_CHARS_PER_LINE;
            PDType0Font font = fontSize > 14f ? titleFont : bodyFont;
            String normalized = text.replace("\r", "").replace("\n", " ").trim();
            List<String> lines = wrap(normalized, charsPerLine);
            for (String line : lines) {
                ensureSpace(leading);
                stream.beginText();
                stream.setFont(font, fontSize);
                stream.newLineAtOffset(MARGIN_X, y);
                stream.showText(line);
                stream.endText();
                y -= leading;
            }
            y -= spaceAfter;
        }

        private void ensureSpace(float leading) throws Exception {
            if (y < BOTTOM_Y) {
                newPage();
            }
        }

        private static List<String> wrap(String text, int maxChars) {
            List<String> lines = new ArrayList<>();
            if (text == null || text.isEmpty()) {
                return lines;
            }
            int start = 0;
            while (start < text.length()) {
                int end = Math.min(text.length(), start + maxChars);
                lines.add(text.substring(start, end));
                start = end;
            }
            return lines;
        }

        void finish() throws Exception {
            if (stream != null) {
                stream.close();
                stream = null;
            }
        }
    }
}
