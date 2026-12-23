# 御助手（yushou）

企业级 AI 办公协作 Agent 平台。需求基线见 `D:\项目\交付物\02_御助手V1.0需求分析书_评审修订版V1.9.html`，架构方案见 `06_技术架构方案设计_V1.0.md`，范围口径见 `V1.0最小可行范围清单.md`。

## 仓库结构

```
yushou/
├── server/          # 后端：Java 17 + Spring Boot 3.3.5，Maven 多模块
│   ├── yushou-common/   # 公共模块：ApiResponse、BizException
│   └── yushou-api/      # API 服务（HTTP/SSE 入口，端口 8080）
├── web/             # 前端：Vue 3 + TS + Vite + Element Plus + Pinia（端口 5173）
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

- 包名前缀 `com.yushou`，统一返回体 `ApiResponse{code,message,data}`，code=0 成功
- 业务异常抛 `BizException`，由 `GlobalExceptionHandler` 统一兜底
- 所有飞书写操作必须走"待确认→执行"规则（架构文档 §飞书集成）
- 模型只接国产 API / 私有化部署，数据不出境（Q-06 硬约束）
- 数据库仅内网访问；留存策略见需求分析书表5-2

## 待办（M1）

- [ ] 飞书 OIDC 登录（当前登录页为占位）
- [ ] 模型网关（国产 LLM 统一接入）
- [ ] 会话/任务接口 + SSE 流式
- [ ] pgvector 连通性验证（已建扩展，待业务表）
