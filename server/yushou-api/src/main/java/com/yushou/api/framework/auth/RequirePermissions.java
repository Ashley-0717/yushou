package com.yushou.api.framework.auth;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明接口所需功能权限码（接口设计文档 2.8，如 "task:create"、"kb:manage"）。
 *
 * <p>可标注在 Controller 类或方法上；方法上的声明覆盖类上的声明。
 * 缺少登录态返回 A0201，缺少权限返回 A0301。</p>
 *
 * <pre>
 * &#64;PostMapping
 * &#64;RequirePermissions("task:create")
 * public ApiResponse&lt;TaskVO&gt; create(&#64;Valid &#64;RequestBody CreateTaskRequest request) { ... }
 * </pre>
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequirePermissions {

    /** 所需功能权限码，全部满足才放行。 */
    String[] value();
}
