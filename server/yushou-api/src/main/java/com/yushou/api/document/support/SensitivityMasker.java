package com.yushou.api.document.support;

import com.yushou.api.document.model.ParseModels.ParseBlock;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 文档/知识库密级脱敏工具（接口文档 2.x 约定）：
 * L3 敏感内容返回前对手机号、邮箱、身份证号脱敏；L1/L2 原样返回。
 */
public final class SensitivityMasker {

    private static final Pattern ID_CARD =
            Pattern.compile("(?<![0-9A-Za-z])(\\d{3})\\d{11}(\\d{3}[0-9Xx])(?![0-9A-Za-z])");
    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)");
    private static final Pattern EMAIL =
            Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*(@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    private SensitivityMasker() {
    }

    public static boolean isSensitive(String level) {
        return "L3".equalsIgnoreCase(level);
    }

    public static String maskIfSensitive(String content, String level) {
        if (content == null || !isSensitive(level)) {
            return content;
        }
        String masked = ID_CARD.matcher(content).replaceAll("$1***********$2");
        masked = MOBILE.matcher(masked).replaceAll("$1****$2");
        masked = EMAIL.matcher(masked).replaceAll("$1***$2");
        return masked;
    }

    public static String mask(String content) {
        return maskIfSensitive(content, "L3");
    }

    /** 取两个密级中的较高者（null 视为 L2），用于切片/知识库有效密级计算 */
    public static String maxLevel(String a, String b) {
        String left = a == null ? "L2" : a;
        String right = b == null ? "L2" : b;
        return rank(left) >= rank(right) ? left : right;
    }

    public static int rank(String level) {
        if ("L3".equalsIgnoreCase(level)) {
            return 3;
        }
        if ("L1".equalsIgnoreCase(level)) {
            return 1;
        }
        return 2;
    }

    /** 按需对解析块的文本、章节路径与表格内容做脱敏；mask=false 时原样返回 */
    public static List<ParseBlock> maskBlocks(List<ParseBlock> blocks, boolean mask) {
        if (blocks == null || blocks.isEmpty() || !mask) {
            return blocks == null ? List.of() : blocks;
        }
        List<ParseBlock> result = new ArrayList<>(blocks.size());
        for (ParseBlock block : blocks) {
            if (block == null) {
                continue;
            }
            result.add(new ParseBlock(
                    block.blockId(),
                    block.blockType(),
                    block.pageNo(),
                    mask(block.sectionPath()),
                    mask(block.text()),
                    block.confidence(),
                    maskTable(block.table())));
        }
        return result;
    }

    /** 引用列表脱敏：对 quote / sectionPath / documentName 中的敏感信息做脱敏，其余字段原样保留 */
    public static List<java.util.Map<String, Object>> maskCitations(List<java.util.Map<String, Object>> citations) {
        if (citations == null || citations.isEmpty()) {
            return List.of();
        }
        List<java.util.Map<String, Object>> result = new ArrayList<>(citations.size());
        for (java.util.Map<String, Object> citation : citations) {
            java.util.Map<String, Object> copy = new java.util.LinkedHashMap<>();
            if (citation != null) {
                for (java.util.Map.Entry<String, Object> e : citation.entrySet()) {
                    Object value = e.getValue();
                    if (value instanceof String s && ("quote".equals(e.getKey())
                            || "sectionPath".equals(e.getKey()) || "documentName".equals(e.getKey()))) {
                        copy.put(e.getKey(), mask(s));
                    } else {
                        copy.put(e.getKey(), value);
                    }
                }
            }
            result.add(copy);
        }
        return result;
    }

    private static List<List<String>> maskTable(List<List<String>> table) {
        if (table == null) {
            return null;
        }
        List<List<String>> rows = new ArrayList<>(table.size());
        for (List<String> row : table) {
            if (row == null) {
                rows.add(null);
                continue;
            }
            List<String> cells = new ArrayList<>(row.size());
            for (String cell : row) {
                cells.add(mask(cell));
            }
            rows.add(cells);
        }
        return rows;
    }
}
