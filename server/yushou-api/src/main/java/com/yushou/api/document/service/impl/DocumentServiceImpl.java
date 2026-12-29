package com.yushou.api.document.service.impl;

import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.document.support.DocAuditSupport;
import com.yushou.api.document.support.SensitivityMasker;
import com.yushou.api.document.service.DocumentParseService;
import com.yushou.api.document.service.DocumentService;

import com.yushou.common.api.TraceContext;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageResult;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.config.AsyncConfig;
import com.yushou.api.document.dto.DocumentBatchDeleteRequest;
import com.yushou.api.document.dto.DocumentBatchDeleteResponse;
import com.yushou.api.document.dto.DocumentDeleteOutcome;
import com.yushou.api.document.dto.DocumentSummaryDetailView;
import com.yushou.api.document.dto.DocumentSummaryView;
import com.yushou.api.document.dto.DocumentView;
import com.yushou.api.document.dto.ParseResultResponse;
import com.yushou.api.document.dto.UpdateDocumentRequest;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.api.document.model.ParseModels.ParseBlock;
import com.yushou.api.document.model.ParseModels.ParseWarning;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.model.dto.DocumentKbRow;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.DocumentSummary;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.DocumentSummaryMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 第八章文档处理：8.1 上传、8.2 我的文档、8.3 详情、8.4 删除（创建待确认单）、8.5 解析结果。
 * 上传落 MinIO + file_object + document 后，事务提交再异步触发解析（见 {@link DocumentParseService}）。
 */
@Service
public class DocumentServiceImpl implements DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentServiceImpl.class);

    private static final long MAX_FILE_BYTES = 200L * 1024 * 1024;
    private static final Set<String> SENSITIVITY_LEVELS = Set.of("L1", "L2", "L3");
    private static final Set<String> PARSE_STATUSES = Set.of("PARSING", "PARSED", "FAILED");
    private static final Set<String> BLOCK_TYPES = Set.of("TITLE", "HEADING", "PARAGRAPH", "TABLE", "IMAGE", "LIST");
    private static final Map<String, String> EXT_TO_TYPE = Map.ofEntries(
            Map.entry("doc", "DOC"), Map.entry("docx", "DOCX"),
            Map.entry("pdf", "PDF"),
            Map.entry("ppt", "PPT"), Map.entry("pptx", "PPTX"),
            Map.entry("xls", "XLS"), Map.entry("xlsx", "XLSX"),
            Map.entry("txt", "TXT"), Map.entry("md", "MD"),
            Map.entry("png", "IMAGE"), Map.entry("jpg", "IMAGE"), Map.entry("jpeg", "IMAGE"), Map.entry("webp", "IMAGE"));
    private static final Map<String, String> EXT_TO_MIME = Map.ofEntries(
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("pdf", "application/pdf"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("txt", "text/plain"),
            Map.entry("md", "text/markdown"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("webp", "image/webp"));
    private static final DateTimeFormatter YEAR_MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_BATCH_DELETE = 50;
    /** 摘要生成位超过该时长未完成视为失效，可被新的生成任务占用 */
    private static final long SUMMARY_GENERATING_STALE_MINUTES = 10;

    private final DocAccessService docAccess;
    private final KbAccessService kbAccess;
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final DocumentSummaryMapper documentSummaryMapper;
    private final KnowledgeBaseDocumentMapper linkMapper;
    private final FileObjectMapper fileObjectMapper;
    private final FileStorageService fileStorage;
    private final StorageProperties storageProperties;
    private final TaskExecutionService taskExecution;
    private final DocumentParseService documentParseService;
    private final ConfirmationMapper confirmationMapper;
    private final DocAuditSupport audit;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor taskExecutor;

    public DocumentServiceImpl(DocAccessService docAccess,
                           KbAccessService kbAccess,
                           DocumentMapper documentMapper,
                           DocumentChunkMapper chunkMapper,
                           DocumentSummaryMapper documentSummaryMapper,
                           KnowledgeBaseDocumentMapper linkMapper,
                           FileObjectMapper fileObjectMapper,
                           FileStorageService fileStorage,
                           StorageProperties storageProperties,
                           TaskExecutionService taskExecution,
                           DocumentParseService documentParseService,
                           ConfirmationMapper confirmationMapper,
                           DocAuditSupport audit,
                           ObjectMapper objectMapper,
                           @Qualifier(AsyncConfig.TASK_EXECUTOR) ThreadPoolTaskExecutor taskExecutor) {
        this.docAccess = docAccess;
        this.kbAccess = kbAccess;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.documentSummaryMapper = documentSummaryMapper;
        this.linkMapper = linkMapper;
        this.fileObjectMapper = fileObjectMapper;
        this.fileStorage = fileStorage;
        this.storageProperties = storageProperties;
        this.taskExecution = taskExecution;
        this.documentParseService = documentParseService;
        this.confirmationMapper = confirmationMapper;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.taskExecutor = taskExecutor;
    }

    // ------------------------------------------------------------------ 8.1 上传文档

    @Override
    @Transactional
    public DocumentView upload(MultipartFile file, String sensitivityLevelRaw, String kbIdRaw, String nameRaw) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:upload");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "file is required and must not be empty");
        }
        long size = file.getSize();
        if (size > MAX_FILE_BYTES) {
            throw new BizException(ErrorCode.PAYLOAD_TOO_LARGE, "file size exceeds 200MB");
        }
        String originalName = sanitizeFileName(file.getOriginalFilename());
        String ext = extensionOf(originalName);
        String fileType = EXT_TO_TYPE.get(ext);
        if (fileType == null) {
            throw new BizException(ErrorCode.UNSUPPORTED_MEDIA, "unsupported file type: " + ext);
        }
        String sensitivity = validateSensitivity(sensitivityLevelRaw);

        String displayName = StringUtils.hasText(nameRaw) ? sanitizeFileName(nameRaw.trim()) : originalName;
        if (!StringUtils.hasText(displayName)) {
            throw new BizException(ErrorCode.PARAM_MISSING, "name must not be blank");
        }
        if (displayName.length() > 255) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "name must be at most 255 characters");
        }

        KnowledgeBase kb = null;
        if (StringUtils.hasText(kbIdRaw)) {
            long kbId = docAccess.parseId(kbIdRaw, "kbId");
            kb = kbAccess.requireKb(tenantId, kbId);
            kbAccess.requireManage(kb, user);
        }

        long fileId = SnowflakeIdGenerator.nextId();
        long documentId = SnowflakeIdGenerator.nextId();
        long parseTaskId = SnowflakeIdGenerator.nextId();
        String objectKey = tenantId + "/" + OffsetDateTime.now(ZoneOffset.UTC).format(YEAR_MONTH)
                + "/" + fileId + "/original." + ext;
        String contentType = resolveContentType(file.getContentType(), ext);
        String bucket = storageProperties.getBucket();

        String sha256;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream raw = file.getInputStream();
                 DigestInputStream digestIn = new DigestInputStream(raw, md)) {
                fileStorage.put(objectKey, digestIn, size, contentType);
            }
            sha256 = hex(md.digest());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.STORAGE_FAILED, "file upload failed: " + e.getMessage());
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        FileObject fileObject = new FileObject();
        fileObject.setId(fileId);
        fileObject.setTenantId(tenantId);
        fileObject.setUploaderId(userId);
        fileObject.setBizType("DOCUMENT");
        fileObject.setName(originalName);
        fileObject.setMimeType(contentType);
        fileObject.setSizeBytes(size);
        fileObject.setSha256(sha256);
        fileObject.setBucket(bucket);
        fileObject.setObjectKey(objectKey);
        fileObject.setStatus("AVAILABLE");
        fileObject.setCreatedAt(now);
        fileObject.setUpdatedAt(now);
        fileObjectMapper.insert(fileObject);

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("documentId", String.valueOf(documentId));
        input.put("fileId", String.valueOf(fileId));
        input.put("fileType", fileType);
        input.put("name", displayName);
        taskExecution.createTask(parseTaskId, tenantId, userId, "DOCUMENT_PROCESSING",
                "文档解析：" + displayName, null, null, input, List.of("SUPERVISOR", "DOCUMENT_PARSER"));
        long parseStepId = taskExecution.addStep(tenantId, parseTaskId, 1, "PARSE",
                "文档解析与结构化", "DOCUMENT_PARSER", "文件：" + displayName);

        Document doc = new Document();
        doc.setId(documentId);
        doc.setTenantId(tenantId);
        doc.setFileId(fileId);
        doc.setName(displayName);
        doc.setFileType(fileType);
        doc.setSizeBytes(size);
        doc.setSensitivityLevel(sensitivity);
        doc.setParseStatus("PARSING");
        doc.setParseError("{}");
        doc.setParseTaskId(parseTaskId);
        doc.setParserVersion("");
        doc.setOcrUsed(false);
        doc.setPageCount(0);
        doc.setParseBlocks("[]");
        doc.setParseWarnings("[]");
        doc.setParseElapsedMs(0L);
        doc.setParsedAt(null);
        doc.setIndexStatus(kb == null ? "NOT_INDEXED" : "INDEXING");
        doc.setChunkCount(0);
        doc.setEffectiveDate(null);
        doc.setOwnerId(userId);
        doc.setOwnerName(kbAccess.resolveUserName(tenantId, userId));
        doc.setVersion(0);
        documentMapper.insertDocument(doc);

        if (kb != null) {
            linkMapper.insertLink(tenantId, kb.getId(), documentId, userId);
        }
        audit.record(user, tenantId, userId, "DOCUMENT_UPLOAD", "DOCUMENT", String.valueOf(documentId),
                displayName + ":" + size);

        String traceId = TraceContext.currentOrNew();
        submitAfterCommit(() -> documentParseService.runParse(parseTaskId, parseStepId, documentId,
                tenantId, userId, traceId));

        Document saved = documentMapper.selectActive(documentId, tenantId);
        List<String> kbIds = kb == null ? List.of() : List.of(String.valueOf(kb.getId()));
        return toView(saved, kbIds);
    }

    // ------------------------------------------------------------------ 8.2 查询我的文档

    @Override
    public PageResult<DocumentSummaryView> list(String keyword, String fileTypeRaw, String parseStatusRaw,
                                                String sensitivityRaw, String kbIdRaw,
                                                Integer pageNum, Integer pageSize,
                                                String sortByRaw, String sortOrderRaw) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:read");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");

        String fileType = null;
        if (StringUtils.hasText(fileTypeRaw)) {
            fileType = fileTypeRaw.trim().toUpperCase(Locale.ROOT);
            if (!EXT_TO_TYPE.containsValue(fileType)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid fileType: " + fileTypeRaw);
            }
        }
        String parseStatus = null;
        if (StringUtils.hasText(parseStatusRaw)) {
            parseStatus = parseStatusRaw.trim().toUpperCase(Locale.ROOT);
            if (!PARSE_STATUSES.contains(parseStatus)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid parseStatus: " + parseStatusRaw);
            }
        }
        String sensitivity = null;
        if (StringUtils.hasText(sensitivityRaw)) {
            sensitivity = sensitivityRaw.trim().toUpperCase(Locale.ROOT);
            if ("L4".equals(sensitivity)) {
                throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "L4 is not allowed in platform");
            }
            if (!SENSITIVITY_LEVELS.contains(sensitivity)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid sensitivityLevel: " + sensitivityRaw);
            }
        }
        Long kbFilter = null;
        if (StringUtils.hasText(kbIdRaw)) {
            long kbId = docAccess.parseId(kbIdRaw, "kbId");
            KnowledgeBase kb = kbAccess.requireKb(tenantId, kbId);
            kbAccess.requireReadable(kb, user);
            kbFilter = kbId;
        }
        String sortBy = StringUtils.hasText(sortByRaw) ? sortByRaw.trim() : "createdAt";
        if (!"createdAt".equals(sortBy) && !"updatedAt".equals(sortBy) && !"name".equals(sortBy)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "unsupported sortBy: " + sortByRaw);
        }
        String sortOrder;
        if (!StringUtils.hasText(sortOrderRaw)) {
            sortOrder = "DESC";
        } else if ("ASC".equalsIgnoreCase(sortOrderRaw)) {
            sortOrder = "ASC";
        } else if ("DESC".equalsIgnoreCase(sortOrderRaw)) {
            sortOrder = "DESC";
        } else {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sortOrder: " + sortOrderRaw);
        }
        String kw = StringUtils.hasText(keyword) ? escapeLike(keyword.trim()) : null;
        int page = (pageNum == null || pageNum < 1) ? 1 : pageNum;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize must be between 1 and 100");
        }
        Long ownerId = docAccess.isTenantAdmin(user) ? null : userId;

        long total = documentMapper.countDocumentList(tenantId, ownerId, kw, fileType, parseStatus, sensitivity, kbFilter);
        if (total == 0) {
            return PageResult.empty(page, size);
        }
        long pages = (total + size - 1) / size;
        if (page > pages) {
            page = (int) pages;
        }
        long offset = (long) (page - 1) * size;
        List<Document> docs = documentMapper.selectDocumentList(tenantId, ownerId, kw, fileType,
                parseStatus, sensitivity, kbFilter, sortBy, sortOrder, size, offset);
        if (docs.isEmpty()) {
            return PageResult.of(page, size, total, List.of());
        }
        List<Long> ids = docs.stream().map(Document::getId).toList();
        Map<Long, List<String>> kbIdsMap = loadKbIds(tenantId, ids);
        OffsetDateTime staleBefore = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(SUMMARY_GENERATING_STALE_MINUTES);
        Set<Long> summaryDocIds = new HashSet<>();
        Set<Long> generatingDocIds = new HashSet<>();
        List<DocumentSummary> summaryStates = documentSummaryMapper.selectStatesByDocumentIds(tenantId, ids);
        if (summaryStates != null) {
            for (DocumentSummary state : summaryStates) {
                if (state == null || state.getDocumentId() == null) {
                    continue;
                }
                if (StringUtils.hasText(state.getSummary())) {
                    summaryDocIds.add(state.getDocumentId());
                }
                if (isGenerating(state, staleBefore)) {
                    generatingDocIds.add(state.getDocumentId());
                }
            }
        }
        Set<Long> pendingDeleteIds = loadPendingDeleteIds(tenantId, userId);
        List<DocumentSummaryView> list = new ArrayList<>(docs.size());
        for (Document doc : docs) {
            list.add(toSummary(doc, kbIdsMap.getOrDefault(doc.getId(), List.of()),
                    summaryDocIds.contains(doc.getId()), generatingDocIds.contains(doc.getId()),
                    pendingDeleteIds.contains(doc.getId())));
        }
        return PageResult.of(page, size, total, list);
    }

    // ------------------------------------------------------------------ 8.3 文档详情

    @Override
    public DocumentView detail(String documentIdRaw) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:read");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long documentId = docAccess.parseId(documentIdRaw, "documentId");
        Document doc = documentMapper.selectActive(documentId, tenantId);
        if (doc == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + documentId);
        }
        docAccess.requireReadable(doc, user);
        List<String> kbIds = loadKbIds(tenantId, List.of(documentId)).getOrDefault(documentId, List.of());
        return toView(doc, kbIds);
    }

    // ------------------------------------------------------------------ 8.3.1 修改文档信息

    @Override
    @Transactional
    public DocumentView update(String documentIdRaw, UpdateDocumentRequest request) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:process");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long documentId = docAccess.parseId(documentIdRaw, "documentId");
        Document doc = documentMapper.selectActive(documentId, tenantId);
        if (doc == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + documentId);
        }
        if (!canEditDocument(doc, user, tenantId)) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN,
                    "document is not manageable by current user: " + documentId);
        }
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (request.version() == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "version is required");
        }
        if (request.version() < 0) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "version must not be negative");
        }
        if (request.name() == null && request.sensitivityLevel() == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "name or sensitivityLevel is required");
        }
        String newName = doc.getName();
        if (request.name() != null) {
            String trimmed = request.name().trim();
            if (!StringUtils.hasText(trimmed)) {
                throw new BizException(ErrorCode.PARAM_MISSING, "name must not be blank");
            }
            if (trimmed.length() > 255) {
                throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "name must be at most 255 characters");
            }
            newName = trimmed;
        }
        String newSensitivity = doc.getSensitivityLevel();
        boolean sensitivityChanged = false;
        if (request.sensitivityLevel() != null) {
            String normalized = validateSensitivity(request.sensitivityLevel());
            sensitivityChanged = !normalized.equals(doc.getSensitivityLevel());
            newSensitivity = normalized;
        }

        int updated = documentMapper.updateMetaWithVersion(documentId, tenantId, newName, newSensitivity,
                request.version());
        if (updated == 0) {
            Document current = documentMapper.selectActive(documentId, tenantId);
            if (current == null) {
                throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + documentId);
            }
            throw new BizException(ErrorCode.STATE_CONFLICT, "document version conflict, refresh and retry");
        }
        if (sensitivityChanged) {
            // 密级变更立即生效：同步重算该文档已有切片的密级，保证检索脱敏与文档密级一致
            chunkMapper.updateSensitivityByDocument(tenantId, documentId);
        }
        audit.record(user, tenantId, userId, "DOCUMENT_UPDATE", "DOCUMENT", String.valueOf(documentId),
                "name=" + newName + ";sensitivityLevel=" + newSensitivity);
        Document saved = documentMapper.selectActive(documentId, tenantId);
        if (saved == null) {
            saved = doc;
            saved.setName(newName);
            saved.setSensitivityLevel(newSensitivity);
            saved.setVersion((doc.getVersion() == null ? 0 : doc.getVersion()) + 1);
        }
        List<String> kbIds = loadKbIds(tenantId, List.of(documentId)).getOrDefault(documentId, List.of());
        return toView(saved, kbIds);
    }

    /**
     * 是否可修改文档名称/密级：文档所有者、租户级管理员，或该文档所属可见知识库的管理者（kb:manage）。
     */
    private boolean canEditDocument(Document doc, UserPrincipal user, long tenantId) {
        if (docAccess.canManage(doc, user)) {
            return true;
        }
        if (!kbAccess.hasPermission(user, KbAccessService.PERM_MANAGE)) {
            return false;
        }
        long userId = KbIds.parseId(user.userId(), "userId");
        for (Long kbId : linkMapper.selectActiveKbIdsByDocument(tenantId, doc.getId())) {
            KnowledgeBase kb;
            try {
                kb = kbAccess.requireKb(tenantId, kbId);
            } catch (BizException e) {
                continue;
            }
            if (kb.getOwnerId() != null && kb.getOwnerId() == userId) {
                return true;
            }
            if (kbAccess.canRead(kb, user)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 8.4 删除文档（进入确认单）

    @Override
    @Transactional
    public DocumentDeleteOutcome delete(String documentIdRaw) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:process");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long documentId = docAccess.parseId(documentIdRaw, "documentId");
        Document doc = documentMapper.selectAny(documentId, tenantId);
        if (doc == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + documentId);
        }
        docAccess.requireReadable(doc, user);
        if (!docAccess.canManage(doc, user)) {
            // 共享知识库读者可查看/下载文档，但删除等管理操作仅限文档所有者或租户级管理员
            throw new BizException(ErrorCode.DATA_FORBIDDEN,
                    "document is not manageable by current user: " + documentId);
        }
        if (doc.getDeletedAt() != null) {
            // 重复删除已删除文档返回成功
            return new DocumentDeleteOutcome(false, null, null, null, String.valueOf(documentId), true);
        }

        ConfirmationMapper.PendingConfirmation pending =
                confirmationMapper.selectPending(tenantId, userId, String.valueOf(documentId));
        if (pending != null) {
            return new DocumentDeleteOutcome(true, String.valueOf(pending.getId()), "PENDING",
                    TimeFormat.gmt(pending.getExpiresAt()), null, false);
        }

        List<String> kbIds = loadKbIds(tenantId, List.of(documentId)).getOrDefault(documentId, List.of());
        long confirmationId = SnowflakeIdGenerator.nextId();
        OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.UTC).plusHours(24);
        String title = truncate("删除文档：" + nullToEmpty(doc.getName()), 128);
        String summary = truncate("将删除文档《" + nullToEmpty(doc.getName()) + "》并从 "
                + kbIds.size() + " 个知识库解除关联，确认后执行逻辑删除，删除后不可恢复。", 300);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentId", String.valueOf(documentId));
        payload.put("documentName", nullToEmpty(doc.getName()));
        payload.put("kbIds", kbIds);
        payload.put("action", "DELETE_DOCUMENT");
        confirmationMapper.insertConfirmation(confirmationId, tenantId, userId, title, summary,
                toJson(payload), "HIGH", expiresAt);
        audit.record(user, tenantId, userId, "DOCUMENT_DELETE_REQUEST", "DOCUMENT",
                String.valueOf(documentId), "confirmation:" + confirmationId);

        return new DocumentDeleteOutcome(true, String.valueOf(confirmationId), "PENDING",
                TimeFormat.gmt(expiresAt), null, false);
    }

    @Override
    @Transactional
    public DocumentBatchDeleteResponse batchDelete(DocumentBatchDeleteRequest request) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:process");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        if (request == null || request.documentIds() == null || request.documentIds().isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "documentIds is required");
        }
        if (request.documentIds().size() > MAX_BATCH_DELETE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE,
                    "documentIds must contain at most " + MAX_BATCH_DELETE + " ids");
        }
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (String raw : request.documentIds()) {
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            ids.add(docAccess.parseId(raw, "documentIds"));
        }
        if (ids.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "documentIds is required");
        }
        // 已在待确认删除单中的文档不重复建单，避免同一文档多张确认单
        Set<Long> pendingIds = loadPendingDeleteIds(tenantId, userId);
        List<Document> deletable = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        boolean anyForbidden = false;
        for (Long documentId : ids) {
            Document doc = documentMapper.selectAny(documentId, tenantId);
            if (doc == null || doc.getDeletedAt() != null) {
                skipped.add(String.valueOf(documentId));
                continue;
            }
            if (!docAccess.canManage(doc, user)) {
                anyForbidden = true;
                skipped.add(String.valueOf(documentId));
                continue;
            }
            if (pendingIds.contains(documentId)) {
                skipped.add(String.valueOf(documentId));
                continue;
            }
            deletable.add(doc);
        }
        if (deletable.isEmpty()) {
            if (anyForbidden) {
                throw new BizException(ErrorCode.DATA_FORBIDDEN,
                        "no document is manageable by current user");
            }
            throw new BizException(ErrorCode.NOT_FOUND, "no deletable document found");
        }
        long confirmationId = SnowflakeIdGenerator.nextId();
        OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.UTC).plusHours(24);
        List<String> documentIds = deletable.stream().map(d -> String.valueOf(d.getId())).toList();
        List<String> documentNames = deletable.stream().map(d -> nullToEmpty(d.getName())).toList();
        String title = truncate("批量删除文档（" + deletable.size() + " 个）", 128);
        String summary = truncate("将删除 " + deletable.size() + " 份文档并解除知识库关联，确认后执行逻辑删除，删除后不可恢复。", 300);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentIds", documentIds);
        payload.put("documentNames", documentNames);
        payload.put("action", "DELETE_DOCUMENTS");
        confirmationMapper.insertConfirmation(confirmationId, tenantId, userId, title, summary,
                toJson(payload), "HIGH", expiresAt);
        for (String documentId : documentIds) {
            audit.record(user, tenantId, userId, "DOCUMENT_DELETE_REQUEST", "DOCUMENT",
                    documentId, "confirmation:" + confirmationId);
        }
        return new DocumentBatchDeleteResponse(String.valueOf(confirmationId), "PENDING",
                TimeFormat.gmt(expiresAt), documentIds, skipped);
    }

    /** 当前用户待确认删除单覆盖的文档 ID（单条 documentId 与批量 documentIds 均解析） */
    private Set<Long> loadPendingDeleteIds(long tenantId, long userId) {
        List<ConfirmationMapper.PendingDocumentDelete> pending =
                confirmationMapper.selectPendingDocumentDeletes(tenantId, userId);
        if (pending == null || pending.isEmpty()) {
            return Set.of();
        }
        Set<Long> result = new HashSet<>();
        for (ConfirmationMapper.PendingDocumentDelete item : pending) {
            if (item == null || !StringUtils.hasText(item.getPayload())) {
                continue;
            }
            try {
                JsonNode root = objectMapper.readTree(item.getPayload());
                JsonNode single = root.get("documentId");
                if (single != null && StringUtils.hasText(single.asText())) {
                    result.add(Long.parseLong(single.asText().trim()));
                }
                JsonNode batch = root.get("documentIds");
                if (batch != null && batch.isArray()) {
                    for (JsonNode node : batch) {
                        if (node != null && StringUtils.hasText(node.asText())) {
                            result.add(Long.parseLong(node.asText().trim()));
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("failed to parse pending delete payload, confirmationId={}", item.getId(), e);
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ 8.6 文档最新摘要（详情弹窗查看）

    @Override
    public DocumentSummaryDetailView latestSummary(String documentIdRaw) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:read");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long documentId = docAccess.parseId(documentIdRaw, "documentId");
        Document doc = documentMapper.selectActive(documentId, tenantId);
        if (doc == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + documentId);
        }
        docAccess.requireReadable(doc, user);
        DocumentSummary row = documentSummaryMapper.selectByDocument(tenantId, documentId);
        OffsetDateTime staleBefore = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(SUMMARY_GENERATING_STALE_MINUTES);
        boolean generating = isGenerating(row, staleBefore);
        String generatingTaskId = generating && row != null && row.getGeneratingTaskId() != null
                ? String.valueOf(row.getGeneratingTaskId()) : "";
        if (row == null || !StringUtils.hasText(row.getSummary())) {
            return new DocumentSummaryDetailView(String.valueOf(documentId), false, "", List.of(),
                    "", "", "", generating, generatingTaskId, "", "");
        }
        boolean mask = docAccess.requiresSensitivityMask(doc, user);
        String summary = mask ? SensitivityMasker.mask(row.getSummary()) : row.getSummary();
        List<Map<String, Object>> citations = parseCitations(row.getCitations());
        if (mask) {
            citations = SensitivityMasker.maskCitations(citations);
        }
        return new DocumentSummaryDetailView(
                String.valueOf(documentId),
                true,
                nullToEmpty(summary),
                citations,
                nullToEmpty(row.getFocus()),
                nullToEmpty(row.getTemplateId()),
                row.getTaskId() == null ? "" : String.valueOf(row.getTaskId()),
                generating,
                generatingTaskId,
                TimeFormat.gmt(row.getCreatedAt()),
                TimeFormat.gmt(row.getUpdatedAt()));
    }

    /** 摘要生成位是否仍有效（任务进行中且未超过失效时长） */
    private static boolean isGenerating(DocumentSummary row, OffsetDateTime staleBefore) {
        if (row == null || row.getGeneratingTaskId() == null) {
            return false;
        }
        return row.getGeneratingStartedAt() == null || row.getGeneratingStartedAt().isAfter(staleBefore);
    }

    private List<Map<String, Object>> parseCitations(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<Map<String, Object>> list = objectMapper.readValue(json,
                    new TypeReference<List<Map<String, Object>>>() {
                    });
            return list == null ? List.of() : list;
        } catch (Exception e) {
            log.warn("failed to parse document summary citations, fallback to empty", e);
            return List.of();
        }
    }

    // ------------------------------------------------------------------ 8.5 解析结果

    @Override
    public ParseResultResponse parseResult(String documentIdRaw, Integer pageNo, String blockTypeRaw) {
        UserPrincipal user = docAccess.requireUser();
        docAccess.requirePermission(user, "document:read");
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long documentId = docAccess.parseId(documentIdRaw, "documentId");
        if (pageNo != null && pageNo < 1) {
            throw new BizException(ErrorCode.PARAM_INVALID, "pageNo must be >= 1");
        }
        String blockType = null;
        if (StringUtils.hasText(blockTypeRaw)) {
            blockType = blockTypeRaw.trim().toUpperCase(Locale.ROOT);
            if (!BLOCK_TYPES.contains(blockType)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid blockType: " + blockTypeRaw);
            }
        }
        Document doc = documentMapper.selectActive(documentId, tenantId);
        if (doc == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "document not found: " + documentId);
        }
        docAccess.requireReadable(doc, user);

        String status = nullToEmpty(doc.getParseStatus());
        String parserVersion = nullToEmpty(doc.getParserVersion());
        int pageCount = doc.getPageCount() == null ? 0 : doc.getPageCount();
        boolean ocrUsed = Boolean.TRUE.equals(doc.getOcrUsed());
        long elapsedMs = doc.getParseElapsedMs() == null ? 0L : doc.getParseElapsedMs();
        if (!"PARSED".equals(status)) {
            return new ParseResultResponse(String.valueOf(documentId), status, pageCount, ocrUsed,
                    parserVersion, List.of(), List.of(), elapsedMs);
        }
        List<ParseBlock> allBlocks = readBlocks(doc.getParseBlocks());
        List<ParseWarning> warnings = readWarnings(doc.getParseWarnings());
        List<ParseBlock> filtered = new ArrayList<>();
        for (ParseBlock block : allBlocks) {
            if (block == null) {
                continue;
            }
            if (pageNo != null && block.pageNo() != pageNo) {
                continue;
            }
            if (blockType != null && !blockType.equalsIgnoreCase(block.blockType())) {
                continue;
            }
            filtered.add(block);
        }
        // 共享知识库访问 L3 敏感文档时按密级脱敏（所有者与租户级管理员除外）
        if (docAccess.requiresSensitivityMask(doc, user)) {
            filtered = new ArrayList<>(SensitivityMasker.maskBlocks(filtered, true));
            List<ParseWarning> maskedWarnings = new ArrayList<>(warnings.size());
            for (ParseWarning warning : warnings) {
                if (warning == null) {
                    continue;
                }
                maskedWarnings.add(new ParseWarning(warning.pageNo(), SensitivityMasker.mask(warning.message())));
            }
            warnings = maskedWarnings;
        }
        return new ParseResultResponse(String.valueOf(documentId), status, pageCount, ocrUsed,
                parserVersion, filtered, warnings, elapsedMs);
    }

    // ------------------------------------------------------------------ helpers

    private void submitAfterCommit(Runnable runnable) {
        Runnable safe = () -> {
            try {
                taskExecutor.execute(runnable);
            } catch (Exception e) {
                log.error("submit async task failed", e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe.run();
                }
            });
        } else {
            safe.run();
        }
    }

    private String validateSensitivity(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.PARAM_MISSING, "sensitivityLevel is required");
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if ("L4".equals(value)) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "L4 is not allowed in platform");
        }
        if (!SENSITIVITY_LEVELS.contains(value)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sensitivityLevel: " + raw);
        }
        return value;
    }

    private static String sanitizeFileName(String name) {
        if (name == null) {
            return "";
        }
        String value = name.replace('\\', '/');
        int slash = value.lastIndexOf('/');
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        return value.replaceAll("[\\x00-\\x1F\\x7F]", "").trim();
    }

    private static String extensionOf(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return ext.length() <= 10 ? ext : "";
    }

    private static String resolveContentType(String contentType, String ext) {
        if (StringUtils.hasText(contentType) && !"application/octet-stream".equalsIgnoreCase(contentType)) {
            return contentType;
        }
        return EXT_TO_MIME.getOrDefault(ext, "application/octet-stream");
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private Map<Long, List<String>> loadKbIds(long tenantId, List<Long> documentIds) {
        Map<Long, List<String>> map = new LinkedHashMap<>();
        if (documentIds == null || documentIds.isEmpty()) {
            return map;
        }
        for (DocumentKbRow row : linkMapper.selectKbIdsForDocuments(tenantId, documentIds)) {
            if (row.getDocumentId() == null || row.getKbId() == null) {
                continue;
            }
            map.computeIfAbsent(row.getDocumentId(), k -> new ArrayList<>()).add(String.valueOf(row.getKbId()));
        }
        return map;
    }

    private DocumentView toView(Document doc, List<String> kbIds) {
        return new DocumentView(
                String.valueOf(doc.getId()),
                nullToEmpty(doc.getName()),
                String.valueOf(doc.getFileId()),
                nullToEmpty(doc.getFileType()),
                doc.getSizeBytes() == null ? 0L : doc.getSizeBytes(),
                nullToEmpty(doc.getSensitivityLevel()),
                nullToEmpty(doc.getParseStatus()),
                parseErrorMap(doc.getParseError()),
                nullToEmpty(doc.getIndexStatus()),
                doc.getChunkCount() == null ? 0 : doc.getChunkCount(),
                doc.getPageCount() == null ? 0 : doc.getPageCount(),
                kbIds == null ? List.of() : kbIds,
                String.valueOf(doc.getOwnerId()),
                nullToEmpty(doc.getOwnerName()),
                doc.getVersion() == null ? 0 : doc.getVersion(),
                TimeFormat.gmt(doc.getCreatedAt()),
                TimeFormat.gmt(doc.getUpdatedAt()),
                doc.getParseTaskId() == null ? "" : String.valueOf(doc.getParseTaskId()));
    }

    private DocumentSummaryView toSummary(Document doc, List<String> kbIds, boolean hasSummary,
                                          boolean summaryGenerating, boolean deletePending) {
        return new DocumentSummaryView(
                String.valueOf(doc.getId()),
                nullToEmpty(doc.getName()),
                String.valueOf(doc.getFileId()),
                nullToEmpty(doc.getFileType()),
                doc.getSizeBytes() == null ? 0L : doc.getSizeBytes(),
                nullToEmpty(doc.getSensitivityLevel()),
                nullToEmpty(doc.getParseStatus()),
                nullToEmpty(doc.getIndexStatus()),
                doc.getChunkCount() == null ? 0 : doc.getChunkCount(),
                doc.getPageCount() == null ? 0 : doc.getPageCount(),
                kbIds == null ? List.of() : kbIds,
                String.valueOf(doc.getOwnerId()),
                nullToEmpty(doc.getOwnerName()),
                doc.getVersion() == null ? 0 : doc.getVersion(),
                TimeFormat.gmt(doc.getCreatedAt()),
                TimeFormat.gmt(doc.getUpdatedAt()),
                hasSummary,
                summaryGenerating,
                deletePending);
    }

    private Map<String, Object> parseErrorMap(String json) {
        if (!StringUtils.hasText(json)) {
            return Map.of();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private List<ParseBlock> readBlocks(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<ParseBlock> blocks = objectMapper.readValue(json, new TypeReference<List<ParseBlock>>() {
            });
            return blocks == null ? List.of() : blocks;
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<ParseWarning> readWarnings(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<ParseWarning> warnings = objectMapper.readValue(json, new TypeReference<List<ParseWarning>>() {
            });
            return warnings == null ? List.of() : warnings;
        } catch (Exception e) {
            return List.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialize failed", e);
        }
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
