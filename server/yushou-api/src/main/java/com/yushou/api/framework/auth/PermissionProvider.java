package com.yushou.api.framework.auth;

import java.util.Set;

/**
 * 功能权限解析 SPI（由 B1 认证/权限模块提供数据库 + Redis 实现，替换 JWT 内权限声明）。
 *
 * <p>框架只依赖接口：实现类标注 @Component 后自动生效；未提供实现时退回 JWT claims 中的 permissions。</p>
 */
@FunctionalInterface
public interface PermissionProvider {

    /** 返回用户当前有效的功能权限码集合（实时或缓存）；返回 null 表示回退到主体自带权限。 */
    Set<String> permissionsOf(UserPrincipal principal);
}
