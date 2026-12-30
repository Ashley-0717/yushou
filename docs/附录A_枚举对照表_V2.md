# 附录 A 枚举对照表（57 枚举 · V2 基线，对齐 Flyway V1~V17 / 接口设计文档 V1.5）

> 依据：`server/yushou-api/src/main/resources/db/migration/V1__init_schema.sql` 及 `V4~V17` 增量脚本（与线上库一致）
> 对应实体包：`com.yushou.model.enums`（每枚举一个独立类）
> 上一版：`附录A_枚举对照表.md`（新 V1 基线，2026-12-24）；本版生成时间：2026-12-28（2026-12-29 补充 V16/V17 新表）
> 语义准绳：`docs/08_御助手接口设计文档_V1.5.md` 附录 A 与 1.5 节数据库变更

共 **57 个枚举类**（与 V1 基线一致，未新增枚举类），命名规则为「表名驼峰 + 列名驼峰」；取值与库内 CHECK 约束一一对应。V2 相对 V1 的**枚举取值变更 2 处**、**库级新增枚举列 3 处**（尚无独立枚举类）、**新增表 2 张**、**新增数值列 1 个**，详见文末「V2 变更清单」。2026-12-29 补充：V16/V17 新增 `document_summary` 表（摘要正文/JSONB 引用/生成位），无枚举列、无 CHECK，枚举类数量不变。

## 枚举总表

| # | 枚举类名 | 来源表.列 | 取值 | V2 变更 |
|---|---|---|---|---|
| 1 | TenantStatus | tenant.status | ACTIVE / SUSPENDED / CLOSED | |
| 2 | DepartmentStatus | department.status | ACTIVE / DISABLED | |
| 3 | AppUserStatus | app_user.status | ACTIVE / DISABLED / LEFT | |
| 4 | RoleDataScope | role.data_scope | SELF / DEPT / CUSTOM_DEPT / ALL | |
| 5 | FileObjectBizType | file_object.biz_type | MEETING_AUDIO / ATTACHMENT / IMAGE / DOCUMENT / EXPORT / **AVATAR** | **V5 新增 AVATAR**（库 CHECK 已含；Java 枚举类暂未同步，见下方说明） |
| 6 | FileObjectStatus | file_object.status | AVAILABLE / REJECTED | |
| 7 | KnowledgeBaseAclScope | knowledge_base.acl_scope | ALL / DEPT / ROLE / USER | |
| 8 | KnowledgeBaseSensitivityLevel | knowledge_base.sensitivity_level | L1 / L2 / L3 | |
| 9 | KnowledgeBaseIndexStatus | knowledge_base.index_status | READY / INDEXING / REBUILDING / FAILED | |
| 10 | KnowledgeBaseAclSubjectType | knowledge_base_acl.subject_type | DEPT / ROLE / USER | |
| 11 | DocumentFileType | document.file_type | DOC / DOCX / PDF / PPT / PPTX / XLS / XLSX / TXT / MD / IMAGE | |
| 12 | DocumentSensitivityLevel | document.sensitivity_level | L1 / L2 / L3 | |
| 13 | DocumentParseStatus | document.parse_status | PARSING / PARSED / FAILED | |
| 14 | DocumentIndexStatus | document.index_status | NOT_INDEXED / INDEXING / INDEXED / FAILED / REMOVING | |
| 15 | KnowledgeBaseDocumentIndexStatus | knowledge_base_document.index_status | NOT_INDEXED / INDEXING / INDEXED / FAILED / REMOVING | |
| 16 | DocumentChunkSensitivityLevel | document_chunk.sensitivity_level | L1 / L2 / L3 | |
| 17 | KnowledgeBaseReindexJobStatus | knowledge_base_reindex_job.status | PENDING / RUNNING / SUCCEEDED / FAILED / CANCELLED | |
| 18 | ConversationMessageRole | conversation_message.role | USER / ASSISTANT | |
| 19 | ConversationMessageStatus | conversation_message.status | COMPLETED / GENERATING / FAILED | |
| 20 | MessageFeedbackFeedbackType | message_feedback.feedback_type | LIKE / DISLIKE / CORRECTION | |
| 21 | TaskStatus | task.status | CREATED / PLANNING / RUNNING / WAITING_CONFIRM / PAUSED / SUCCEEDED / FAILED / CANCELLED | |
| 22 | TaskStepStatus | task_step.status | PENDING / RUNNING / WAITING_CONFIRM / SUCCEEDED / FAILED / SKIPPED / CANCELLED | |
| 23 | ConfirmationConfirmationType | confirmation.confirmation_type | CALENDAR_CREATE / CALENDAR_UPDATE / CALENDAR_DELETE / WORK_ITEM_SYNC / MINUTES_DISTRIBUTE / MESSAGE_SEND / DOCUMENT_DELETE / APPROVAL_SUBMIT / **CALENDAR_INVITE** | **V6 新增 CALENDAR_INVITE**（库 CHECK 与 Java 枚举类均已同步） |
| 24 | ConfirmationRiskLevel | confirmation.risk_level | LOW / MEDIUM / HIGH | |
| 25 | ConfirmationStatus | confirmation.status | PENDING / EXECUTING / EXECUTED / REJECTED / FAILED / EXPIRED / CANCELLED | |
| 26 | IdempotencyRecordStatus | idempotency_record.status | PROCESSING / SUCCEEDED / FAILED | |
| 27 | MeetingStatus | meeting.status | CREATED / TRANSCRIBING / TRANSCRIBED / MINUTES_GENERATING / MINUTES_READY / FAILED | |
| 28 | MeetingTranscriptionSource | meeting_transcription.source | UPLOAD / FEISHU_MINUTES（接口仅支持 UPLOAD，后者仅兼容历史数据） | |
| 29 | MeetingTranscriptionStatus | meeting_transcription.status | PENDING / PROCESSING / COMPLETED / FAILED | |
| 30 | MeetingMinuteStatus | meeting_minute.status | GENERATING / DRAFT / CONFIRMED | |
| 31 | MeetingMinuteVersionChangeType | meeting_minute_version.change_type | AI_GENERATED / MANUAL_EDIT | |
| 32 | ScheduleDraftSource | schedule_draft.source | NATURAL_LANGUAGE / STRUCTURED | |
| 33 | ScheduleDraftStatus | schedule_draft.status | DRAFT / READY / CONFLICT | |
| 34 | ScheduleSource | schedule.source | PLATFORM / FEISHU | |
| 35 | ScheduleSyncStatus | schedule.sync_status | PENDING_CONFIRM / SYNCED / SYNC_FAILED | |
| 36 | ScheduleStatus | schedule.status | ACTIVE / CANCELLED | |
| 37 | WorkItemStatus | work_item.status | TODO / DOING / DONE / CANCELLED | |
| 38 | WorkItemPriority | work_item.priority | LOW / MEDIUM / HIGH / URGENT | |
| 39 | WorkItemSourceType | work_item.source_type | MANUAL / MEETING_MINUTES / CONVERSATION / DOCUMENT / MESSAGE | |
| 40 | WorkItemSyncStatus | work_item.sync_status | NOT_SYNCED / PENDING_CONFIRM / PENDING_SYNC / SYNCING / SYNCED / SYNC_FAILED | |
| 41 | ConnectorStatus | connector.status | HEALTHY / DEGRADED / DISABLED | |
| 42 | ToolRegistryRiskLevel | tool_registry.risk_level | READ / WRITE_SENSITIVE | |
| 43 | WebhookEventStatus | webhook_event.status | RECEIVED / PROCESSING / PROCESSED / FAILED / IGNORED | |
| 44 | NotificationMessageType | notification.message_type | TASK_PROGRESS / CONFIRM_REQUIRED / TASK_SUCCEEDED / TASK_FAILED / REMINDER / SYSTEM | 取值不变；V1.5 明确 `CONFIRM_REQUIRED`/`REMINDER` 用于日程邀请与提醒，`bizType=SCHEDULE` |
| 45 | NotificationReadStatus | notification.read_status | UNREAD / READ | |
| 46 | ExportTaskSourceType | export_task.source_type | MEETING_MINUTES / TASK_RESULT / DOCUMENT_DRAFT / WORK_ITEM_BOARD / AUDIT_LOG | |
| 47 | ExportTaskFormat | export_task.format | DOCX / PDF / XLSX / CSV | |
| 48 | ExportTaskStatus | export_task.status | PENDING / PROCESSING / SUCCEEDED / FAILED | |
| 49 | AuditLogActorType | audit_log.actor_type | USER / AGENT_ON_BEHALF / SERVICE | |
| 50 | AuditLogResult | audit_log.result | SUCCESS / FAILED | |
| 51 | DataRetentionPolicyAction | data_retention_policy.action | DELETE / ARCHIVE / ANONYMIZE | |
| 52 | OrganizationSyncJobMode | organization_sync_job.mode | INCREMENTAL / FULL | |
| 53 | OrganizationSyncJobStatus | organization_sync_job.status | PENDING / RUNNING / SUCCEEDED / FAILED | |
| 54 | ModelConfigProvider | model_config.provider | DEEPSEEK / QWEN / ZHIPU / PRIVATE_OPENAI_COMPAT | |
| 55 | PromptVersionStatus | prompt_version.status | DRAFT / PUBLISHED / ARCHIVED | |
| 56 | ModelCallLogCallType | model_call_log.call_type | CHAT / EMBEDDING / ASR / OCR / RERANK | |
| 57 | EvalRunStatus | eval_run.status | PENDING / RUNNING / SUCCEEDED / FAILED | |

---

## 库级 CHECK 枚举（V2 新增，无独立枚举类）

以下列由 V4 之后脚本新增，库内为 `VARCHAR + CHECK`，但 `com.yushou.model.enums` 中**没有**对应独立枚举类（代码使用字符串常量/VO 字段）。接口契约见主文档 V1.5 对应章节，前端按字符串取值即可。

| 来源表.列 | 取值 | 引入脚本 | 接口契约 |
|---|---|---|---|
| schedule.priority | LOW / MEDIUM / HIGH / URGENT，默认 MEDIUM | V4（`ck_schedule_priority`） | 11.1、11.3、11.5、11.6、11.10 |
| schedule_draft.priority | LOW / MEDIUM / HIGH / URGENT，默认 MEDIUM | V4（`ck_schedule_draft_priority`） | 11.1、11.2 |
| meeting_room.status | ACTIVE / DISABLED，默认 ACTIVE | V7（列内联 CHECK） | 11.11、11.12 |

> 与 `work_item.priority`（`WorkItemPriority` 枚举，复用同一组 `LOW/MEDIUM/HIGH/URGENT` 取值）语义一致但列名/表不同，勿混用。

## 新增表与非枚举字段（V2 记录）

| 变更 | 脚本 | 说明 |
|---|---|---|
| `meeting_room` 新表 | V7 | `id, tenant_id, name, status, created_at, updated_at`；唯一索引 `uk_meeting_room_tenant_name(tenant_id, name)`；按租户初始化「会议室A / 会议室B / 线上会议」；见 11.11/11.12 |
| `schedule_reminder_log` 新表 | V8 | 唯一键 `(schedule_id, user_id, minutes_before, remind_at)` 用于日程提醒去重；见 11.14 |
| `schedule.description` / `schedule_draft.description` | V4 | VARCHAR(1000) NOT NULL DEFAULT ''，非枚举 |
| `meeting_minute.progress` | V12 | SMALLINT NOT NULL DEFAULT 0，CHECK 0~100，非枚举；见 10.7/10.8 |
| `schedule.reminder_minutes` 存量回填 `[20]` | V8 | JSONB 数组，非枚举；新建日程默认提前 10 分钟 |
| `document_summary` 新表 | V16 / V17 | `id, tenant_id, document_id, summary, citations JSONB, focus, template_id, task_id, created_by, created_at, updated_at`，V17 增加 `generating_task_id`/`generating_started_at`；唯一索引 `(tenant_id, document_id)`；无枚举列、无 CHECK（`citations` 为 JSONB 引用列表）；摘要原文落库、读取按查看者密级脱敏；见 8.2/8.6/8.6.1 |
| `schedule.attendees[].status` | V6 语义 | INVITED / ACCEPTED / DECLINED（JSONB 内状态，库无独立 CHECK 约束）；见 11.14 `inviteStatus` |

## V2 变更清单（对照 V1 基线）

| 脚本 | 枚举/约束变化 | 主文档 V1.5 章节 |
|---|---|---|
| `V4__schedule_priority_and_description.sql` | `schedule`/`schedule_draft` 新增 `priority` CHECK 与 `description` | 1.5、11.1、11.5 |
| `V5__avatar_biz_type.sql` | `file_object_biz_type_check` 重建，新增 `AVATAR` | 1.5、5.8/5.9、14.1 |
| `V6__confirmation_calendar_invite_type.sql` | `confirmation_confirmation_type_check` 重建，新增 `CALENDAR_INVITE` | 1.5、2.9、3.3、11.14 |
| `V7__meeting_room.sql` | 新表 `meeting_room.status` CHECK（ACTIVE / DISABLED） | 1.5、11.11/11.12 |
| `V8__schedule_reminder.sql` | 新表 `schedule_reminder_log`；`reminder_minutes` 回填 `[20]` | 1.5、11.14 |
| `V9`~`V11` | 角色权限码口径与废弃权限清理（`permission`/`role` 数据），**不改枚举类** | 1.5、2.8、15.x |
| `V12__meeting_minute_progress.sql` | `meeting_minute.progress` CHECK 0~100，非枚举 | 1.5、10.7/10.8 |
| `V13`/`V14`/`V15` | 恢复/补齐角色授权与授予矩阵（数据脚本），**不改枚举类** | 1.5、2.8、12.x |
| `V16__document_summary.sql` | 新表 `document_summary`（无枚举列/CHECK，非枚举） | 1.5、8.6/8.6.1 |
| `V17__document_summary_generating.sql` | `document_summary` 增加 `generating_task_id`、`generating_started_at`（非枚举） | 1.5、8.6/8.6.1 |

---

## 说明

1. **枚举类仍是 57 个**：V2 未新增独立枚举类（V16/V17 的 `document_summary` 也无枚举列）。已知差异：`FileObjectBizType.java` 当前仍为 5 值（缺 `AVATAR`），而库 CHECK 已为 6 值；`ConfirmationConfirmationType.java` 已含 `CALENDAR_INVITE`。若后续需要以枚举类约束上传 `bizType=AVATAR`，应补 `AVATAR` 到 `FileObjectBizType` 并同步本表（不需要新迁移脚本）。
2. **取值以脚本为准**：任何枚举值变更，须新建 `V<N>__...` 迁移脚本修改 CHECK 约束，并同步更新对应枚举类与本表；已执行脚本禁止修改。
3. **注意敏感字段**：`ToolRegistryRiskLevel`（READ / WRITE_SENSITIVE）用于工具注册表的风险等级，与 `ConfirmationRiskLevel`（LOW / MEDIUM / HIGH）是两个不同的枚举，勿混用。
4. **接口层与库层命名差异**：接口文档用业务名（如 `FileBizType`、`confirmationType`、`ScheduleInviteStatus`、`CalendarView`、`MeetingRoomStatus`），库层枚举类用「表名驼峰 + 列名驼峰」，本表以库层为准；主文档 V1.5 附录 A 为接口语义准绳。
