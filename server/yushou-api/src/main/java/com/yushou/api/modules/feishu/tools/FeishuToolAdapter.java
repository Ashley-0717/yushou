package com.yushou.api.modules.feishu.tools;

import java.util.Map;
import java.util.Set;

/**
 * 16.2 工具适配器 SPI：B3 交付「工具适配器 + 注册契约」，网关（B2）负责 OBO/权限/限流/审计接入。
 *
 * <p>红线：适配器一律通过 {@code modules/feishu/port/*} 端口接口访问飞书能力，
 * 不自行判断 mockEnabled、不直接构造 HTTP 客户端；由 Spring 装配决定 Mock / 真实 / 桩实现。</p>
 */
public interface FeishuToolAdapter {

    /** 本适配器实现的工具名集合（与注册契约一一对应）。 */
    Set<String> names();

    /** 执行工具调用；入参已完成 JSON Schema 校验，异常由 invoker 统一映射为失败结果。 */
    FeishuToolResult invoke(String toolName, Map<String, Object> arguments, FeishuToolContext context);
}
