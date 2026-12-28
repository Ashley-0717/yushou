# 御助手（Yushou）

面向企业的 AI 智能办公协同平台：以飞书为目标办公平台、国产大模型为推理引擎，把沟通、会议、日程、文档与知识沉淀串成一条可落地的日常工作流。

线上环境：<https://yushou.yanlei.fun>

## 功能概览

| 模块 | 说明 |
|---|---|
| 工作台 | 首页概览、AI 对话入口、办公场景快捷入口、最近任务与待办 |
| 任务中心 | 异步任务列表与状态筛选（会议纪要生成、文档解析/摘要、知识库重建等）、任务详情查看 |
| 会议纪要 | 上传录音转写文本 → 发言人校正 → AI 生成结构化纪要 → 待办提取 |
| 知识库管理 | 知识库创建/编辑、可见范围（全员/部门/角色/成员）与密级（L1~L4）控制、文档入库、索引重建、删除 |
| 知识问答 | 基于知识库的 RAG 问答，回答附引用来源，支持点赞/点踩反馈与附件上传 |
| 日程管理 | 周/月/年视图，自然语言智能创建日程、冲突检测、参与人检索、改期/取消、提前提醒；待办与飞书同步 |
| 文档处理 | 上传 PDF / Word / PPT / Excel 等文档，自动解析、AI 摘要、下载与删除 |
| 角色分流 | 按权限落地到办公工作台、平台管理后台、安全审计台或用户中心；无权访问跳转 403，双身份可在控制台/审计台间切换 |
| 用户中心 | 个人资料与头像、角色查看、中英文切换、外观设置（主题色、字体、字号、行距、背景图），独立浅色壳 |
| 成员与角色管理 | 待开通申请审批、手工开通、成员目录与状态、角色权限矩阵（权限按模块勾选、数据范围、内置角色保护、乐观锁），高危操作需二次验证 |
| 平台管理后台 | 运营概览（7d/30d 指标与场景分布）、租户管理、成员与角色、模型与场景路由（连通性测试）、连接器与工具、Prompt 版本与发布门禁、评测集与评测运行 |
| 安全审计台 | 只读审计日志（多条件筛选、默认近 7 天且跨度 ≤90 天、仅手动查询并记审计）、详情抽屉、CSV 导出（异步任务、IP 脱敏） |

## 技术栈

**前端（`web/`）**

- Vue 3 `<script setup lang="ts">` + TypeScript + Vite + Element Plus + Pinia + Vue Router + Axios
- 自研轻量国际化：`src/i18n/`（zh-CN / en-US 字典 + 取词运行时），全站文案随语言切换
- 自研外观主题：`src/composables/useAppearance.ts`，通过 CSS 变量实现主题色、字体、字号、行距与背景图，仅保存在浏览器本地

**后端（`server/`）**

- Java 21 + Spring Boot 3.3.5 + Maven 多模块（common / model / mapper / api）
- MyBatis-Plus 3.5.7、PostgreSQL 16（pgvector）、Redis 7、Flyway
- Spring Security + JWT（jjwt 0.12）、Spring Validation、Spring AOP
- 文档处理：PDFBox 2.0.29、Apache POI 5.2.2
- 文件存储：MinIO 8.2，可切换本地存储适配器
- 大模型：通义千问（DashScope 兼容 OpenAI 协议），支持备用模型、重试与熔断
- 飞书开放平台：OAuth 登录、日历/消息/通讯录、事件订阅回调与 Webhook 消费

**部署**

- Docker 镜像（`server/Dockerfile`、`web/Dockerfile`）
- GitHub Actions：测试 → 构建并推送镜像（ghcr.io 默认，可双推阿里云 ACR）→ SSH 触发 A 机自动部署（带健康检查与失败回滚）
- Nginx 反代与静态资源托管（`deploy/server/nginx.conf`）

## 仓库结构

```text
yushou/
├── server/                              # 后端 Maven 多模块
│   ├── yushou-common/                   # 通用框架：ApiResponse、ErrorCode、BizException、分页、幂等、鉴权等
│   ├── yushou-model/                    # 实体、DTO、VO、枚举
│   ├── yushou-mapper/                   # MyBatis-Plus Mapper
│   ├── yushou-api/                      # 启动模块与业务实现（按章拆包）
│   │   └── src/main/resources/db/migration/   # Flyway 迁移脚本 V1~V12（版本号唯一，不可改已执行脚本）
│   └── Dockerfile
├── web/                                 # 前端 Vue 3 应用
│   ├── src/views/                       # 页面：工作台/任务/会议/知识库/问答/日历/文档/用户中心
│   │   ├── console/                     # 平台管理后台壳与管理页面（租户/成员/角色/模型/Prompt/连接器/评测/概览）
│   │   └── audit/                       # 安全审计台壳与只读审计日志页
│   ├── src/components/                  # 公共组件（身份徽标/语言切换/通知/二次验证条）与日历组件
│   ├── src/composables/                 # useUser / useShell / useI18n / useAppearance / useReauth / useAuditStatus / useToast
│   ├── src/api/                         # Axios 封装与接口（chat / reauth / http）
│   ├── src/i18n/                        # 中英文字典与取词运行时
│   └── Dockerfile
├── deploy/                              # 本地 docker compose 与 A 机部署脚本（deploy.sh、deploy_hook.sh、nginx.conf）
├── docs/                                # 接口文档、API 框架、数据库与 CI/CD 说明、OpenAPI 规范
├── .github/workflows/ci.yml             # 测试、镜像构建与自动部署流水线
└── AGENTS.md                            # 开发约定与协作规范
```

## 快速开始

### 环境要求

- JDK 21、Maven 3.9+
- Node.js 22、npm
- Docker 与 Docker Compose（可选，用于启动本地 PostgreSQL / Redis）

### 1. 启动本地依赖

```bash
cd deploy
docker compose up -d
```

- PostgreSQL：`localhost:5432`，库名 `yushou`，账号/密码 `yushou` / `yushou`
- Redis：`localhost:6379`，密码 `yushou`

### 2. 启动后端

```bash
cd server
mvn -q install -DskipTests
cd yushou-api
mvn spring-boot:run
```

- 默认连接本地 PostgreSQL 与 Redis；启动时 Flyway 自动执行 `db/migration/` 下的迁移脚本完成建表与初始数据。
- 本地联调可在未配置飞书时设置 `AUTH_MOCK_ENABLED=true`、`FEISHU_MOCK_ENABLED=true` 使用内置 mock 身份与飞书适配器（默认关闭，生产保持 `false`）。
- AI 能力需配置 `QWEN_API_KEY`；飞书登录与日历/消息能力需配置 `FEISHU_APP_ID`、`FEISHU_APP_SECRET`、`FEISHU_REDIRECT_URI`。
- 服务默认监听 `http://localhost:8080`，健康检查：`GET /api/health`。

### 3. 启动前端

```bash
cd web
npm install
npm run dev
```

- 访问 <http://localhost:5173>
- 开发服务器将 `/api` 代理至目标后端，默认指向线上 `https://yushou.yanlei.fun`；连本地后端时：

```bash
VITE_API_TARGET=http://localhost:8080 npm run dev
```

### 4. 构建与测试

```bash
# 前端类型检查 + 打包
cd web && npm run build

# 后端单元测试
cd server && mvn test
```

## 配置说明

后端配置集中在 `server/yushou-api/src/main/resources/application.yml`，均支持环境变量覆盖。常用变量：

| 变量 | 默认值 | 说明 |
|---|---|---|
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/yushou` / `yushou` / `yushou` | PostgreSQL 连接 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `localhost` / `6379` / `yushou` | Redis 连接 |
| `FLYWAY_ENABLED` | `true` | 是否启用 Flyway 迁移与校验 |
| `JWT_SECRET` | 仅开发用默认值 | JWT 签名密钥，生产必须替换 |
| `AUTH_ENFORCE` | `false` | 是否强制接口鉴权 |
| `AUTH_MOCK_ENABLED` | `false` | 本地 mock 登录身份（不访问飞书） |
| `FEISHU_APP_ID` / `FEISHU_APP_SECRET` / `FEISHU_REDIRECT_URI` | 空 | 飞书应用凭据与回调地址 |
| `FEISHU_MOCK_ENABLED` | `false` | 飞书业务端口使用内存 Mock 适配器 |
| `QWEN_API_KEY` / `QWEN_MODEL` / `QWEN_FALLBACK_MODEL` | 空 / `qwen-plus` / 空 | 通义千问密钥、主模型与备用模型 |
| `STORAGE_TYPE` | `local` | 文件存储适配器：`local` 或 `minio` |
| `MINIO_ENDPOINT` / `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY` / `MINIO_BUCKET` | 见配置文件 | MinIO 存储配置；`SECRET_KEY` 仅通过环境变量注入 |
| `ADMIN_CRYPTO_KEY` | 空 | 管理后台敏感字段 AES-256-GCM 加密主密钥（至少 16 位） |
| `CORS_ALLOWED_ORIGINS` | 本地与线上域名白名单 | 跨域来源白名单，逗号分隔 |
| `API_REQUIRE_VERSION` | `false` | 是否强制请求携带 `X-API-Version` |

> 请勿提交 `.env`、密钥、token 或口令到仓库；模型 API Key、飞书 AppSecret、MinIO Secret 等生产凭据通过部署环境变量注入。

## 角色与权限

内置角色：员工、部门主管、管理者、知识库管理员、安全审计员、平台管理员；角色权限与数据范围保存在数据库，可通过平台管理后台的角色管理维护（权限变化在用户下次 `GET /auth/me` 后生效）。

- 权限驱动界面：前端只判断权限码（`admin:user:read`、`admin:metrics:read`、`admin:audit:read`、`audit:export` 等），不硬编码角色名。
- 职责分离：`admin:audit:read` / `audit:export` 仅授予安全审计员（及显式配置的自定义角色），平台管理员不含审计权限。
- 高危写操作需飞书二次验证（请求头 `X-Reauth-Token`）与幂等键（`Idempotency-Key`）；审计日志只追加、无修改/删除接口，每次查询本身记审计。
- 详细权限口径见 `server/yushou-api/src/main/resources/db/migration/V9~V11` 与接口文档 15.7。

## 接口与数据库约定

### 接口

- 统一响应体 `ApiResponse`：`errorCode = "00000"` 表示成功；错误码只使用 `ErrorCode` 枚举，业务异常通过 `BizException.of(...)` 抛出并走全局异常处理；`traceId` 由 `TraceIdFilter` 自动注入。
- 分页统一 `PageQuery` / `PageResult`；当前用户通过 `AuthContext.require()` 获取；功能权限使用 `@RequirePermissions`；写接口幂等使用 `@Idempotent`（请求头 `Idempotency-Key`）。
- 接口版本通过请求头 `X-API-Version` 传递（缺省按 `1.0` 处理）。
- 详细规范见 [`docs/API_FRAMEWORK.md`](docs/API_FRAMEWORK.md)、[`docs/api/openapi.yaml`](docs/api/openapi.yaml) 与 [`docs/08_御助手接口设计文档_V1.4.md`](docs/08_御助手接口设计文档_V1.4.md)。

### 数据库

- PostgreSQL 唯一基线为 `db/migration/V1__init_schema.sql`（47 张表，无物理外键、无自定义 enum，关联完整性由应用层保证）。
- 主键为雪花 ID（BIGINT，接口按 String 返回）；时间列一律 `timestamptz`，接口按 UTC `yyyy-MM-dd HH:mm:ss` 传输；逻辑删除字段 `deleted_at`。
- **禁止修改已执行的 `V*` 迁移脚本**（`validate-on-migrate=true` 会校验 checksum）；任何结构或数据变更必须新增 `V*__*.sql` 并提交到仓库。
- 详细操作见 [`docs/数据库变更操作指南.md`](docs/数据库变更操作指南.md) 与 [`docs/Flyway账本表字段说明.md`](docs/Flyway账本表字段说明.md)。

## 分支模型与发布

| 分支 | 用途 |
|---|---|
| `master` | 稳定发布分支，仅通过 PR 合入；推送后自动构建镜像并部署到 A 机 |
| `dev` | 集成分支，仅通过 PR 合入 |
| `feature/<scope>-<简述>` | 功能分支，从最新 `dev` 拉出，合并后删除 |
| `hotfix/<简述>` | 紧急修复分支，从 `master` 拉出，分别合回 `master` 与 `dev` |

发布流程：`feature → PR → dev`（CI：后端 `mvn test`、前端 `npm run build`、镜像构建校验）→ `dev → PR → master` → 推送 master 后自动推送镜像（`ghcr.io` 默认，配置 ACR Secrets 时双推阿里云 ACR）→ CI 受限 SSH 触发 A 机 `deploy.sh` 完成切换、健康检查与失败回滚。

- 提交信息格式：`<type>(<scope>): <中文摘要>`，`type` 取 `feat | fix | refactor | test | docs | chore | merge`。
- 每次合并前必须保证测试与构建通过，不直接向 `master` / `dev` 推送。
- 详细流水线、Secrets、回滚与排障见 [`docs/CI_CD_与镜像部署说明.md`](docs/CI_CD_与镜像部署说明.md)。

## 文档索引

| 文档 | 内容 |
|---|---|
| [`docs/API_FRAMEWORK.md`](docs/API_FRAMEWORK.md) | 公共接口框架与开发约定 |
| [`docs/api/openapi.yaml`](docs/api/openapi.yaml) | OpenAPI 接口规范 |
| [`docs/08_御助手接口设计文档_V1.4.md`](docs/08_御助手接口设计文档_V1.4.md) | 接口设计文档（V1.4 为最新版，历史版本保留于 docs） |
| [`docs/附录A_枚举对照表.md`](docs/附录A_枚举对照表.md) | 枚举值对照表 |
| [`docs/数据库变更操作指南.md`](docs/数据库变更操作指南.md) | 数据库变更与 Flyway 操作指南 |
| [`docs/Flyway账本表字段说明.md`](docs/Flyway账本表字段说明.md) | Flyway 账本表字段说明与校验规则 |
| [`docs/CI_CD_与镜像部署说明.md`](docs/CI_CD_与镜像部署说明.md) | CI/CD、镜像双推、自动部署与回滚 |
| [`docs/生产环境飞书账号开通与身份绑定规范.md`](docs/生产环境飞书账号开通与身份绑定规范.md) | 飞书账号开通与身份绑定流程 |
| [`docs/飞书应用权限与6.6联调记录.md`](docs/飞书应用权限与6.6联调记录.md) | 飞书应用权限清单与联调记录 |
| [`AGENTS.md`](AGENTS.md) | 开发与协作约定（构建、代码规范、数据库约定） |

## 开发约定

- 后端按业务模块拆包，Controller 不直接注入 Mapper；跨模块只调用对方的 Service 接口，不复制框架公共类。
- 前端组件统一使用 `<script setup lang="ts">`，接口请求统一走 `src/api/http.ts`；界面文案一律使用 `useI18n()` 的 `t()`，新增文案需同时补齐中英文键。
- 提交前确保 `mvn test` 与 `npm run build` 通过；不要提交 IDE 配置、构建产物（`dist/`、`target/`）与任何密钥文件。
