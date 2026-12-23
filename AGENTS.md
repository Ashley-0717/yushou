# AGENTS.md — 御助手开发约定

## 构建与验证

- 后端编译：`cd server && mvn -q install -DskipTests`（改 common 后必须先 install，否则 api 模块找不到依赖）
- 后端启动：`cd server/yushou-api && mvn spring-boot:run`（注意：必须在模块目录执行，父目录执行会报 "Unable to find a suitable main class"）
- 前端构建：`cd web && npm.cmd run build`（vue-tsc 类型检查 + vite build；PowerShell 用 `npm.cmd` 不用 `npm`）
- 本地依赖：`cd deploy && docker compose up -d`（PG:5432 / Redis:6379，密码均为 `yushou`）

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
