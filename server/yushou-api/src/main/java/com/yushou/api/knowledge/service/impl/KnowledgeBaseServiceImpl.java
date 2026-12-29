package com.yushou.api.knowledge.service.impl;

import com.yushou.api.admin.support.ReauthGuard;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.service.KbIndexService;
import com.yushou.api.knowledge.service.KnowledgeBaseService;
import com.yushou.api.knowledge.support.KbHash;
import com.yushou.api.knowledge.support.KbIds;

import com.yushou.common.api.TraceContext;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageResult;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.knowledge.dto.AclInput;
import com.yushou.model.dto.AclRow;
import com.yushou.api.knowledge.dto.AclView;
import com.yushou.api.knowledge.dto.AddDocumentsRequest;
import com.yushou.api.knowledge.dto.AddDocumentsResponse;
import com.yushou.api.knowledge.dto.CreateKnowledgeBaseRequest;
import com.yushou.api.knowledge.dto.DeleteKnowledgeBaseResponse;
import com.yushou.api.knowledge.dto.DocumentSummary;
import com.yushou.model.dto.DocumentSummaryRow;
import com.yushou.api.knowledge.dto.IndexInfo;
import com.yushou.api.knowledge.dto.KnowledgeBaseDetail;
import com.yushou.api.knowledge.dto.KnowledgeBaseView;
import com.yushou.api.knowledge.dto.ReindexRequest;
import com.yushou.api.knowledge.dto.ReindexResponse;
import com.yushou.api.knowledge.dto.RemoveDocumentResponse;
import com.yushou.api.knowledge.dto.UpdateKnowledgeBaseRequest;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.model.entity.KnowledgeBaseReindexJob;
import com.yushou.mapper.AuditLogMapper;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseAclMapper;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.KnowledgeBaseReindexJobMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 第七章 知识库与检索：7.1~7.9（7.10 检索测试见 KbSearchService）。
 * 所有操作严格按 tenantId 隔离；管理动作需 kb:manage 或知识库 owner；删除需 X-Reauth-Token。
 */
@Service
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private static final Set<String> SENSITIVITY_LEVELS = Set.of("L1", "L2", "L3");
    private static final Set<String> ACL_SCOPES = Set.of("ALL", "DEPT", "ROLE", "USER");
    private static final Set<String> PARSE_STATUSES = Set.of("PARSING", "PARSED", "FAILED");
    private static final Set<String> INDEX_STATUSES = Set.of("NOT_INDEXED", "INDEXING", "INDEXED", "FAILED", "REMOVING");
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_ACL_ITEMS = 100;
    private static final int MAX_DOCUMENT_IDS = 50;
    private static final int DEFAULT_EMBEDDING_DIM = 1024;

    private final KbAccessService access;
    private final KnowledgeBaseMapper kbMapper;
    private final KnowledgeBaseAclMapper aclMapper;
    private final KnowledgeBaseDocumentMapper linkMapper;
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final KnowledgeBaseReindexJobMapper reindexJobMapper;
    private final TaskMapper taskRecordMapper;
    private final AuditLogMapper auditRecordMapper;
    private final KbIndexService indexService;
    private final ReauthGuard reauthGuard;
    private final ObjectMapper objectMapper;
    private final DocAccessService docAccess;
    private final com.yushou.api.knowledge.service.EmbeddingService embeddingService;

    public KnowledgeBaseServiceImpl(KbAccessService access,
                                KnowledgeBaseMapper kbMapper,
                                KnowledgeBaseAclMapper aclMapper,
                                KnowledgeBaseDocumentMapper linkMapper,
                                DocumentMapper documentMapper,
                                DocumentChunkMapper chunkMapper,
                                KnowledgeBaseReindexJobMapper reindexJobMapper,
                                TaskMapper taskRecordMapper,
                                AuditLogMapper auditRecordMapper,
                                KbIndexService indexService,
                                ReauthGuard reauthGuard,
                                ObjectMapper objectMapper,
                                DocAccessService docAccess,
                                com.yushou.api.knowledge.service.EmbeddingService embeddingService) {
        this.access = access;
        this.kbMapper = kbMapper;
        this.aclMapper = aclMapper;
        this.linkMapper = linkMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.reindexJobMapper = reindexJobMapper;
        this.taskRecordMapper = taskRecordMapper;
        this.auditRecordMapper = auditRecordMapper;
        this.indexService = indexService;
        this.reauthGuard = reauthGuard;
        this.objectMapper = objectMapper;
        this.docAccess = docAccess;
        this.embeddingService = embeddingService;
    }

    // ------------------------------------------------------------------ 7.1 列表

    @Override
    public PageResult<KnowledgeBaseView> list(String keyword, String sensitivityLevel, Boolean enabled,
                                              Integer pageNum, Integer pageSize,
                                              String sortBy, String sortOrder) {
        UserPrincipal user = access.requireUser();
        access.requirePermission(user, KbAccessService.PERM_READ);
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");

        String sort = StringUtils.hasText(sortBy) ? sortBy.trim() : "updatedAt";
        if (!"updatedAt".equals(sort) && !"name".equals(sort)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "unsupported sortBy: " + sortBy);
        }
        String order;
        if (!StringUtils.hasText(sortOrder)) {
            order = "DESC";
        } else if ("ASC".equalsIgnoreCase(sortOrder)) {
            order = "ASC";
        } else if ("DESC".equalsIgnoreCase(sortOrder)) {
            order = "DESC";
        } else {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sortOrder: " + sortOrder);
        }
        String sens = null;
        if (StringUtils.hasText(sensitivityLevel)) {
            sens = sensitivityLevel.trim().toUpperCase(Locale.ROOT);
            if ("L4".equals(sens)) {
                throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "L4 is not allowed in platform");
            }
            if (!SENSITIVITY_LEVELS.contains(sens)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid sensitivityLevel: " + sensitivityLevel);
            }
        }
        String kw = StringUtils.hasText(keyword) ? escapeLike(keyword.trim()) : null;

        int page = (pageNum == null || pageNum < 1) ? 1 : pageNum;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize must be between 1 and 100");
        }

        // 租户级知识库管理员（知识库管理员/管理者/平台管理员）可见所属租户内全部用户的知识库，仍严格按 tenantId 隔离
        boolean tenantKbAdmin = access.isTenantKbAdmin(user);
        long total = tenantKbAdmin
                ? kbMapper.countTenantAll(tenantId, kw, sens, enabled)
                : kbMapper.countVisible(tenantId, userId, user.userId(), user.deptId(), List.copyOf(user.roles()),
                kw, sens, enabled);
        if (total == 0) {
            return PageResult.empty(page, size);
        }
        long pages = (total + size - 1) / size;
        if (page > pages) {
            page = (int) pages;
        }
        long offset = (long) (page - 1) * size;
        List<KnowledgeBase> rows = tenantKbAdmin
                ? kbMapper.selectTenantAll(tenantId, kw, sens, enabled, sort, order, size, offset)
                : kbMapper.selectVisible(tenantId, userId, user.userId(), user.deptId(),
                List.copyOf(user.roles()), kw, sens, enabled, sort, order, size, offset);
        if (rows.isEmpty()) {
            return PageResult.of(page, size, total, List.of());
        }
        List<Long> ids = rows.stream().map(KnowledgeBase::getId).toList();
        Map<Long, List<AclRow>> aclByKb = loadAcl(tenantId, ids);
        List<KnowledgeBaseView> list = rows.stream()
                .map(kb -> toView(kb, aclByKb.getOrDefault(kb.getId(), List.of())))
                .toList();
        return PageResult.of(page, size, total, list);
    }

    // ------------------------------------------------------------------ 7.2 创建

    @Override
    @Transactional
    public KnowledgeBaseView create(CreateKnowledgeBaseRequest request) {
        UserPrincipal user = access.requireUser();
        access.requirePermission(user, KbAccessService.PERM_MANAGE);
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "request body is required");
        }
        String name = validateName(request.name());
        String description = validateDescription(request.description());
        String sensitivity = validateSensitivity(request.sensitivityLevel());
        ValidatedAcl acl = validateAcl(request.acl());
        String embeddingModel = validateEmbeddingModel(request.embeddingModel(), embeddingService.activeModelId());
        boolean enabled = request.enabled() == null || request.enabled();

        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(SnowflakeIdGenerator.nextId());
        kb.setTenantId(tenantId);
        kb.setName(name);
        kb.setDescription(description);
        kb.setAclScope(acl.scope());
        kb.setSensitivityLevel(sensitivity);
        kb.setEnabled(enabled);
        kb.setOwnerId(userId);
        kb.setOwnerName(access.resolveUserName(tenantId, userId));
        kb.setEmbeddingModel(embeddingModel);
        kb.setEmbeddingDim(DEFAULT_EMBEDDING_DIM);
        kb.setIndexStatus("READY");
        kb.setIndexVersion(0);
        kb.setDocumentCount(0);
        kb.setChunkCount(0);
        kb.setFailedReason("");
        kb.setVersion(0);
        kbMapper.insert(kb);
        replaceAcl(tenantId, kb.getId(), acl);

        KnowledgeBase saved = kbMapper.selectActive(kb.getId(), tenantId);
        return toView(saved, aclMapper.selectByKb(tenantId, kb.getId()));
    }

    // ------------------------------------------------------------------ 7.3 详情

    @Override
    public KnowledgeBaseDetail detail(String kbIdRaw) {
        UserPrincipal user = access.requireUser();
        access.requirePermission(user, KbAccessService.PERM_READ);
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long kbId = parseId(kbIdRaw, "kbId");
        KnowledgeBase kb = access.requireKb(tenantId, kbId);
        if (!access.canRead(kb, user)) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "knowledge base is not visible to current user: " + kbId);
        }
        AclView acl = toAclView(kb.getAclScope(), aclMapper.selectByKb(tenantId, kbId));
        IndexInfo indexInfo = new IndexInfo(
                kb.getIndexStatus() == null ? "READY" : kb.getIndexStatus(),
                kb.getIndexVersion() == null ? 0 : kb.getIndexVersion(),
                TimeFormat.gmt(kb.getLastIndexedAt()),
                StringUtils.hasText(kb.getFailedReason()) ? kb.getFailedReason() : null);
        return new KnowledgeBaseDetail(
                String.valueOf(kb.getId()),
                nullToEmpty(kb.getName()),
                nullToEmpty(kb.getDescription()),
                acl,
                nullToEmpty(kb.getSensitivityLevel()),
                Boolean.TRUE.equals(kb.getEnabled()),
                String.valueOf(kb.getOwnerId()),
                nullToEmpty(kb.getOwnerName()),
                kb.getDocumentCount() == null ? 0 : kb.getDocumentCount(),
                kb.getChunkCount() == null ? 0 : kb.getChunkCount(),
                nullToEmpty(kb.getEmbeddingModel()),
                nullToEmpty(kb.getIndexStatus()),
                kb.getIndexVersion() == null ? 0 : kb.getIndexVersion(),
                kb.getVersion() == null ? 0 : kb.getVersion(),
                TimeFormat.gmt(kb.getCreatedAt()),
                TimeFormat.gmt(kb.getUpdatedAt()),
                indexInfo);
    }

    // ------------------------------------------------------------------ 7.4 修改

    @Override
    @Transactional
    public KnowledgeBaseView update(String kbIdRaw, UpdateKnowledgeBaseRequest request) {
        UserPrincipal user = access.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long kbId = parseId(kbIdRaw, "kbId");
        KnowledgeBase kb = access.requireKb(tenantId, kbId);
        access.requireManage(kb, user);
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (request.version() == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "version is required");
        }
        if (request.version() < 0) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "version must not be negative");
        }

        ValidatedAcl acl = null;
        String previousSensitivity = kb.getSensitivityLevel();
        if (request.name() != null) {
            kb.setName(validateName(request.name()));
        }
        if (request.description() != null) {
            kb.setDescription(validateDescription(request.description()));
        }
        if (request.sensitivityLevel() != null) {
            kb.setSensitivityLevel(validateSensitivity(request.sensitivityLevel()));
        }
        // B1：模型变更不直接写标识——标识是「当前活跃索引模型」的真值，
        // 迁移经重建任务用目标模型写新版本切片、成功后原子切换（失败保留旧模型旧索引）。
        String targetModel = null;
        if (request.embeddingModel() != null) {
            String validated = validateEmbeddingModel(request.embeddingModel(), null);
            if (!validated.equals(kb.getEmbeddingModel())) {
                targetModel = validated;
            }
        }
        if (request.enabled() != null) {
            kb.setEnabled(request.enabled());
        }
        if (request.acl() != null) {
            acl = validateAcl(request.acl());
            kb.setAclScope(acl.scope());
        }

        int updated = kbMapper.updateWithVersion(kb, request.version());
        if (updated == 0) {
            KnowledgeBase current = kbMapper.selectActive(kbId, tenantId);
            if (current == null) {
                throw new BizException(ErrorCode.NOT_FOUND, "knowledge base not found: " + kbId);
            }
            throw new BizException(ErrorCode.STATE_CONFLICT, "knowledge base version conflict, refresh and retry");
        }
        if (acl != null) {
            // ACL 变更立即生效：先清空明细再按新范围重建（检索实时读取 ACL，无缓存延迟）
            aclMapper.deleteByKb(tenantId, kbId);
            replaceAcl(tenantId, kbId, acl);
        }
        if (request.sensitivityLevel() != null
                && !Objects.equals(previousSensitivity, kb.getSensitivityLevel())) {
            // 密级变更立即生效：同步重算本库已有切片的有效密级，保证检索脱敏与库密级一致
            chunkMapper.updateSensitivityByKb(tenantId, kbId, kb.getSensitivityLevel());
        }
        if (targetModel != null) {
            // 模型迁移与本次编辑同事务：活跃任务存在则 A0430 整体回滚（行锁+countActive 口径与 7.9 一致）
            long userId = KbIds.parseId(user.userId(), "userId");
            enqueueReindexJob(tenantId, kbId, userId, "embedding model migration: " + targetModel, targetModel);
        }
        KnowledgeBase saved = kbMapper.selectActive(kbId, tenantId);
        return toView(saved, aclMapper.selectByKb(tenantId, kbId));
    }

    // ------------------------------------------------------------------ 7.5 删除

    @Override
    @Transactional
    public DeleteKnowledgeBaseResponse delete(String kbIdRaw, String reauthToken) {
        UserPrincipal user = access.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long kbId = parseId(kbIdRaw, "kbId");
        KnowledgeBase kb = access.requireKb(tenantId, kbId);
        access.requireDelete(kb, user);
        // 二次验证统一走 ReauthGuard：缺失/过期/已使用 → 403/A0340，格式非法 → 400/A0402
        reauthGuard.require(reauthToken);
        long startNanos = System.nanoTime();
        long propagationTaskId = SnowflakeIdGenerator.nextId();

        List<Long> docIds = linkMapper.selectDocumentIds(tenantId, kbId);
        kbMapper.softDelete(kbId, tenantId);
        chunkMapper.deleteByKb(tenantId, kbId);
        linkMapper.deleteByKb(tenantId, kbId);
        aclMapper.deleteByKb(tenantId, kbId);

        // 删除传播：仅属于本库的文档随知识库一起删除（软删文档记录）；仍被其他库引用的文档只解除本库关联与切片
        for (Long docId : docIds) {
            long refs = linkMapper.countActiveRefs(tenantId, docId);
            if (refs == 0) {
                documentMapper.softDelete(docId, tenantId);
            } else {
                long remaining = chunkMapper.countByDocument(tenantId, docId);
                documentMapper.updateIndexSummary(docId, tenantId,
                        remaining > 0 ? "INDEXED" : "NOT_INDEXED", Math.toIntExact(remaining));
            }
        }

        long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        writeAudit(user, tenantId, userId, kb, "KB_DELETE", KbHash.sha256Hex("kb:" + kbId));
        taskRecordMapper.insertTaskRecord(propagationTaskId, tenantId, userId,
                "KB_DELETE_PROPAGATION", "知识库删除传播", "SUCCEEDED",
                toJson(Map.of("kbId", String.valueOf(kbId))),
                "已删除知识库并清理 " + docIds.size() + " 篇关联文档的切片与向量",
                toJson(Map.of("kbId", String.valueOf(kbId),
                        "documentIds", docIds.stream().map(String::valueOf).toList())),
                100, elapsedMs);
        return new DeleteKnowledgeBaseResponse(String.valueOf(kbId), true, String.valueOf(propagationTaskId));
    }

    // ------------------------------------------------------------------ 7.6 知识库内文档列表

    @Override
    public PageResult<DocumentSummary> listDocuments(String kbIdRaw, String parseStatus, String indexStatus,
                                                     String keyword, Integer pageNum, Integer pageSize) {
        UserPrincipal user = access.requireUser();
        access.requirePermission(user, KbAccessService.PERM_READ);
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long kbId = parseId(kbIdRaw, "kbId");
        KnowledgeBase kb = access.requireKb(tenantId, kbId);
        if (!access.canRead(kb, user)) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "knowledge base is not visible to current user: " + kbId);
        }

        String parse = null;
        if (StringUtils.hasText(parseStatus)) {
            parse = parseStatus.trim().toUpperCase(Locale.ROOT);
            if (!PARSE_STATUSES.contains(parse)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid parseStatus: " + parseStatus);
            }
        }
        String index = null;
        if (StringUtils.hasText(indexStatus)) {
            index = indexStatus.trim().toUpperCase(Locale.ROOT);
            if (!INDEX_STATUSES.contains(index)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid indexStatus: " + indexStatus);
            }
        }
        String kw = StringUtils.hasText(keyword) ? escapeLike(keyword.trim()) : null;

        int page = (pageNum == null || pageNum < 1) ? 1 : pageNum;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize must be between 1 and 100");
        }
        long total = linkMapper.countDocuments(tenantId, kbId, parse, index, kw);
        if (total == 0) {
            return PageResult.empty(page, size);
        }
        long pages = (total + size - 1) / size;
        if (page > pages) {
            page = (int) pages;
        }
        long offset = (long) (page - 1) * size;
        List<DocumentSummaryRow> rows = linkMapper.selectDocuments(tenantId, kbId, parse, index, kw, size, offset);
        List<DocumentSummary> list = rows.stream()
                .map(r -> new DocumentSummary(
                        String.valueOf(r.getDocumentId()),
                        nullToEmpty(r.getName()),
                        r.getFileId() == null ? "" : String.valueOf(r.getFileId()),
                        nullToEmpty(r.getFileType()),
                        r.getSizeBytes() == null ? 0L : r.getSizeBytes(),
                        nullToEmpty(r.getSensitivityLevel()),
                        nullToEmpty(r.getParseStatus()),
                        nullToEmpty(r.getIndexStatus()),
                        r.getChunkCount() == null ? 0 : r.getChunkCount(),
                        TimeFormat.gmt(r.getUpdatedAt()),
                        TimeFormat.gmt(r.getCreatedAt())))
                .toList();
        return PageResult.of(page, size, total, list);
    }

    // ------------------------------------------------------------------ 7.7 添加文档

    @Override
    @Transactional
    public AddDocumentsResponse addDocuments(String kbIdRaw, AddDocumentsRequest request) {
        UserPrincipal user = access.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long kbId = parseId(kbIdRaw, "kbId");
        KnowledgeBase kb = access.requireKb(tenantId, kbId);
        access.requireManage(kb, user);
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "request body is required");
        }
        List<Long> ids = normalizeDocumentIds(request.documentIds());
        List<Document> docs = documentMapper.selectActiveByIds(tenantId, ids);
        if (docs.size() != ids.size()) {
            throw new BizException(ErrorCode.NOT_FOUND, "one or more documents do not exist in current tenant");
        }
        Map<Long, Document> docById = new LinkedHashMap<>();
        for (Document doc : docs) {
            docById.put(doc.getId(), doc);
        }
        // 只能把当前用户自己可见范围内的文档加入知识库：防止部门主管等通过文档 ID 把他人不可见文档
        // 加入知识库后再经由检索/下载读取内容
        for (Long docId : ids) {
            docAccess.requireReadable(docById.get(docId), user);
        }

        long startNanos = System.nanoTime();
        long taskId = SnowflakeIdGenerator.nextId();
        int version = kb.getIndexVersion() == null ? 0 : kb.getIndexVersion();
        int indexedDocs = 0;
        int totalChunks = 0;
        for (Long docId : ids) {
            // 返回 0 表示关联已存在：忽略重复，不报错
            if (linkMapper.insertLink(tenantId, kbId, docId, userId) == 0) {
                continue;
            }
            Document doc = docById.get(docId);
            // 清理可能残留的旧切片（例如上次移除失败）
            chunkMapper.deleteByKbDocument(tenantId, kbId, docId);
            int chunkCount = indexService.insertChunks(kb, doc, version);
            linkMapper.updateIndexState(tenantId, kbId, docId, "INDEXED", chunkCount);
            indexService.refreshDocumentSummary(kb, docId);
            indexedDocs++;
            totalChunks += chunkCount;
        }
        indexService.refreshCounters(kb);
        kbMapper.updateIndexState(kbId, tenantId, "READY", version,
                OffsetDateTime.now(ZoneOffset.UTC), "");
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);

        List<String> idStrings = ids.stream().map(String::valueOf).toList();
        taskRecordMapper.insertTaskRecord(taskId, tenantId, userId, "KB_DOCUMENT_INDEX", "知识库文档切片与向量化",
                "SUCCEEDED",
                toJson(Map.of("kbId", String.valueOf(kbId), "documentIds", idStrings)),
                "已为 " + indexedDocs + " 篇文档生成 " + totalChunks + " 个切片",
                toJson(Map.of("kbId", String.valueOf(kbId), "indexedDocuments", indexedDocs, "chunks", totalChunks)),
                100, elapsedMs);
        return new AddDocumentsResponse(String.valueOf(taskId), "CREATED", idStrings);
    }

    // ------------------------------------------------------------------ 7.8 移除文档

    @Override
    @Transactional
    public RemoveDocumentResponse removeDocument(String kbIdRaw, String documentIdRaw) {
        UserPrincipal user = access.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long kbId = parseId(kbIdRaw, "kbId");
        long documentId = parseId(documentIdRaw, "documentId");
        KnowledgeBase kb = access.requireKb(tenantId, kbId);
        access.requireManage(kb, user);

        long link = linkMapper.countLink(tenantId, kbId, documentId);
        if (link > 0) {
            chunkMapper.deleteByKbDocument(tenantId, kbId, documentId);
            linkMapper.deleteLink(tenantId, kbId, documentId);
            indexService.refreshCounters(kb);
            // 文档本身保留在“我的文档”；仅按剩余切片重算其索引摘要
            long remaining = chunkMapper.countByDocument(tenantId, documentId);
            documentMapper.updateIndexSummary(documentId, tenantId,
                    remaining > 0 ? "INDEXED" : "NOT_INDEXED", Math.toIntExact(remaining));
        }
        return new RemoveDocumentResponse(String.valueOf(documentId), "REMOVING");
    }

    // ------------------------------------------------------------------ 7.9 重建索引

    @Override
    @Transactional
    public ReindexResponse reindex(String kbIdRaw, ReindexRequest request) {
        UserPrincipal user = access.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long kbId = parseId(kbIdRaw, "kbId");
        KnowledgeBase kb = access.requireKb(tenantId, kbId);
        access.requireManage(kb, user);

        String reason = request == null || request.reason() == null ? "" : request.reason().trim();
        if (reason.length() > 200) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "reason must be at most 200 characters");
        }
        // B1 目标模型解析：显式值校验白名单；未传时——配置了密钥 → 全局活跃模型（顺带迁移），
        // 无密钥 → 沿用 kb 当前模型（哈希重建，行为与 V1.0 一致）。
        String requested = request == null ? null : request.embeddingModel();
        String targetModel;
        if (StringUtils.hasText(requested)) {
            targetModel = validateEmbeddingModel(requested, null);
        } else {
            String active = embeddingService.activeModelId();
            String kbModel = StringUtils.hasText(kb.getEmbeddingModel())
                    ? kb.getEmbeddingModel() : com.yushou.api.knowledge.service.EmbeddingService.LOCAL_HASH_MODEL;
            targetModel = com.yushou.api.knowledge.service.EmbeddingService.LOCAL_HASH_MODEL.equals(active)
                    ? kbModel : active;
        }
        long jobId = enqueueReindexJob(tenantId, kbId, userId, reason, targetModel);
        return new ReindexResponse(String.valueOf(jobId), String.valueOf(kbId), "PENDING");
    }

    /**
     * 7.9 重建任务创建（reindex 与 7.4 模型迁移共用）：
     * 行锁串行化同一知识库的并发重建请求，活跃任务检查与任务创建在同一事务内完成，
     * 提交时任务仍为 PENDING（真正异步执行），后续请求的 countActive 可稳定命中 A0430。
     * 重建由 KbReindexJobWorker 异步执行：期间 indexVersion 不变，检索继续使用旧索引；
     * 完成后原子切换版本与模型标识并清理旧切片。
     */
    private long enqueueReindexJob(long tenantId, long kbId, long userId, String reason, String targetModel) {
        KnowledgeBase locked = kbMapper.lockActive(kbId, tenantId);
        if (locked == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "knowledge base not found: " + kbId);
        }
        if (reindexJobMapper.countActive(tenantId, kbId) > 0) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "a reindex job is already in progress for this knowledge base");
        }

        int fromVersion = locked.getIndexVersion() == null ? 0 : locked.getIndexVersion();
        int toVersion = fromVersion + 1;
        int totalDocs = Math.toIntExact(linkMapper.countActiveDocuments(tenantId, kbId));
        long jobId = SnowflakeIdGenerator.nextId();

        KnowledgeBaseReindexJob job = new KnowledgeBaseReindexJob();
        job.setId(jobId);
        job.setTenantId(tenantId);
        job.setKbId(kbId);
        job.setReason(reason);
        job.setStatus("PENDING");
        job.setFromIndexVersion(fromVersion);
        job.setToIndexVersion(toVersion);
        job.setTargetEmbeddingModel(targetModel == null ? "" : targetModel);
        job.setTotalDocs(totalDocs);
        job.setProcessedDocs(0);
        job.setErrorMessage("");
        job.setCreatedBy(userId);
        reindexJobMapper.insert(job);
        kbMapper.updateIndexStatus(kbId, tenantId, "REBUILDING");
        return jobId;
    }

    // ------------------------------------------------------------------ 内部校验与组装

    private String validateName(String name) {
        if (!StringUtils.hasText(name)) {
            throw new BizException(ErrorCode.PARAM_MISSING, "name is required");
        }
        String value = name.trim();
        if (value.length() > 64) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "name must be at most 64 characters");
        }
        return value;
    }

    private String validateDescription(String description) {
        if (description == null) {
            return "";
        }
        String value = description.trim();
        if (value.length() > 500) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "description must be at most 500 characters");
        }
        return value;
    }

    private String validateSensitivity(String level) {
        if (!StringUtils.hasText(level)) {
            throw new BizException(ErrorCode.PARAM_MISSING, "sensitivityLevel is required");
        }
        String value = level.trim().toUpperCase(Locale.ROOT);
        if ("L4".equals(value)) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "L4 is not allowed in platform");
        }
        if (!SENSITIVITY_LEVELS.contains(value)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sensitivityLevel: " + level);
        }
        return value;
    }

    private String validateEmbeddingModel(String value, String defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "embeddingModel must not be blank");
        }
        if (trimmed.length() > 64) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "embeddingModel must be at most 64 characters");
        }
        // B1 白名单：仅本地哈希或 DashScope text-embedding 系列，非法模型写库前拦截
        if (!com.yushou.api.knowledge.service.EmbeddingService.LOCAL_HASH_MODEL.equals(trimmed)
                && !trimmed.startsWith("text-embedding-")) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid embeddingModel: " + trimmed);
        }
        return trimmed;
    }

    private ValidatedAcl validateAcl(AclInput acl) {
        if (acl == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "acl is required");
        }
        if (!StringUtils.hasText(acl.scope())) {
            throw new BizException(ErrorCode.PARAM_MISSING, "acl.scope is required");
        }
        String scope = acl.scope().trim().toUpperCase(Locale.ROOT);
        if (!ACL_SCOPES.contains(scope)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid acl.scope: " + acl.scope());
        }
        List<String> deptIds = normalizeIds(acl.deptIds(), "acl.deptIds");
        List<String> roleCodes = normalizeRoleCodes(acl.roleCodes());
        List<String> userIds = normalizeIds(acl.userIds(), "acl.userIds");
        switch (scope) {
            case "DEPT" -> {
                if (deptIds.isEmpty()) {
                    throw new BizException(ErrorCode.PARAM_MISSING, "acl.deptIds is required when scope=DEPT");
                }
            }
            case "ROLE" -> {
                if (roleCodes.isEmpty()) {
                    throw new BizException(ErrorCode.PARAM_MISSING, "acl.roleCodes is required when scope=ROLE");
                }
            }
            case "USER" -> {
                if (userIds.isEmpty()) {
                    throw new BizException(ErrorCode.PARAM_MISSING, "acl.userIds is required when scope=USER");
                }
            }
            default -> {
                // ALL：忽略传入的明细数组，租户内所有登录用户可见
                deptIds = List.of();
                roleCodes = List.of();
                userIds = List.of();
            }
        }
        return new ValidatedAcl(scope, deptIds, roleCodes, userIds);
    }

    private List<String> normalizeIds(List<String> raw, String field) {
        if (raw == null) {
            return List.of();
        }
        if (raw.size() > MAX_ACL_ITEMS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, field + " supports at most " + MAX_ACL_ITEMS + " entries");
        }
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String item : raw) {
            if (!StringUtils.hasText(item)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid id in " + field);
            }
            String value = item.trim();
            long parsed;
            try {
                parsed = Long.parseLong(value);
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid id in " + field + ": " + value);
            }
            if (parsed <= 0) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid id in " + field + ": " + value);
            }
            set.add(String.valueOf(parsed));
        }
        return new ArrayList<>(set);
    }

    private List<String> normalizeRoleCodes(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        if (raw.size() > MAX_ACL_ITEMS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "acl.roleCodes supports at most " + MAX_ACL_ITEMS + " entries");
        }
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String item : raw) {
            if (!StringUtils.hasText(item)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid roleCode in acl.roleCodes");
            }
            String value = item.trim();
            if (value.length() > 64) {
                throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "roleCode must be at most 64 characters");
            }
            set.add(value);
        }
        return new ArrayList<>(set);
    }

    private void replaceAcl(long tenantId, long kbId, ValidatedAcl acl) {
        if ("ALL".equals(acl.scope())) {
            return;
        }
        for (String v : acl.deptIds()) {
            aclMapper.insert(tenantId, kbId, "DEPT", v);
        }
        for (String v : acl.roleCodes()) {
            aclMapper.insert(tenantId, kbId, "ROLE", v);
        }
        for (String v : acl.userIds()) {
            aclMapper.insert(tenantId, kbId, "USER", v);
        }
    }

    private List<Long> normalizeDocumentIds(List<String> raw) {
        if (raw == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "documentIds is required");
        }
        if (raw.isEmpty() || raw.size() > MAX_DOCUMENT_IDS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "documentIds must contain 1 to 50 ids");
        }
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (String item : raw) {
            if (!StringUtils.hasText(item)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid documentId in documentIds");
            }
            long id;
            try {
                id = Long.parseLong(item.trim());
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid documentId: " + item);
            }
            if (id <= 0) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid documentId: " + item);
            }
            ids.add(id);
        }
        if (ids.size() > MAX_DOCUMENT_IDS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "documentIds must contain 1 to 50 ids");
        }
        return new ArrayList<>(ids);
    }

    private Map<Long, List<AclRow>> loadAcl(long tenantId, List<Long> kbIds) {
        Map<Long, List<AclRow>> map = new LinkedHashMap<>();
        if (kbIds.isEmpty()) {
            return map;
        }
        for (KnowledgeBaseAclMapper.AclRowWithKb row : aclMapper.selectByKbIds(tenantId, kbIds)) {
            map.computeIfAbsent(row.getKbId(), k -> new ArrayList<>()).add(row);
        }
        return map;
    }

    private KnowledgeBaseView toView(KnowledgeBase kb, List<AclRow> aclRows) {
        return new KnowledgeBaseView(
                String.valueOf(kb.getId()),
                nullToEmpty(kb.getName()),
                nullToEmpty(kb.getDescription()),
                toAclView(kb.getAclScope(), aclRows),
                nullToEmpty(kb.getSensitivityLevel()),
                Boolean.TRUE.equals(kb.getEnabled()),
                String.valueOf(kb.getOwnerId()),
                nullToEmpty(kb.getOwnerName()),
                kb.getDocumentCount() == null ? 0 : kb.getDocumentCount(),
                kb.getChunkCount() == null ? 0 : kb.getChunkCount(),
                nullToEmpty(kb.getEmbeddingModel()),
                nullToEmpty(kb.getIndexStatus()),
                kb.getIndexVersion() == null ? 0 : kb.getIndexVersion(),
                kb.getVersion() == null ? 0 : kb.getVersion(),
                TimeFormat.gmt(kb.getCreatedAt()),
                TimeFormat.gmt(kb.getUpdatedAt()));
    }

    private AclView toAclView(String scope, List<AclRow> rows) {
        String normalizedScope = StringUtils.hasText(scope) ? scope : "ALL";
        if ("ALL".equals(normalizedScope)) {
            return new AclView("ALL", List.of(), List.of(), List.of());
        }
        List<String> deptIds = new ArrayList<>();
        List<String> roleCodes = new ArrayList<>();
        List<String> userIds = new ArrayList<>();
        if (rows != null) {
            for (AclRow row : rows) {
                if ("DEPT".equals(row.getSubjectType())) {
                    deptIds.add(row.getSubjectKey());
                } else if ("ROLE".equals(row.getSubjectType())) {
                    roleCodes.add(row.getSubjectKey());
                } else if ("USER".equals(row.getSubjectType())) {
                    userIds.add(row.getSubjectKey());
                }
            }
        }
        return new AclView(normalizedScope, deptIds, roleCodes, userIds);
    }

    private void writeAudit(UserPrincipal user, long tenantId, long userId, KnowledgeBase kb,
                            String action, String paramsDigest) {
        try {
            String traceId = TraceContext.currentOrNew();
            auditRecordMapper.insertRecord(
                    SnowflakeIdGenerator.nextId(),
                    StringUtils.hasText(traceId) && traceId.length() <= 32 ? traceId : "-",
                    tenantId,
                    userId,
                    access.resolveUserName(tenantId, userId),
                    toJson(user.roles()),
                    action,
                    "KNOWLEDGE_BASE",
                    String.valueOf(kb.getId()),
                    paramsDigest,
                    OffsetDateTime.now(ZoneOffset.UTC));
        } catch (Exception ignored) {
            // 审计写入不阻断业务主流程
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialize failed", e);
        }
    }

    private long parseId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.PARAM_MISSING, field + " is required");
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
        }
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private record ValidatedAcl(String scope, List<String> deptIds, List<String> roleCodes, List<String> userIds) {
    }
}
