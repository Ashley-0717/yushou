# 御助手接口公共框架使用指南（V1.0）

> 对应接口设计文档 `08_御助手接口设计文档_V1.0.md` 第二章（全局规范）。
> 目标：B1/B2/B3 三条线写接口时不再各写一套统一响应、错误码、分页、trace、鉴权上下文、幂等逻辑；相同能力只维护一份。

## 1. 代码位置

```
server/
├── yushou-common/src/main/java/com/yushou/common/
│   ├── api/ApiResponse.java      # 统一响应体（traceId 自动对齐）
│   ├── api/ErrorCode.java        # 接口文档 2.5 错误码总表（唯一登记处）
│   ├── api/PageQuery.java        # 分页/排序入参（pageNum/pageSize/sortBy/sortOrder）
│   ├── api/PageResult.java       # 分页出参（pageNum/pageSize/total/pages/list）
│   ├── api/TraceContext.java     # traceId 上下文 + MDC
│   └── exception/BizException.java
└── yushou-api/src/main/java/com/yushou/api/
    ├── config/GlobalExceptionHandler.java   # 业务/校验/协议异常 → 统一响应
    ├── config/JacksonConfig.java            # 时间格式（UTC, yyyy-MM-dd HH:mm:ss）
    ├── config/MyBatisPlusConfig.java        # PostgreSQL 分页插件（全局唯一）
    └── framework/
        ├── web/TraceIdFilter.java           # X-Trace-Id 生成/透传/回写/清理
        ├── web/ApiVersionFilter.java        # X-API-Version 校验（默认 1.0）
        ├── web/FilterErrors.java
        ├── web/WebMvcConfig.java            # 注册权限拦截器
        ├── auth/JwtAuthFilter.java          # Bearer JWT → AuthContext；X-Tenant-Id 校验
        ├── auth/UserPrincipal.java          # 当前用户主体（record）
        ├── auth/AuthContext.java            # current()/require()/tenantId()/userId()
        ├── auth/RequirePermissions.java     # 功能权限码注解
        ├── auth/PermissionProvider.java     # 权限解析 SPI（B1 提供 DB/Redis 实现）
        ├── auth/AuthInterceptor.java        # 注解权限校验
        └── idempotency/
            ├── Idempotent.java              # 写接口幂等注解
            ├── IdempotencyAspect.java       # Idempotency-Key 校验/响应快照/互斥锁
            ├── IdempotencyStore.java        # 存储 SPI
            └── RedisIdempotencyStore.java   # Redis 实现
```

## 2. 一个新接口的标准写法

```java
@RestController
@RequestMapping("/api/knowledge_bases")
@RequiredArgsConstructor
public class KnowledgeBaseController {

    private final KnowledgeBaseService service;

    /** 列表：分页参数直接绑定 PageQuery，排序字段走白名单 */
    @GetMapping
    public ApiResponse<PageResult<KnowledgeBaseVO>> list(PageQuery query) {
        return ApiResponse.ok(service.list(query)); // service 内：total → query.clampPageNum(total) → PageResult.of(...)
    }

    /** 详情：资源不存在统一抛 notFound */
    @GetMapping("/{kbId}")
    public ApiResponse<KnowledgeBaseVO> detail(@PathVariable String kbId) {
        return ApiResponse.ok(service.detail(kbId)); // 查不到：throw BizException.notFound("kb not found: " + kbId);
    }

    /** 创建：功能权限 + 幂等键 + Bean Validation + 当前用户/租户 */
    @PostMapping
    @RequirePermissions("kb:manage")
    @Idempotent
    public ApiResponse<CreateKnowledgeBaseResponse> create(@Valid @RequestBody CreateKnowledgeBaseRequest request) {
        UserPrincipal user = AuthContext.require();
        return ApiResponse.ok(service.create(user.tenantId(), user.userId(), request));
    }
}
```

Service 内常用：

```java
String tenantId = AuthContext.tenantId();          // 租户一律取 JWT，不信任入参
throw BizException.notFound("document not found: " + docId);
throw BizException.dataForbidden("doc not in user's ACL");   // A0302
throw BizException.conflict("version mismatch");             // A0430
throw BizException.of(ErrorCode.MODEL_UNAVAILABLE, "qwen timeout"); // C0101 + 默认 userTip
```

分页 Service 模板（MyBatis-Plus）：

```java
public PageResult<KnowledgeBaseVO> list(PageQuery query) {
    query.validate();
    Set<String> allowedSort = PageQuery.allow("createdAt", "updatedAt", "name");
    String sortBy = query.requireAllowedSortBy(allowedSort); // 非法字段 A0402
    long total = mapper.count(query);
    int pageNum = query.clampPageNum(total);                 // 请求页 > 总页数时取最后一页
    List<KnowledgeBaseVO> list = mapper.selectPage(pageNum, query.resolvedPageSize(), sortBy, query.isAsc());
    return PageResult.of(list, total, query);
}
```

## 3. 已统一的能力

| 能力 | 用法 | 实现要点 |
| --- | --- | --- |
| 统一响应 | `ApiResponse.ok(data)` / 抛 `BizException` | `code=00000` 成功；`fail` 使用 `ErrorCode` 默认 `userTip`；`traceId` 与响应头一致 |
| 错误码 | `ErrorCode.A0403` + `BizException.of(...)` | 全部登记在 `ErrorCode`（成功 + A/B/C 共 34 个，其中错误码 33 个），禁止在业务代码里临时造码；新增先改接口文档再改枚举 |
| 异常兜底 | 无需 try-catch | `GlobalExceptionHandler` 映射 Bean Validation（必填→A0401、范围→A0403、格式→A0402）、JSON 解析失败→A0402、缺参/缺头→A0401、方法/媒体类型/上传超限/404/403、未知异常→B0001 且不泄露堆栈 |
| 分页排序 | `PageQuery` + `PageResult.of(list, total, query)` | `pageNum<1` 按 1；`pageSize` 1~100 越界 A0403；`sortBy` 白名单非法 A0402；`sortOrder` 仅 ASC/DESC；空列表返回 `[]`，`pages=0` |
| TraceId | 无需在 Controller 处理 | `TraceIdFilter` 读 `X-Trace-Id`（32 位 hex，非法则新生成）→ 写 `TraceContext` + MDC → 响应头回写 → 请求结束清理；日志模板可用 `%X{traceId}`；响应体 `traceId` 自动取同一个 |
| 版本头 | 无需处理 | 缺失按 `1.0`；显式传非 `1.0` 返回 400 A0403；`API_REQUIRE_VERSION=true` 时缺失返回 A0401；`/api/webhooks/**` 不校验 |
| 登录上下文 | `AuthContext.require()`、`AuthContext.get()` | `JwtAuthFilter` 解析 `Authorization: Bearer` → `UserPrincipal(userId, tenantId, deptId, name, email, roles, permissions, sessionVersion)`；旧 JWT 无 `tenantId` 时回落 `"default"` |
| 租户校验 | 自动 | 请求带 `X-Tenant-Id` 且与 JWT `tenantId` 不一致 → 403 A0303 |
| 功能权限 | `@RequirePermissions("kb:manage")`（类/方法） | 未登录 A0201；缺权限 A0301；优先取 `PermissionProvider` 实时权限，未实现时退回 JWT `permissions` |
| 写接口幂等 | `@Idempotent`（可配 `ttlSeconds`、`lockSeconds`） | 必带 `Idempotency-Key`（16~64 位 `[A-Za-z0-9_-]`）；同 key 同请求体返回首次成功响应 + `Idempotency-Replayed: true`；同 key 不同请求体或处理中 → A0429；业务异常不缓存 |
| 时间格式 | 直接用 `LocalDateTime`/`LocalDate` | 全局 `yyyy-MM-dd HH:mm:ss` / `yyyy-MM-dd`，按 UTC 理解；`JacksonConfig` 已配置，无需字段注解 |
| 分页插件 | 直接注入 `Page`/使用分页查询 | `MyBatisPlusConfig` 已注册 PostgreSQL 分页拦截器，全项目仅此一个 Bean |

## 4. 过渡期开关（`application.yml` → `yushou.*`）

```yaml
yushou:
  api:
    version: "1.0"
    require-version: ${API_REQUIRE_VERSION:false}   # 打开后所有用户接口必须带 X-API-Version
    version-check-enabled: true
  auth:
    enforce: ${AUTH_ENFORCE:false}                  # 打开后非白名单 /api 接口强制 Bearer
    public-paths:                                   # 免登录白名单（enforce=true 时生效）
      - /api/auth/feishu/**
      - /api/auth/feishu_login
      - /api/auth/refresh
      - /api/auth/refreshs
      - /api/webhooks/**
      - /api/health
      - /api/health/**
```

- **当前默认 `enforce=false`**：有合法 token 就写入 `AuthContext`，无 token 不拦截，保证现有 `/api/conversations`、健康检查、联调脚本兼容；使用 `@RequirePermissions` 或 `AuthContext.require()` 的接口仍会返回 401。
- B1 完成第五章（正式登录/刷新/登出/me）并让前端统一带 token 后：将 `AUTH_ENFORCE=true`、`API_REQUIRE_VERSION=true` 写入部署 `.env`。
- 旧 JWT（仅 openId/unionId/name/email）缺少 `tenantId/roles/sessionVersion` 时不会报错，按 `default` / 空角色 / 0 处理；B1 新签发的 JWT 应写入 2.8 规定的 claims（`sub`、`tenantId`、`deptId`、`roles`、`sessionVersion`、`jti`），**禁止**放权限明细和敏感信息。

## 5. 各条线仍需自己实现的共享接口（已冻结方向，避免重复造轮子）

| 共享服务 | 归口 | 约定 |
| --- | --- | --- |
| 权限解析 `PermissionProvider` | 林杉（B1） | 实现后 `@RequirePermissions` 自动走数据库/Redis；不要在各 Controller 手写权限查询 |
| 会话版本 `sessionVersion`、退出登录失效（jti + Redis） | 林杉（B1） | 在 `JwtAuthFilter` / 认证服务层补齐；无需改其他模块 |
| 高危操作二次验证 `X-Reauth-Token` | 林杉（B1） | `POST /api/auth/reauths` + 拦截器；其他模块高危接口标注即可 |
| 文件上传/下载/导出 `FileStorageService` / `ExportService` | 林杉（第十四章） | 会议纪要、文档处理通过内部 Service 调用，不直接操作存储 |
| 审计落库 `AuditRecorder`（异步、只追加） | 林杉（第十五章 15.7） | 其他模块写操作统一调用，禁止各自写审计表 |
| 飞书开放平台客户端 `FeishuClient`（token、消息卡片、日历、任务、验签、事件去重） | 小魚（第十六章 + 第十章） | 登录换票、发卡片、回调验签复用同一客户端；密钥只从环境变量读 |
| 确认单服务 `ConfirmationService` + 飞书写执行适配 | 林杉（2.9 / 第十三章 13.9~13.11）；执行器调用小魚 `FeishuClient` | 日程/待办/纪要分发/任务中心统一走确认单；决策接口必须带 `Idempotency-Key` |
| 任务编排 `TaskCenterService`（任务、步骤、事件、SSE） | 林杉（第十三章） | 场景侧（B3）只调用内部 Service 创建/推进任务，不直接写 `task_*` 表；SSE 事件见文档 2.10 |
| 通知 `NotificationService` | 林杉（第六章） | 各场景通过内部方法发送站内通知 |
| 实体/枚举/Mapper 基线（`domain`） | 数据库设计审核 + Flyway + 实体基线 | 实体字段与表结构唯一归口；其他人只读引用，不各自建实体/Mapper |

> 跨模块调用只依赖对方 `service` 接口 / DTO，不直接访问对方 Mapper；DTO 放各自模块的 `dto` 包，实体（DO）禁止跨模块暴露。

## 6. 包结构约定（按人划分所有权，减少合并冲突）

```
com.yushou.api
├── framework/      # 公共接口框架（林杉维护；其他人只提需求/PR，不各自复制）
├── auth/           # 第五章 认证与会话（林杉）
├── workbench/      # 第六章 工作台与通知（林杉）
├── knowledge/      # 第七章 知识库（林杉）
├── document/       # 第八章 文档处理（林杉）
├── conversation/   # 第九章 对话与知识问答（林杉）
├── task/           # 第十三章 任务中心与编排（林杉）
├── confirmation/   # 2.9 确认单与执行（林杉）
├── storage/        # 第十四章 文件与导出（林杉）
├── admin/          # 第十五章 管理后台（林杉）
├── meeting/        # 第十章 会议纪要（小魚）
├── schedule/       # 第十一章 日程管理（小魚）
├── workitem/       # 第十二章 任务协同（小魚）
├── feishu/         # 第十六章 飞书回调与工具契约（小魚）
└── domain/         # 实体/枚举/Mapper（按 Flyway 基线产出，其他人只读引用）
```

Controller 只做参数绑定、权限/幂等注解、调用 Service；业务规则、事务、状态机放 Service；禁止 Controller 直接注入 Mapper。

## 7. 验收与自测

- 每个接口至少要有一个 MockMvc 测试：成功响应结构（`errorCode=00000`、`traceId` 非空）、关键失败错误码（参数错误/无权限/不存在/状态冲突等）。可参考 `JwtAuthFilterTest`、`IdempotencyAspectTest`、`ChatControllerTest`。
- 本地验证命令：

```bash
cd server
mvn -q -pl yushou-api -am test          # 全部单测（当前 59 个：公共模块 12 + 接口框架 29 + 既有模型网关 18）
cd ../web && npm.cmd run build          # 前端类型检查 + 构建
```

## 8. 常见坑

- 新增错误码：先登记 `ErrorCode` 枚举（码值唯一、5 位），不要直接写字符串；`ApiResponse.fail(ErrorCode, ...)` 自动带默认 `userTip`。
- `@Idempotent` 只加在返回 `ApiResponse` 的写接口上；GET/SSE/Webhook 不加（Webhook 按事件 ID 幂等）。
- 幂等指纹包含方法参数 JSON；请求 DTO 不要放 `Object`/`Map` 随机顺序字段，避免同请求指纹不稳定。
- `LocalDateTime` 假设存的是 UTC；前端/后端转换由展示层处理，不要用 `new Date()` 字符串直接入库。
- 雪花 ID `Long` 字段返回前端时加 `@JsonSerialize(using = ToStringSerializer.class)` 或 VO 转 String，避免 JS 精度丢失。
- 方法级 `@RequirePermissions` 会覆盖类级声明；数据级权限仍需在 Service 内按资源校验。
- 幂等/鉴权/trace 的 ThreadLocal 均由最外层 Filter 清理；自建异步线程（`@Async`、线程池、SSE）需手工传递 `traceId`/`tenantId`，不要依赖自动继承。
