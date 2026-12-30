# 附录 A 枚举对照表（57 枚举 · 新 V1 基线）

> 依据：`server/yushou-api/src/main/resources/db/migration/V1__init_schema.sql`（与 B 机实库一致）
> 对应实体包：`com.yushou.model.enums`（每枚举一个独立类）
> 生成时间：2026-12-24

共 **57 个枚举**，命名规则为「表名驼峰 + 列名驼峰」，取值与 V1 脚本的 CHECK 约束一一对应。

## 枚举总表

| # | 枚举类名 | 来源表.列 | 取值 |
|---|---|---|---|
| 1 | TenantStatus | tenant.status | ACTIVE / SUSPENDED / CLOSED |
| 2 | DepartmentStatus | department.status | ACTIVE / DISABLED |
| 3 | AppUserStatus | app_user.status | ACTIVE / DISABLED / LEFT |
| 4 | RoleDataScope | role.data_scope | SELF / DEPT / CUSTOM_DEPT / ALL |
| 5 | FileObjectBizType | file_object.biz_type | MEETING_AUDIO / ATTACHMENT / IMAGE / DOCUMENT / EXPORT |
| 6 | FileObjectStatus | file_object.status | AVAILABLE / REJECTED |
| 7 | KnowledgeBaseAclScope | knowledge_base.acl_scope | ALL / DEPT / ROLE / USER |
| 8 | KnowledgeBaseSensitivityLevel | knowledge_base.sensitivity_level | L1 / L2 / L3 |
| 9 | KnowledgeBaseIndexStatus | knowledge_base.index_status | READY / INDEXING / REBUILDING / FAILED |
| 10 | KnowledgeBaseAclSubjectType | knowledge_base_acl.subject_type | DEPT / ROLE / USER |
| 11 | DocumentFileType | document.file_type | DOC / DOCX / PDF / PPT / PPTX / XLS / XLSX / TXT / MD / IMAGE |
| 12 | DocumentSensitivityLevel | document.sensitivity_level | L1 / L2 / L3 |
| 13 | DocumentParseStatus | document.parse_status | PARSING / PARSED / FAILED |
| 14 | DocumentIndexStatus | document.index_status | NOT_INDEXED / INDEXING / INDEXED / FAILED / REMOVING |
| 15 | KnowledgeBaseDocumentIndexStatus | knowledge_base_document.index_status | NOT_INDEXED / INDEXING / INDEXED / FAILED / REMOVING |
| 16 | DocumentChunkSensitivityLevel | document_chunk.sensitivity_level | L1 / L2 / L3 |
| 17 | KnowledgeBaseReindexJobStatus | knowledge_base_reindex_job.status | PENDING / RUNNING / SUCCEEDED / FAILED / CANCELLED |
| 18 | ConversationMessageRole | conversation_message.role | USER / ASSISTANT |
| 19 | ConversationMessageStatus | conversation_message.status | COMPLETED / GENERATING / FAILED |
| 20 | MessageFeedbackFeedbackType | message_feedback.feedback_type | LIKE / DISLIKE / CORRECTION |
| 21 | TaskStatus | task.status | CREATED / PLANNING / RUNNING / WAITING_CONFIRM / PAUSED / SUCCEEDED / FAILED / CANCELLED |
| 22 | TaskStepStatus | task_step.status | PENDING / RUNNING / WAITING_CONFIRM / SUCCEEDED / FAILED / SKIPPED / CANCELLED |
| 23 | ConfirmationConfirmationType | confirmation.confirmation_type | CALENDAR_CREATE / CALENDAR_UPDATE / CALENDAR_DELETE / WORK_ITEM_SYNC / MINUTES_DISTRIBUTE / MESSAGE_SEND / DOCUMENT_DELETE / APPROVAL_SUBMIT |
| 24 | ConfirmationRiskLevel | confirmation.risk_level | LOW / MEDIUM / HIGH |
| 25 | ConfirmationStatus | confirmation.status | PENDING / EXECUTING / EXECUTED / REJECTED / FAILED / EXPIRED / CANCELLED |
| 26 | IdempotencyRecordStatus | idempotency_record.status | PROCESSING / SUCCEEDED / FAILED |
| 27 | MeetingStatus | meeting.status | CREATED / TRANSCRIBING / TRANSCRIBED / MINUTES_GENERATING / MINUTES_READY / FAILED |
| 28 | MeetingTranscriptionSource | meeting_transcription.source | UPLOAD / FEISHU_MINUTES（接口仅支持 UPLOAD，后者仅兼容历史数据） |
| 29 | MeetingTranscriptionStatus | meeting_transcription.status | PENDING / PROCESSING / COMPLETED / FAILED |
| 30 | MeetingMinuteStatus | meeting_minute.status | GENERATING / DRAFT / CONFIRMED |
| 31 | MeetingMinuteVersionChangeType | meeting_minute_version.change_type | AI_GENERATED / MANUAL_EDIT |
| 32 | ScheduleDraftSource | schedule_draft.source | NATURAL_LANGUAGE / STRUCTURED |
| 33 | ScheduleDraftStatus | schedule_draft.status | DRAFT / READY / CONFLICT |
| 34 | ScheduleSource | schedule.source | PLATFORM / FEISHU |
| 35 | ScheduleSyncStatus | schedule.sync_status | PENDING_CONFIRM / SYNCED / SYNC_FAILED |
| 36 | ScheduleStatus | schedule.status | ACTIVE / CANCELLED |
| 37 | WorkItemStatus | work_item.status | TODO / DOING / DONE / CANCELLED |
| 38 | WorkItemPriority | work_item.priority | LOW / MEDIUM / HIGH / URGENT |
| 39 | WorkItemSourceType | work_item.source_type | MANUAL / MEETING_MINUTES / CONVERSATION / DOCUMENT / MESSAGE |
| 40 | WorkItemSyncStatus | work_item.sync_status | NOT_SYNCED / PENDING_CONFIRM / PENDING_SYNC / SYNCING / SYNCED / SYNC_FAILED |
| 41 | ConnectorStatus | connector.status | HEALTHY / DEGRADED / DISABLED |
| 42 | ToolRegistryRiskLevel | tool_registry.risk_level | READ / WRITE_SENSITIVE |
| 43 | WebhookEventStatus | webhook_event.status | RECEIVED / PROCESSING / PROCESSED / FAILED / IGNORED |
| 44 | NotificationMessageType | notification.message_type | TASK_PROGRESS / CONFIRM_REQUIRED / TASK_SUCCEEDED / TASK_FAILED / REMINDER / SYSTEM |
| 45 | NotificationReadStatus | notification.read_status | UNREAD / READ |
| 46 | ExportTaskSourceType | export_task.source_type | MEETING_MINUTES / TASK_RESULT / DOCUMENT_DRAFT / WORK_ITEM_BOARD / AUDIT_LOG |
| 47 | ExportTaskFormat | export_task.format | DOCX / PDF / XLSX / CSV |
| 48 | ExportTaskStatus | export_task.status | PENDING / PROCESSING / SUCCEEDED / FAILED |
| 49 | AuditLogActorType | audit_log.actor_type | USER / AGENT_ON_BEHALF / SERVICE |
| 50 | AuditLogResult | audit_log.result | SUCCESS / FAILED |
| 51 | DataRetentionPolicyAction | data_retention_policy.action | DELETE / ARCHIVE / ANONYMIZE |
| 52 | OrganizationSyncJobMode | organization_sync_job.mode | INCREMENTAL / FULL |
| 53 | OrganizationSyncJobStatus | organization_sync_job.status | PENDING / RUNNING / SUCCEEDED / FAILED |
| 54 | ModelConfigProvider | model_config.provider | DEEPSEEK / QWEN / ZHIPU / PRIVATE_OPENAI_COMPAT |
| 55 | PromptVersionStatus | prompt_version.status | DRAFT / PUBLISHED / ARCHIVED |
| 56 | ModelCallLogCallType | model_call_log.call_type | CHAT / EMBEDDING / ASR / OCR / RERANK |
| 57 | EvalRunStatus | eval_run.status | PENDING / RUNNING / SUCCEEDED / FAILED |

---

## 说明

1. **枚举类已生成**：这 57 个枚举的独立 `.java` 文件已放在 `com.yushou.model.enums` 包，命名与上表「枚举类名」完全一致。
2. **取值以 V1 脚本为准**：任何枚举值变更，应同步新增 `V<N>__...` 迁移脚本修改 CHECK 约束，并同步更新对应枚举类与本表。
3. **注意敏感字段**：`ToolRegistryRiskLevel`（READ / WRITE_SENSITIVE）用于工具注册表的风险等级，与 `ConfirmationRiskLevel`（LOW / MEDIUM / HIGH）是两个不同的枚举，勿混用。
