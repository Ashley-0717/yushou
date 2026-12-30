# AGENTS.md — 御助手开发约定

## 构建与验证

- 后端编译：`cd server && mvn -q install -DskipTests`（改 common 后必须先 install，否则 api 模块找不到依赖）
- 后端启动：`cd server/yushou-api && mvn spring-boot:run`（注意：必须在模块目录执行，父目录执行会报 "Unable to find a suitable main class"）
- 前端构建：`cd web && npm.cmd run build`（vue-tsc 类型检查 + vite build；PowerShell 用 `npm.cmd` 不用 `npm`）
- 本地依赖：`cd deploy && docker compose up -d`（PG:5432 / Redis:6379，密码均为 `yushou`）

## CI 与发布（ghcr.io 构建 → ghcr.nju.edu.cn 镜像站拉取 → A 机自动部署；ACR 可选备份）

- CI：`.github/workflows/ci.yml`（PR 到 dev/master 跑 `mvn test` + `npm run build` 并验证镜像构建；合并 master 后 `images` job 推送 `ghcr.io/ashley-0717/yushou-api|yushou-web:<git-sha>`，用内置 `GITHUB_TOKEN`，无需额外 Secrets）
- `acr-images` job 是**可选备份源**（配了 `ACR_REGISTRY` / `ACR_NAMESPACE` / `ACR_USERNAME` / `ACR_PASSWORD` 四个 Secrets 才推阿里云 ACR；`timeout-minutes: 10` + `continue-on-error: true`，失败/超时不阻塞 `deploy`，也不改变整条 run 结论）。`deploy` 的 `needs` 只有 `[images]`，**关键路径上不依赖 ACR**（GitHub runner → 阿里云 ACR 跨境推送偶发卡死 20~30 分钟，2026-12-30 起降级）
- 镜像文件：`server/Dockerfile`、`web/Dockerfile`（构建上下文为仓库根目录，`.dockerignore` 已排除 `target/`、`node_modules/`、`.env`）
- A 机发布：**推送 master 后由 CI `deploy` job 自动执行**（`images` 成功后，用 `A_DEPLOY_SSH_KEY` 受限 SSH 触发 A 机 `/opt/yushou/deploy_hook.sh` → `deploy.sh <sha>`；仓库 Variable `A_DEPLOY_ENABLED=false` 可停用；Secrets：`A_DEPLOY_SSH_KEY`/`A_DEPLOY_HOST`/`A_DEPLOY_USER`/`A_DEPLOY_KNOWN_HOSTS`）；手动兜底：`bash /opt/yushou/deploy.sh <master-git-sha>`（拉镜像 → 重建 api → 健康检查 → 重建 web；失败自动回滚旧 tag）、`deploy.sh rollback` / `deploy.sh status`；公网经 HK nginx 反代到 A 机（2026-12-26 13:58 静态收口，HK 不再保存前端文件），发版只跟 A 机自动部署；web nginx 配置以 `deploy/server/nginx.conf` 打进镜像为唯一来源（compose 不再挂载宿主机 nginx.conf）
- A 机 compose（镜像模式）：`deploy/server/docker-compose.yml`，`.env` 中 `IMAGE_TAG` 由 `deploy.sh` 维护；镜像来源由 `.env` 的 `API_IMAGE` / `WEB_IMAGE` 决定。**现网指向第三方加速站 `ghcr.nju.edu.cn/ashley-0717/yushou-api|yushou-web`**（内容即 ghcr 镜像，digest 一致；干净首次拉取实测 api 18s / web 12s）
- 镜像源注意（2026-12-30 实测）：A 机直连 `ghcr.io` 仅 **0.07 MB/s**（615MB 的 api 镜像拉不完），不可用；阿里云 ACR 同地域拉取快但 GitHub→ACR 推送不稳，只作兜底。**nju 是第三方镜像站，挂了/不可达时的兜底**：把 A 机 `/opt/yushou/.env` 第 39/40 行改回 ACR 地址（备份在 `/root/yushou-bak/env-before-nju-*.bak`）或改回 `ghcr.io/ashley-0717/...`，再 `deploy.sh <tag>`（失败不会动现网）。当前 ghcr 包为 public 可匿名拉取，**若转私有**需在 A 机 `docker login ghcr.io` 配 `read:packages` token（nju 代理也依赖公开可读）
- 详细迁移、自动部署（4.1）、回滚、故障排查见 `docs/CI_CD_与镜像部署说明.md`；自动部署 hook 脚本：`deploy/server/deploy_hook.sh`

## 数据库约定（唯一基线）

- 结构唯一基线：`server/yushou-api/src/main/resources/db/migration/V1__init_schema.sql`（47 张表 / 120 个索引 / 61 个 CHECK；无物理外键、无自定义 enum，关联完整性由应用层保证）。B 机 `yushou` 库按该脚本建立，文档、脚本、B 机三者一致。
- 初始数据：`server/yushou-api/src/main/resources/db/seed/seed_reference_data.sql`（权限目录、演示租户/部门/用户、内置角色、演示通知；可重复执行）。
- 任何列 / 索引 / 约束变更：先改 V1 脚本（已冻结则新增 `V2__...`）并同步所有环境，**禁止只改某台机器的库，也不要另写一份 schema**。
- `spring.flyway.enabled` 默认 `false`（B 机未使用 Flyway，库中没有 `flyway_schema_history`）。新环境（新库或本地 docker）初始化：
  ```bash
  psql -U yushou -d yushou -v ON_ERROR_STOP=1 -f server/yushou-api/src/main/resources/db/migration/V1__init_schema.sql
  psql -U yushou -d yushou -v ON_ERROR_STOP=1 -f server/yushou-api/src/main/resources/db/seed/seed_reference_data.sql
  ```
- 本地 `deploy/docker-compose.yml` 只负责起空库；旧版仓库 V1 建出的旧库与当前基线 47 张表全部不一致，需备份后按上述脚本重建，不要靠自动迁移修补。
- 时间列一律 `timestamptz`，接口按 UTC `yyyy-MM-dd HH:mm:ss` 传输（`JacksonConfig` 已固定 UTC）；不要用服务器本地时区读写。

## 代码约定

- JDK 21 / Spring Boot 3.3.x（全项目统一 Java 21，编译与运行环境均为 21）；包名 `com.yushou.api.*` / `com.yushou.common.*`
- 接口统一返回 `ApiResponse`（`errorCode=00000` 成功）；错误码只用 `ErrorCode` 枚举，抛 `BizException.of(...)` 走全局异常处理；禁止手写错误码字符串/自建响应体
- 公共接口框架见 `docs/API_FRAMEWORK.md`：分页 `PageQuery`/`PageResult`、当前用户 `AuthContext.require()`、功能权限 `@RequirePermissions`、写接口幂等 `@Idempotent`、traceId 由 `TraceIdFilter` 自动处理
- 按章拆包，Controller 不直接注入 Mapper；跨模块只调对方 service 接口，不复制公共类（framework/common 由林杉维护）
- 前端 Vue3 `<script setup lang="ts">` + Element Plus + Pinia；API 走 `src/api/http.ts`（已含响应拦截）
- 不要提交 `.env`、密钥；模型 API Key、飞书 AppSecret 后续走 KMS/环境变量

## 项目背景（重要）

- 4 人团队，按 `D:\项目\V1.0最小可行范围清单.md` 裁剪后的范围开发
- 已确认决策：SaaS 多租户 / 飞书为目标平台 / 国产模型数据不出境 / L1~L4 数据分级 / 表5-2 留存策略
- 架构文档：`D:\项目\交付物\06_技术架构方案设计_V1.0.md`（里程碑 M1~M4 ≈ 14 周）
