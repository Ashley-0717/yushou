# 御助手（yushou）

企业级 AI 办公协作 Agent 平台。需求基线见 `D:\项目\交付物\02_御助手V1.0需求分析书_评审修订版V1.9.html`，架构方案见 `06_技术架构方案设计_V1.0.md`，范围口径见 `V1.0最小可行范围清单.md`。

## 仓库结构

```
yushou/
├── server/          # 后端：Java 17 + Spring Boot 3.3.5，Maven 多模块
│   ├── yushou-common/   # 公共模块：ApiResponse、ErrorCode、PageQuery/PageResult、BizException
│   └── yushou-api/      # API 服务（HTTP/SSE 入口，端口 8080）+ framework 公共接口框架
├── web/             # 前端：Vue 3 + TS + Vite + Element Plus + Pinia（端口 5173）
├── docs/            # 团队开发文档（接口公共框架使用指南等）
└── deploy/          # 本地基础设施：docker-compose（PG16+pgvector、Redis）
```

## 环境要求

- JDK 17+（本机当前为 JDK 21）
- Maven 3.9+
- Node 20+ / npm（PowerShell 下用 `npm.cmd`，`npm.ps1` 被执行策略拦截）
- Docker Desktop（本地跑 PG/Redis）

## 快速开始

```powershell
# 1. 启动本地数据库（模拟 B 数据服务器）
cd deploy
docker compose up -d

# 2. 后端（首次需先 install 父 pom）
cd ..\server
mvn install -DskipTests
cd yushou-api
mvn spring-boot:run        # 或: java -jar target\yushou-api-0.1.0-SNAPSHOT.jar

# 3. 前端（另开终端）
cd ..\web
npm.cmd install
npm.cmd run dev            # http://localhost:5173
```

验证：`GET http://localhost:8080/api/health` 与 `/api/health/deps`（postgres/redis 应为 UP）。

## 约定

- 包名前缀 `com.yushou`，统一返回体 `ApiResponse{errorCode,errorMessage,userTip,traceId,data}`，`errorCode=00000` 成功
- **写接口前先读 [`docs/API_FRAMEWORK.md`](docs/API_FRAMEWORK.md)**：错误码用 `ErrorCode` 枚举、业务异常抛 `BizException.of(...)`、分页用 `PageQuery`/`PageResult`、当前用户取 `AuthContext.require()`、功能权限用 `@RequirePermissions`、写接口幂等用 `@Idempotent`
- 所有飞书写操作必须走"待确认→执行"规则（架构文档 §飞书集成）
- 模型只接国产 API / 私有化部署，数据不出境（Q-06 硬约束）
- 数据库仅内网访问；留存策略见需求分析书表5-2
- 公共接口框架（`com.yushou.api.framework` + `yushou-common`）由林杉统一维护，其他人不要复制公共类；缺能力提 PR

## 云端部署（A 应用服务器）

- 实例：阿里云 ECS `yushou-app` / `i-bp12cmsbxtb7q00mtsiq`，华东1（杭州），2C8G Ubuntu 22.04，公网 `114.55.73.253`，试用至 2027-03-23
- SSH：`ssh -i ~/.ssh/yushou_deploy root@114.55.73.253`（密钥已注入，密码登录未启用）
- 部署目录：`/opt/yushou`（docker-compose：postgres+pgvector / redis / api(jar) / nginx(前端dist)）
- 访问：`http://114.55.73.253/`（HTTP，HTTPS 待域名备案后配）
- 安全组：已放行 22/80/ICMP；443 待域名就绪后放行；PG/Redis 仅 compose 内网
- 更新发布：本地 `mvn package` + `npm run build` → scp app.jar 与 web/dist 到 `/opt/yushou` → `docker compose up -d --build`（api/web 重建）

## 待办（M1）

- [x] 飞书 OIDC 登录基础版（`/api/auth/feishu/**`；正式第五章的 refresh/logout/me/reauth/会话版本待 B1 补齐）
- [x] 模型网关（Qwen DashScope 兼容模式：同步/SSE、重试、备用模型、熔断、用量日志）
- [x] 接口公共框架（错误码/统一异常/分页/TraceId/JWT 上下文/权限注解/幂等切面/时间格式，新增 41 个单测）
- [ ] 会话/任务接口 + SSE 流式（正式契约见接口设计文档第五~九、十三~十六章）
- [ ] pgvector 连通性验证（已建扩展，待业务表）
