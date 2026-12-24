package com.yushou.api.knowledge.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.knowledge.dto.ChunkInsert;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.api.knowledge.mapper.DocumentChunkMapper;
import com.yushou.api.knowledge.mapper.DocumentMapper;
import com.yushou.api.knowledge.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.api.knowledge.mapper.KnowledgeBaseMapper;
import com.yushou.api.util.SnowflakeIdGenerator;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 知识库切片与向量化：
 *  - 输入为 document.parse_blocks（解析管道产物，JSONB 数组：{ text/content, pageNo/page, sectionPath, blockType/type }）；
 *  - 每块正文按约 600 字合并/切分，正文为空时退化为文档名切片，保证刚上传未解析的文档也能进入检索；
 *  - 向量由 LocalEmbeddingService 本地生成（1024 维），写入 document_chunk.embedding；
 *  - 重建索引时按新 index_version 写入、成功后原子切换并清理旧版本切片。
 */
@Service
public class KbIndexService {

    private static final int CHUNK_MAX_CHARS = 600;
    private static final int MAX_CHUNKS_PER_DOCUMENT = 500;

    private final DocumentChunkMapper chunkMapper;
    private final KnowledgeBaseDocumentMapper linkMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final DocumentMapper documentMapper;
    private final LocalEmbeddingService embeddingService;
    private final ObjectMapper objectMapper;

    public KbIndexService(DocumentChunkMapper chunkMapper,
                          KnowledgeBaseDocumentMapper linkMapper,
                          KnowledgeBaseMapper kbMapper,
                          DocumentMapper documentMapper,
                          LocalEmbeddingService embeddingService,
                          ObjectMapper objectMapper) {
        this.chunkMapper = chunkMapper;
        this.linkMapper = linkMapper;
        this.kbMapper = kbMapper;
        this.documentMapper = documentMapper;
        this.embeddingService = embeddingService;
        this.objectMapper = objectMapper;
    }

    /**
     * 为某一文档在指定知识库下生成切片并写入库（调用方负责创建关联与更新关联状态）。
     *
     * @return 写入的切片数
     */
    public int insertChunks(KnowledgeBase kb, Document doc, int indexVersion) {
        List<ChunkDraft> drafts = buildChunks(doc);
        String sensitivity = maxLevel(doc.getSensitivityLevel(), kb.getSensitivityLevel());
        int index = 0;
        for (ChunkDraft draft : drafts) {
            ChunkInsert c = new ChunkInsert();
            c.setId(SnowflakeIdGenerator.nextId());
            c.setTenantId(kb.getTenantId());
            c.setKbId(kb.getId());
            c.setDocumentId(doc.getId());
            c.setIndexVersion(indexVersion);
            c.setChunkIndex(index++);
            c.setContent(draft.content());
            c.setContentHash(sha256Hex(draft.content()));
            c.setPageNo(draft.pageNo());
            c.setSectionPath(draft.sectionPath());
            c.setBlockType(draft.blockType());
            c.setTokenCount(estimateTokens(draft.content()));
            c.setSensitivityLevel(sensitivity);
            c.setEffectiveDate(doc.getEffectiveDate());
            c.setEmbedding(embeddingService.toLiteral(embeddingService.embed(draft.content())));
            chunkMapper.insert(c);
        }
        return drafts.size();
    }

    /** 按当前 indexVersion 重算知识库的文档数与切片数 */
    public int[] refreshCounters(KnowledgeBase kb) {
        int docs = Math.toIntExact(linkMapper.countActiveDocuments(kb.getTenantId(), kb.getId()));
        int chunks = Math.toIntExact(chunkMapper.countByKb(kb.getTenantId(), kb.getId(), kb.getIndexVersion()));
        kbMapper.updateCounters(kb.getId(), kb.getTenantId(), docs, chunks);
        return new int[]{docs, chunks};
    }

    /** 文档级索引摘要（按所有知识库里的剩余切片数汇总） */
    public void refreshDocumentSummary(KnowledgeBase kb, long documentId) {
        long chunks = chunkMapper.countByDocument(kb.getTenantId(), documentId);
        documentMapper.updateIndexSummary(documentId, kb.getTenantId(),
                chunks > 0 ? "INDEXED" : "NOT_INDEXED", Math.toIntExact(chunks));
    }

    List<ChunkDraft> buildChunks(Document doc) {
        List<Block> blocks = parseBlocks(doc.getParseBlocks());
        List<ChunkDraft> drafts = new ArrayList<>();
        if (!blocks.isEmpty()) {
            for (Block block : blocks) {
                String text = block.text() == null ? "" : block.text().trim();
                if (text.isEmpty()) {
                    continue;
                }
                String section = truncate(block.sectionPath(), 512);
                String blockType = normalizeBlockType(block.blockType());
                for (String piece : splitText(text, CHUNK_MAX_CHARS)) {
                    if (drafts.size() >= MAX_CHUNKS_PER_DOCUMENT) {
                        break;
                    }
                    drafts.add(new ChunkDraft(piece, block.pageNo(), section, blockType));
                }
                if (drafts.size() >= MAX_CHUNKS_PER_DOCUMENT) {
                    break;
                }
            }
        }
        if (drafts.isEmpty()) {
            String fallback = StringUtils.hasText(doc.getName()) ? doc.getName().trim() : "空文档";
            drafts.add(new ChunkDraft(fallback, 0, "", "PARAGRAPH"));
        }
        return drafts;
    }

    private List<Block> parseBlocks(String parseBlocksJson) {
        if (!StringUtils.hasText(parseBlocksJson)) {
            return List.of();
        }
        List<Block> blocks = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(parseBlocksJson);
            if (root == null || !root.isArray()) {
                return List.of();
            }
            for (JsonNode node : root) {
                if (node == null || node.isNull()) {
                    continue;
                }
                if (node.isTextual()) {
                    blocks.add(new Block(node.asText(), 0, "", "PARAGRAPH"));
                    continue;
                }
                if (!node.isObject()) {
                    continue;
                }
                String text = firstText(node, "text", "content", "body");
                if (!StringUtils.hasText(text)) {
                    continue;
                }
                int pageNo = firstInt(node, 0, "pageNo", "page", "pageNumber");
                String section = firstText(node, "sectionPath", "section", "path");
                String type = firstText(node, "blockType", "type");
                blocks.add(new Block(text, pageNo, section == null ? "" : section, type));
            }
        } catch (Exception e) {
            return List.of();
        }
        return blocks;
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode child = node.get(field);
            if (child != null && child.isTextual() && StringUtils.hasText(child.asText())) {
                return child.asText();
            }
        }
        return null;
    }

    private static int firstInt(JsonNode node, int defaultValue, String... fields) {
        for (String field : fields) {
            JsonNode child = node.get(field);
            if (child != null && child.isNumber()) {
                return child.asInt();
            }
            if (child != null && child.isTextual()) {
                try {
                    return Integer.parseInt(child.asText().trim());
                } catch (NumberFormatException ignored) {
                    // continue
                }
            }
        }
        return defaultValue;
    }

    /** 按段落聚合到不超过 maxChars，超长段落硬切 */
    List<String> splitText(String text, int maxChars) {
        List<String> result = new ArrayList<>();
        if (text.length() <= maxChars) {
            result.add(text);
            return result;
        }
        String[] paragraphs = text.split("\\r?\\n+");
        StringBuilder current = new StringBuilder();
        for (String raw : paragraphs) {
            String paragraph = raw.trim();
            if (paragraph.isEmpty()) {
                continue;
            }
            while (paragraph.length() > maxChars) {
                if (current.length() > 0) {
                    result.add(current.toString());
                    current.setLength(0);
                }
                result.add(paragraph.substring(0, maxChars));
                paragraph = paragraph.substring(maxChars);
            }
            if (paragraph.isEmpty()) {
                continue;
            }
            if (current.length() > 0 && current.length() + 1 + paragraph.length() > maxChars) {
                result.add(current.toString());
                current.setLength(0);
            }
            if (current.length() > 0) {
                current.append('\n');
            }
            current.append(paragraph);
        }
        if (current.length() > 0) {
            result.add(current.toString());
        }
        if (result.isEmpty()) {
            result.add(text.substring(0, Math.min(maxChars, text.length())));
        }
        return result;
    }

    private String normalizeBlockType(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "PARAGRAPH";
        }
        String type = raw.trim().toUpperCase(Locale.ROOT);
        return type.length() > 16 ? type.substring(0, 16) : type;
    }

    private String maxLevel(String a, String b) {
        int ra = rank(a);
        int rb = rank(b);
        return ra >= rb ? (a == null ? "L2" : a) : b;
    }

    private int rank(String level) {
        if ("L3".equalsIgnoreCase(level)) {
            return 3;
        }
        if ("L1".equalsIgnoreCase(level)) {
            return 1;
        }
        return 2;
    }

    private int estimateTokens(String content) {
        int cjk = 0;
        int words = 0;
        boolean inWord = false;
        for (int i = 0; i < content.length(); i++) {
            char ch = content.charAt(i);
            if (Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN) {
                cjk++;
                inWord = false;
            } else if (Character.isLetterOrDigit(ch)) {
                if (!inWord) {
                    words++;
                    inWord = true;
                }
            } else {
                inWord = false;
            }
        }
        return Math.max(1, cjk + words);
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("sha256 failure", e);
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private record Block(String text, int pageNo, String sectionPath, String blockType) {
    }

    record ChunkDraft(String content, int pageNo, String sectionPath, String blockType) {
    }
}
