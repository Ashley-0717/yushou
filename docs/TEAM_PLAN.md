# 御助手 V1.0 接口开发分工与协作方案（优化版）

> 状态：2026-12-23 团队对齐版
> 依据：`08_御助手接口设计文档_V1.0.md`（125 个端点，其中 V1.1 预留 6 个）、`06_技术架构方案设计_V1.0.md`、`V1.0最小可行范围清单.md`
> 配套：`docs/API_FRAMEWORK.md`（接口公共框架已落地 `master`）

## 1. 原分工的问题

| 问题 | 说明 |
| --- | --- |
| 工作量失衡 | 林杉一个人背第五~九、十三~十五章 ≈ 87 个端点（含 35 个管理后台），小魚 ≈ 32 个，山君只有 DB 基线；林杉同时还要做框架、RAG、文档、对话、任务编排，是单点瓶颈 |
| 公共代码重复 | 统一响应、错误码、分页、traceId、当前用户/租户、权限校验、幂等键、BaseEntity、文件访问、飞书 client、审计落库等每条线都要用，按章节切会导致各写一套或互相等依赖 |
| 章节切分造成“跨模块互相调用”没人负责 | 会议纪要/日程/待办（小魚）要创建任务、创建确认单（第十三章，林杉）；确认单通过后又要调用飞书执行写操作（小魚）；任务中心（林杉）发通知（第六章，林杉）→ 如果没有明确 SPI 归口，会反复返工 |
| 数据库是前置瓶颈 | 47 张表 DDL/Flyway/实体未落地前，接口开发只能 mock，联调集中爆发 |

## 2. 优化原则

1. **先横切、再纵切**：公共框架（已由林杉落地）+ 数据库/实体（山君）先行；公共能力只有一个 owner，其他人通过接口调用，不复制代码。
2. **按“领域包 + 章”划清边界**：每人只改自己的包；跨模块只依赖对方 service 接口/DTO，不直接访问对方 Mapper 或表。
3. **接口契约先冻结**：跨模块 service SPI 在阶段 0（1~2 天内）先出 Java 接口 + DTO 空实现；各章节 Controller 先提交符合文档的路径/方法/DTO 桩（返回 501/空数据均可），再填实现。
4. **控制端点数量，更控制复杂度**：把大量 CRUD 型工作（管理后台、文件导出）交给最熟表结构的山君；把 AI 能力链（知识库/文档/对话/任务中心）留给林杉；把场景与飞书连接留给小魚。
5. **公共框架不重造**：统一响应/错误码/分页/trace/鉴权上下文/权限注解/幂等/时间格式一律用 `docs/API_FRAMEWORK.md` 里的类；缺能力提 PR 到 `framework` 或 `common`，由林杉评审合并。

## 3. 优化后的分工

| 负责人 | 角色定位 | 负责章节 / 端点 | 负责包（`com.yushou.api` 下） | 产出 |
| --- | --- | --- | --- | --- |
| **林杉** | 平台底座 + AI 能力与任务编排（B1/B2 核心） | 第五（7）、六（4）、七（10）、八（8）、九（7）、十三（11）≈ **47** | `framework`、`auth`、`workbench`、`knowledge`、`document`、`conversation`、`task`、`confirmation` | 认证与会话、工作台通知、知识库/RAG、文档处理、对话、任务中心与确认单；公共框架维护；模型网关已交付 |
| **小魚吐泡泡** | 办公场景 + 飞书连接与执行（B3） | 第十（11）、十一（9）、十二（11）、十六（1 + MCP 工具契约）≈ **32** | `meeting`、`schedule`、`workitem`、`feishu` | 会议纪要、日程、任务协同、飞书回调/卡片/工具；飞书开放平台客户端；确认单通过后的外部写执行器 |
| **山君大人** | 数据资产 + 后台与文件（DBA/Admin） | 数据库基线 + 第十四（5）、第十五（35）≈ **40** + DDL/实体 | `domain`（实体/Mapper/枚举）、`storage`、`admin`、`resources/db/migration` | 47 张表 DDL 审核 → Flyway → 实体基线；文件上传/下载/导出；管理后台 35 个接口；审计落库；管理端权限与运营统计 |
| 前端/集成（如有） | 联调与页面 | 原型页面、SSE 对接、联调验收 | `web/` | 按接口文档和 `userTip` 适配 |

### 相对原分工的调整

- **林杉减负 40 个端点**：第十五章管理后台（35）整体移交山君；第十四章文件与导出（5）移交山君。林杉聚焦“AI 能力 + 运行时底座”，把 7 个高复杂度模块串成一条线（认证 → 会话 → RAG/文档 → 对话 → 任务编排），不再被后台 CRUD 打断。
- **山君从“只交 DDL”变为“数据 + 后台 owner”**：管理后台基本都是按表 CRUD/查询/配置，最了解表结构的人做效率最高，也顺手补齐审计落库、字典、数据权限等公共数据能力。DDL 基线仍是第一优先级（先交第一批核心表）。
- **小魚章节不变，但明确为飞书公共能力的 owner**：认证换票、发消息卡片、验签、事件去重、日历/任务 API、确认执行器统一由 `feishu` 包提供，避免林杉（登录）和山君（后台通知）各写一套飞书 HTTP 调用。
- **确认单归属明确**：确认单是第十三章契约（13.9/13.10/13.11，林杉负责 `confirmation` 领域模型、状态机、查询/决策接口）；小魚只实现“确认通过后调用飞书写接口”的 `ExternalWriteExecutor` 与卡片回调。

## 4. 跨模块共享接口（阶段 0 冻结，避免互相等）

| 共享接口（建议放 `com.yushou.api.shared` 或提供方包内 `...Service`） | owner | 主要方法（示意） | 使用方 |
| --- | --- | --- | --- |
| `PermissionProvider`（已在 framework 定义） | 林杉 | `Set<String> permissionsOf(UserPrincipal)` | `@RequirePermissions`、所有接口 |
| `ConfirmationService` | 林杉 | `create(CreateConfirmationCmd)`；`decide(id, DecisionCmd, actor)`；`get(id, actor)`；`expire(id)` | 小魚（日程/待办/纪要分发）、山君（文档删除确认）、飞书卡片回调 |
| `TaskCenterService` | 林杉 | `createTask(CreateTaskCmd)`；`submitStep(stepId, result)`；`publishEvent(taskId, event)` | 小魚（会议纪要/日程/待办异步任务）、林杉（对话路由） |
| `NotificationService` | 林杉 | `notify(NotificationCmd)`（站内 + 可选飞书卡片） | 小魚、山君、任务中心 |
| `FileStorageService` | 山君 | `upload(MultipartFile, bizType)`；`downloadUrl(fileId)`；`delete(fileId)` | 林杉（文档/对话附件）、小魚（会议录音/纪要附件） |
| `ExportService` | 山君 | `createExport(sourceType, sourceId, format)`；`get(exportId)` | 小魚（纪要/看板导出）、林杉（任务结果/审计导出） |
| `AuditRecorder` | 山君 | `record(AuditEvent)`（异步、只追加、失败不阻塞主流程） | 所有写接口与高危读接口 |
| `FeishuClient` | 小魚 | `exchangeOidcCode`、`getUserInfo`、`sendCard`、`createCalendarEvent`、`updateCalendarEvent`、`cancelCalendarEvent`、`createTask`、`updateTask`、`verifySignature` | 林杉（第五章登录）、林杉（任务/确认执行器）、小魚（各场景） |
| `ExternalWriteExecutor` | 小魚 | `execute(Confirmation confirmation)`（幂等，按 `confirmationType` 分发飞书调用） | 林杉（确认单决策后触发执行） |

**约定：接口文件由 owner 提交 PR 评审；其他人在此基础上写调用方，不再各自造同名 Service。**

## 5. 阶段与交付顺序（相对排期）

| 阶段 | 林杉 | 小魚 | 山君 | 里程碑检查点 |
| --- | --- | --- | --- | --- |
| **P0 公共底座（第 1~2 天）** | 公共框架（已完成，新增 41 个单测，全量 59 个通过）；冻结共享 SPI 签名；提交 auth/task/confirmation Controller 桩 | 提交 `FeishuClient`、`FeishuSignatureVerifier`、`ExternalWriteExecutor` 接口；提交 meeting/schedule/workitem/webhook Controller 桩 | 提交 Flyway 目录规范；**第一批核心表 DDL**（tenant/user/role、conversation/message、document、kb、task/task_step/task_event、confirmation、file、meeting、schedule、work_item、notification、audit_log、model/prompt 等）；提交实体基线 PR | `mvn test` 通过；各 Controller 路径与接口文档一致；P0 核心表可在本地 PG 迁移成功 |
| **P1 M1 地基** | 第五章认证会话（正式契约 + `PermissionProvider` + 登出/刷新/reauth）、第六章工作台与通知、第七章知识库最小 CRUD、第十四章接口由山君承接 | `FeishuClient`（OIDC + 消息卡片 + 日历/任务基础封装）、第十六章 webhook 验签/去重/异步队列、第十三章确认单执行器对接 | 第十四章文件上传/下载/导出；第十五章租户/组织/用户/角色/审计/模型路由/运营基础接口；补齐 M1 所需表与 Mapper | M1 验收：登录→工作台→上传文件→模型调用→审计可查；`AUTH_ENFORCE/API_REQUIRE_VERSION` 可切 true |
| **P2 M2 核心场景** | 第七章 KB/RAG、第八章文档处理、第九章对话与知识问答、第十三章任务中心/SSE/确认单（含 13.9~13.11） | 与任务中心联调确认单执行器；准备会议纪要上传/转写链路（依赖山君文件 + 林杉任务/模型）；第十一章日程草稿与冲突检测 | 第十五章 Prompt/连接器/评测/审计查询；文档/任务相关表索引、pgvector 验证；导出中心 | 对话/知识问答可答带引用；文档上传→解析→检索闭环；任务 SSE 事件符合 2.10 |
| **P3 M3 场景上线** | 支撑任务中心与模型网关调优；补全后台模型路由相关管理接口联调 | 第十章会议纪要、第十一章日程、第十二章任务协同 + 飞书卡片全链路；MCP 工具契约 | 后台剩余管理接口、运营统计、审计导出、性能与索引优化 | 会议纪要生成→确认→分发；日程/待办两步确认→飞书写回成功；跨租户/权限/幂等用例通过 |

## 6. 协作规则（减少合并冲突与返工）

1. **目录即边界**：只改自己负责的包；`framework`/`yushou-common` 由林杉统一维护；`domain` 实体由山君统一维护，其他人只引用不修改（缺字段/缺方法找山君或在 PR 中提出）。
2. **分支与 PR**：分支命名 `feat/ch05-auth`、`feat/ch10-meeting`、`feat/ch14-storage` 等；一个 PR 只做一章/一个模块；合并前必须 `mvn -q -pl yushou-api -am test` 通过，并至少包含成功 + 关键失败路径的 MockMvc 测试。
3. **先桩后实**：Controller 路径、HTTP 方法、请求/响应字段名严格照接口文档；先合入桩与 DTO，再按接口逐条实现，避免前端等联调时才发现路径/字段不一致。
4. **错误码与 userTip**：只用 `ErrorCode` 枚举；接口文档没有的码先在 `ErrorCode` 和接口文档同步登记。前端只展示 `userTip`，程序判断用 `errorCode`。
5. **幂等与权限**：写接口默认加 `@Idempotent`（GET/SSE/webhook 除外）；有功能权限码的接口加 `@RequirePermissions`；数据级权限在 Service 内按资源校验；`X-Tenant-Id` 已由过滤器自动校验。
6. **不跨模块查表**：需要其他模块数据时调用共享 Service（见第 4 节），不直接写 SQL JOIN 对方表；确需查询视图由双方 owner 评审后加。
7. **接口变更**：跨模块 SPI 签名变更必须先在群里/PR 说明并同步调用方；接口文档字段变更同步到 `docs/API_FRAMEWORK.md` 与本方案第 4 节。
8. **每日同步**：每人只报“昨天完成/今天计划/阻塞点（含依赖谁）”；阻塞超过半天直接找对应 owner 对齐，不各自绕过。

## 7. 风险与预案

| 风险 | 影响 | 预案 |
| --- | --- | --- |
| 山君 DDL 基线延期 | 三条线都无法落库联调 | 第一批只做 M1 必需表（约 20 张），其余表按里程碑增量；提供本地 H2/内存 mock 不现实，统一用本地 Docker PG + Flyway，先保证 M1 表可用 |
| 林杉仍是最重的一条线（47 端点 + RAG/任务编排） | M2 延期 | 小魚/山君在 M1 后段接手明确的独立子任务：山君接导出与后台（已划走）；小魚接对话附件解析前置/会议纪要生成 prompt 调优与 MCP 工具；林杉只保留核心编排 |
| 飞书接口权限/审批周期 | 日历/任务写回、卡片回调无法联调 | 小魚 P0 先做可单测的签名验签、token 缓存、HTTP 封装，用本地 mock server 验证；真实应用权限提前按云资源清单申请 |
| 幂等/确认单并发状态冲突 | 重复写飞书或状态错乱 | 统一走 `@Idempotent` + 确认单 `version` 乐观锁 + 飞书外部单号唯一约束；测试覆盖重复提交与并发 |
| 数据库与实体反复改动 | Mapper/接口返工 | DDL 评审后再进 Flyway；字段变更走新迁移脚本，不改历史脚本；实体 PR 至少 1 人 review |

## 8. 待确认项（需团队拍板）

1. 小魚是否接受“飞书公共客户端 + 确认执行器”作为跨模块 owner（会多出被林杉/山君调用的接口评审工作）。
2. 山君是否接受管理后台（第十五章 35 端点）与文件导出（第十四章 5 端点）；若精力不足，优先保 DDL + M1 后台基础（租户/组织/用户/角色/审计），把 Prompt/评测/运营统计后移 M2/M3。
3. `com.yushou.api.shared` 是否作为跨模块 SPI 的固定包名（本方案默认是），避免各人把共享接口放自己模块导致循环依赖。
4. 接口桩是否先合并到 `master` 再各自开发（建议是），以免前端按旧路径联调。
