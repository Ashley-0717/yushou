package com.yushou.api.modules;

import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.api.modules.meeting.controller.MeetingController;
import com.yushou.api.modules.meeting.service.MeetingService;
import com.yushou.api.modules.meeting.service.impl.MeetingServiceImpl;
import com.yushou.api.modules.schedule.controller.ScheduleController;
import com.yushou.api.modules.schedule.service.ScheduleService;
import com.yushou.api.modules.schedule.service.impl.ScheduleServiceImpl;
import com.yushou.api.modules.workitem.controller.WorkItemController;
import com.yushou.api.modules.workitem.service.WorkItemService;
import com.yushou.api.modules.workitem.service.impl.WorkItemServiceImpl;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseStatus;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Step 1 契约骨架守卫：31 个路由与文档逐一对齐；写接口必带 @Idempotent 与 manage 权限；
 * 读接口只有 read 权限；8 个异步/确认接口标注 202；Service 占位实现全部明确抛出 B0201。
 */
class ContractSkeletonTest {

    private static final Set<String> MEETING_ENDPOINTS = Set.of(
            "POST /api/meetings",
            "GET /api/meetings",
            "GET /api/meetings/{meetingId}",
            "POST /api/meetings/{meetingId}/transcriptions",
            "GET /api/meetings/{meetingId}/transcript",
            "PUT /api/meetings/{meetingId}/transcript/speakers",
            "POST /api/meetings/{meetingId}/minutes",
            "GET /api/meetings/{meetingId}/minutes",
            "PUT /api/meetings/{meetingId}/minutes",
            "GET /api/meetings/{meetingId}/minutes/versions",
            "POST /api/meetings/{meetingId}/distributions");

    private static final Set<String> SCHEDULE_ENDPOINTS = Set.of(
            "POST /api/schedule_drafts",
            "PUT /api/schedule_drafts/{draftId}",
            "POST /api/schedules",
            "GET /api/schedules",
            "GET /api/schedules/{scheduleId}",
            "PUT /api/schedules/{scheduleId}",
            "DELETE /api/schedules/{scheduleId}",
            "GET /api/free_busy",
            "GET /api/meeting_rooms/availability");

    private static final Set<String> WORK_ITEM_ENDPOINTS = Set.of(
            "GET /api/work_items",
            "POST /api/work_items",
            "GET /api/work_items/board",
            "POST /api/work_item_extractions",
            "GET /api/work_items/{workItemId}",
            "PUT /api/work_items/{workItemId}",
            "PUT /api/work_items/{workItemId}/status",
            "DELETE /api/work_items/{workItemId}",
            "GET /api/work_items/{workItemId}/comments",
            "POST /api/work_items/{workItemId}/comments",
            "POST /api/work_item_syncs");

    private static final Set<String> ACCEPTED_ENDPOINTS = Set.of(
            "POST /api/meetings/{meetingId}/transcriptions",
            "POST /api/meetings/{meetingId}/minutes",
            "POST /api/meetings/{meetingId}/distributions",
            "POST /api/schedules",
            "PUT /api/schedules/{scheduleId}",
            "DELETE /api/schedules/{scheduleId}",
            "POST /api/work_item_extractions",
            "POST /api/work_item_syncs");

    @Test
    void all31RoutesMatchDesignDocWithPermissionAndIdempotencyRules() {
        Map<Class<?>, String> readPermissions = new LinkedHashMap<>();
        readPermissions.put(MeetingController.class, "meeting:read");
        readPermissions.put(ScheduleController.class, "schedule:read");
        readPermissions.put(WorkItemController.class, "work_item:read");

        Set<String> all = new LinkedHashSet<>();
        for (Map.Entry<Class<?>, String> entry : readPermissions.entrySet()) {
            Class<?> controller = entry.getKey();
            String readPermission = entry.getValue();
            String managePermission = readPermission.replace(":read", ":manage");

            RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            assertThat(classMapping).as("@RequestMapping on %s", controller.getSimpleName()).isNotNull();
            String prefix = classMapping.path().length == 0 ? "" : classMapping.path()[0];

            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                assertThat(mapping.method()).as("method on %s", method.getName()).isNotEmpty();
                for (RequestMethod requestMethod : mapping.method()) {
                    String path = prefix + mapping.path()[0];
                    String endpoint = requestMethod.name() + " " + path;
                    all.add(endpoint);

                    RequirePermissions permission = method.getAnnotation(RequirePermissions.class);
                    assertThat(permission).as("@RequirePermissions on %s", endpoint).isNotNull();
                    boolean write = requestMethod != RequestMethod.GET;
                    assertThat(permission.value())
                            .as("permission on %s", endpoint)
                            .containsExactly(write ? managePermission : readPermission);

                    Idempotent idempotent = method.getAnnotation(Idempotent.class);
                    if (write) {
                        assertThat(idempotent).as("@Idempotent on write endpoint %s", endpoint).isNotNull();
                    } else {
                        assertThat(idempotent).as("GET endpoint must not be idempotent-cached: %s", endpoint).isNull();
                    }

                    ResponseStatus responseStatus = AnnotatedElementUtils.findMergedAnnotation(method, ResponseStatus.class);
                    boolean accepted = responseStatus != null && responseStatus.code() == HttpStatus.ACCEPTED;
                    assertThat(accepted)
                            .as("202 Accepted annotation on %s", endpoint)
                            .isEqualTo(ACCEPTED_ENDPOINTS.contains(endpoint));
                }
            }
        }

        assertThat(all).hasSize(31);
        Set<String> expected = new LinkedHashSet<>();
        expected.addAll(MEETING_ENDPOINTS);
        expected.addAll(SCHEDULE_ENDPOINTS);
        expected.addAll(WORK_ITEM_ENDPOINTS);
        assertThat(all).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void serviceStubsRejectEveryCallWithExplicitNotImplementedError() {
        Map<Class<?>, Object> stubs = new LinkedHashMap<>();
        stubs.put(MeetingService.class, new MeetingServiceImpl());
        stubs.put(ScheduleService.class, new ScheduleServiceImpl());
        stubs.put(WorkItemService.class, new WorkItemServiceImpl());

        int checked = 0;
        for (Map.Entry<Class<?>, Object> entry : stubs.entrySet()) {
            Class<?> serviceInterface = entry.getKey();
            Object stub = entry.getValue();
            List<Method> methods = List.of(serviceInterface.getMethods());
            assertThat(methods).isNotEmpty();
            for (Method method : methods) {
                Object[] args = new Object[method.getParameterCount()];
                Throwable thrown = catchThrowable(() -> method.invoke(stub, args));
                assertThat(thrown)
                        .as("%s.%s should throw", serviceInterface.getSimpleName(), method.getName())
                        .isInstanceOf(InvocationTargetException.class);
                Throwable cause = thrown.getCause();
                assertThat(cause).isInstanceOf(BizException.class);
                BizException biz = (BizException) cause;
                assertThat(biz.getErrorCode()).isEqualTo("B0201");
                assertThat(biz.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(biz.getMessage()).startsWith("not implemented yet: ");
                checked++;
            }
        }
        assertThat(checked).isEqualTo(31);
    }
}
