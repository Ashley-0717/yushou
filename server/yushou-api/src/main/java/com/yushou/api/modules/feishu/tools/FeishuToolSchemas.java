package com.yushou.api.modules.feishu.tools;

import java.util.List;

/**
 * 16.2 MCP 工具注册契约与 JSON Schema（接口文档 16.2 + 回执 Q8）。
 *
 * <p>V1.0 注册 11 个工具；另 2 个工具（{@code feishu_minutes_get_transcript} /
 * {@code feishu_docs_upload_file}）适配器已实现但按 Q8 仅保留契约占位（enabled=false）：
 * 妙记/云文档真实 token 6.6 未联调，且 10.4 / 10.11 已分别由 {@code FeishuMinutesPort} /
 * {@code FeishuDocsPort} 直接支撑，V1.0 不暴露给工具网关。
 * {@code feishu_approval_*} 为 V1.1 仅契约占位（见第十七章），无适配器、不可调用。</p>
 *
 * <p>写工具 required 一律含 {@code idempotencyKey}（映射飞书 uuid / client_token）；
 * {@code userIds} 数组上限 20 对应 16.2「≤20」约束；入参不含 tenantId/userId，由网关注入 OBO。</p>
 */
public final class FeishuToolSchemas {

    private FeishuToolSchemas() {
    }

    private static final String IDEMPOTENCY = """
            "idempotencyKey": {"type": "string", "minLength": 8, "maxLength": 128}""";

    public static List<FeishuToolDefinition> definitions() {
        return List.of(
                def("feishu_contact_search_user", "搜索员工", "按姓名/关键词搜索员工，映射姓名→userId/open_id（邮箱脱敏）",
                        FeishuToolDefinition.RISK_READ, false, true, false, """
                        {"type":"object","additionalProperties":false,"required":["query"],
                         "properties":{
                           "query":{"type":"string","minLength":1,"maxLength":64},
                           "deptId":{"type":"string","maxLength":64}
                         }}"""),
                def("feishu_contact_list_department_users", "查询部门成员", "按部门 ID 分页查询成员（邮箱脱敏）",
                        FeishuToolDefinition.RISK_READ, false, true, false, """
                        {"type":"object","additionalProperties":false,"required":["deptId"],
                         "properties":{
                           "deptId":{"type":"string","minLength":1,"maxLength":64},
                           "pageSize":{"type":"integer","minimum":1,"maximum":50}
                         }}"""),
                def("feishu_im_send_card", "发送飞书卡片", "发送确认卡片/纪要卡片/通知（系统进度通知给发起人本人除外需确认）",
                        FeishuToolDefinition.RISK_WRITE, true, true, true, """
                        {"type":"object","additionalProperties":false,
                         "required":["receiveIdType","receiveId","card","idempotencyKey"],
                         "properties":{
                           "receiveIdType":{"type":"string","enum":["open_id","chat_id"]},
                           "receiveId":{"type":"string","minLength":1,"maxLength":128},
                           "card":{"type":"object"},
                           %s
                         }}""".formatted(IDEMPOTENCY)),
                def("feishu_im_send_text", "发送文本消息", "向单聊/群发送文本消息",
                        FeishuToolDefinition.RISK_WRITE, true, true, false, """
                        {"type":"object","additionalProperties":false,
                         "required":["receiveIdType","receiveId","text","idempotencyKey"],
                         "properties":{
                           "receiveIdType":{"type":"string","enum":["open_id","chat_id"]},
                           "receiveId":{"type":"string","minLength":1,"maxLength":128},
                           "text":{"type":"string","minLength":1,"maxLength":4000},
                           %s
                         }}""".formatted(IDEMPOTENCY)),
                def("feishu_calendar_list_freebusy", "查询用户忙闲", "查询用户忙闲（只返回时段，不含标题/参会人）",
                        FeishuToolDefinition.RISK_READ, false, true, false, """
                        {"type":"object","additionalProperties":false,
                         "required":["userIds","startTime","endTime"],
                         "properties":{
                           "userIds":{"type":"array","minItems":1,"maxItems":20,
                                     "items":{"type":"string","minLength":1,"maxLength":64}},
                           "startTime":{"type":"string","minLength":10,"maxLength":40},
                           "endTime":{"type":"string","minLength":10,"maxLength":40}
                         }}"""),
                def("feishu_calendar_create_event", "创建日程并发邀约", "创建日程并邀请参会人",
                        FeishuToolDefinition.RISK_WRITE, true, true, false, """
                        {"type":"object","additionalProperties":false,
                         "required":["summary","startTime","endTime","idempotencyKey"],
                         "properties":{
                           "summary":{"type":"string","minLength":1,"maxLength":256},
                           "startTime":{"type":"string","minLength":10,"maxLength":40},
                           "endTime":{"type":"string","minLength":10,"maxLength":40},
                           "attendeeIds":{"type":"array","maxItems":100,"items":{"type":"string"}},
                           "location":{"type":"string","maxLength":256},
                           "roomId":{"type":"string","maxLength":128},
                           "reminderMinutes":{"type":"array","maxItems":10,"items":{"type":"integer","minimum":0}},
                           %s
                         }}""".formatted(IDEMPOTENCY)),
                def("feishu_calendar_update_event", "修改日程/改期", "按需修改日程可变字段",
                        FeishuToolDefinition.RISK_WRITE, true, true, false, """
                        {"type":"object","additionalProperties":false,
                         "required":["eventId","idempotencyKey"],
                         "properties":{
                           "eventId":{"type":"string","minLength":1,"maxLength":128},
                           "summary":{"type":"string","maxLength":256},
                           "startTime":{"type":"string","minLength":10,"maxLength":40},
                           "endTime":{"type":"string","minLength":10,"maxLength":40},
                           "attendeeIds":{"type":"array","maxItems":100,"items":{"type":"string"}},
                           "location":{"type":"string","maxLength":256},
                           "reminderMinutes":{"type":"array","maxItems":10,"items":{"type":"integer","minimum":0}},
                           %s
                         }}""".formatted(IDEMPOTENCY)),
                def("feishu_calendar_delete_event", "取消日程", "取消日程（对已取消事件重复调用幂等成功）",
                        FeishuToolDefinition.RISK_WRITE, true, true, false, """
                        {"type":"object","additionalProperties":false,"required":["eventId","idempotencyKey"],
                         "properties":{
                           "eventId":{"type":"string","minLength":1,"maxLength":128},
                           %s
                         }}""".formatted(IDEMPOTENCY)),
                def("feishu_task_create_task", "创建飞书任务", "创建飞书任务（待办同步/纪要分发）",
                        FeishuToolDefinition.RISK_WRITE, true, true, false, """
                        {"type":"object","additionalProperties":false,"required":["summary","idempotencyKey"],
                         "properties":{
                           "summary":{"type":"string","minLength":1,"maxLength":256},
                           "description":{"type":"string","maxLength":4000},
                           "dueTime":{"type":"string","minLength":10,"maxLength":40},
                           "ownerId":{"type":"string","maxLength":64},
                           %s
                         }}""".formatted(IDEMPOTENCY)),
                def("feishu_task_update_task", "更新飞书任务", "更新飞书任务状态/责任人/截止时间",
                        FeishuToolDefinition.RISK_WRITE, true, true, false, """
                        {"type":"object","additionalProperties":false,"required":["taskId","idempotencyKey"],
                         "properties":{
                           "taskId":{"type":"string","minLength":1,"maxLength":128},
                           "summary":{"type":"string","maxLength":256},
                           "description":{"type":"string","maxLength":4000},
                           "status":{"type":"string","maxLength":32},
                           "ownerId":{"type":"string","maxLength":64},
                           "dueTime":{"type":"string","minLength":10,"maxLength":40},
                           %s
                         }}""".formatted(IDEMPOTENCY)),
                def("feishu_docs_get_content", "读取云文档正文", "读取云文档正文（知识入库/文档处理）",
                        FeishuToolDefinition.RISK_READ, false, true, false, """
                        {"type":"object","additionalProperties":false,"minProperties":1,"maxProperties":1,
                         "properties":{
                           "docToken":{"type":"string","minLength":1,"maxLength":256},
                           "docUrl":{"type":"string","minLength":1,"maxLength":512}
                         }}"""),
                // ==== Q8：V1.1 契约占位（适配器已实现，V1.0 不注册给网关） ====
                def("feishu_minutes_get_transcript", "获取妙记转写产物", "获取妙记转写产物（ASR 首选路径；V1.1 网关暴露）",
                        FeishuToolDefinition.RISK_READ, false, false, false, """
                        {"type":"object","additionalProperties":false,"minProperties":1,"maxProperties":1,
                         "properties":{
                           "minutesToken":{"type":"string","minLength":1,"maxLength":256},
                           "minutesUrl":{"type":"string","minLength":1,"maxLength":512}
                         }}"""),
                def("feishu_docs_upload_file", "上传/归档文件到云文档", "上传平台文件到飞书云文档（V1.1 网关暴露）",
                        FeishuToolDefinition.RISK_WRITE, true, false, false, """
                        {"type":"object","additionalProperties":false,
                         "required":["fileName","fileId","idempotencyKey"],
                         "properties":{
                           "fileName":{"type":"string","minLength":1,"maxLength":256},
                           "fileId":{"type":"string","minLength":1,"maxLength":64},
                           "folderToken":{"type":"string","maxLength":128},
                           %s
                         }}""".formatted(IDEMPOTENCY)),
                // ==== 第十七章 V1.1 审批预留，仅锁定契约方向，无适配器 ====
                def("feishu_approval_*", "飞书审批（V1.1 预留）", "流程目录/提交/撤回/进度，见第十七章；V1.0 不实现",
                        FeishuToolDefinition.RISK_WRITE, true, false, false, """
                        {"type":"object","additionalProperties":false,"properties":{}}""")
        );
    }

    private static FeishuToolDefinition def(String name, String displayName, String description,
                                            String riskLevel, boolean requiresConfirmation, boolean enabled,
                                            boolean selfNotificationAllowed, String schema) {
        return new FeishuToolDefinition(name, displayName, description, riskLevel, requiresConfirmation,
                enabled, selfNotificationAllowed, schema);
    }
}
