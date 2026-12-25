package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.BusyRange;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.CreateEventCommand;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.CreatedEvent;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.DeletedEvent;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.UpdateEventCommand;
import com.yushou.api.modules.feishu.port.FeishuCalendarPort.UpdatedEvent;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6.1 日历真实适配器单测：忙闲解析、创建（幂等缓存/content）、更新（PATCH 仅非空字段）、取消（已取消幂等）与未配置日历报错。
 */
class RealFeishuCalendarPortTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final String CAL = "feishu_cal_001";

    @Test
    void listFreeBusyParsesRangeAndSendsIsoWindow() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if (req.body().contains("\"ou_1\"")) {
                return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"freebusy_list\":["
                        + "{\"start_time\":\"2026-12-26T01:00:00+08:00\","
                        + "\"end_time\":\"2026-12-26T02:00:00+08:00\"}]}}");
            }
            return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"freebusy_list\":["
                    + "{\"start_time\":\"1798198800\",\"end_time\":\"1798202400\"}]}}");
        })) {
            RealFeishuCalendarPort port = new RealFeishuCalendarPort(stub.newClient(), CAL);
            OffsetDateTime start = OffsetDateTime.parse("2026-12-26T00:00:00+08:00");
            OffsetDateTime end = OffsetDateTime.parse("2026-12-26T08:00:00+08:00");

            Map<String, List<BusyRange>> busy = port.listFreeBusy(List.of("ou_1", "ou_2"), start, end);

            assertThat(busy).containsKeys("ou_1", "ou_2");
            assertThat(busy.get("ou_1")).hasSize(1);
            assertThat(busy.get("ou_1").get(0).startTime().toInstant())
                    .isEqualTo(OffsetDateTime.parse("2026-12-26T01:00:00+08:00").toInstant());
            assertThat(busy.get("ou_2")).hasSize(1);

            assertThat(stub.requests()).hasSize(2);
            for (int i = 0; i < 2; i++) {
                FeishuStubServer.Request request = stub.requests().get(i);
                assertThat(request.path()).isEqualTo("/open-apis/calendar/v4/freebusy/list");
                assertThat(request.query()).isEqualTo("user_id_type=open_id");
                JsonNode body = objectMapper.readTree(request.body());
                assertThat(body.path("user_id").asText()).isEqualTo(i == 0 ? "ou_1" : "ou_2");
                assertThat(body.has("user_ids")).isFalse();
                assertThat(body.path("time_min").asText()).isEqualTo("2026-12-26T00:00:00+08:00");
                assertThat(body.path("time_max").asText()).isEqualTo("2026-12-26T08:00:00+08:00");
            }
        }
    }

    @Test
    void listFreeBusyReturnsEmptyRangesWhenUserHasNoBusySlot() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{}}"))) {
            RealFeishuCalendarPort port = new RealFeishuCalendarPort(stub.newClient(), CAL);
            Map<String, List<BusyRange>> busy = port.listFreeBusy(List.of("ou_1"),
                    OffsetDateTime.parse("2026-12-26T00:00:00+08:00"),
                    OffsetDateTime.parse("2026-12-27T00:00:00+08:00"));

            assertThat(busy).containsOnlyKeys("ou_1");
            assertThat(busy.get("ou_1")).isEmpty();
        }
    }

    @Test
    void createEventSendsAttendeesRemindersAndCachesIdempotencyKey() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"event\":{\"event_id\":\"evt_100\","
                        + "\"vchat\":{\"meeting_url\":\"https://vc.feishu.cn/j/100\"}}}}"))) {
            RealFeishuCalendarPort port = new RealFeishuCalendarPort(stub.newClient(), CAL);
            CreateEventCommand command = new CreateEventCommand("需求评审", 
                    OffsetDateTime.parse("2026-12-26T10:00:00+08:00"),
                    OffsetDateTime.parse("2026-12-26T11:00:00+08:00"),
                    List.of("ou_1", "ou_2"), "会议室A", null, List.of(15, 5), "cal-key-1");

            CreatedEvent created = port.createEvent(command);
            CreatedEvent again = port.createEvent(command);

            assertThat(created.eventId()).isEqualTo("evt_100");
            assertThat(created.meetingUrl()).isEqualTo("https://vc.feishu.cn/j/100");
            assertThat(again).isEqualTo(created);
            assertThat(stub.requests()).hasSize(1);
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.path()).isEqualTo("/open-apis/calendar/v4/calendars/" + CAL + "/events");
            assertThat(request.query()).isEqualTo("user_id_type=open_id");
            JsonNode body = objectMapper.readTree(request.body());
            assertThat(body.path("summary").asText()).isEqualTo("需求评审");
            assertThat(body.path("start_time").path("timestamp").asText())
                    .isEqualTo(String.valueOf(OffsetDateTime.parse("2026-12-26T10:00:00+08:00").toEpochSecond()));
            assertThat(body.path("start_time").path("timezone").asText()).isEqualTo("Asia/Shanghai");
            assertThat(body.path("attendees")).hasSize(2);
            assertThat(body.path("attendees").get(0).path("type").asText()).isEqualTo("user");
            assertThat(body.path("attendees").get(0).path("user_id").asText()).isEqualTo("ou_1");
            assertThat(body.path("location").path("name").asText()).isEqualTo("会议室A");
            assertThat(body.path("reminders")).hasSize(2);
        }
    }

    @Test
    void updateEventSendsOnlyProvidedFieldsAndSkipsWhenNothingToChange() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req ->
                FeishuStubServer.Response.ok("{\"code\":0,\"data\":{\"event\":{\"event_id\":\"evt_100\"}}}"))) {
            RealFeishuCalendarPort port = new RealFeishuCalendarPort(stub.newClient(), CAL);

            UpdatedEvent unchanged = port.updateEvent(new UpdateEventCommand("evt_100", null, null, null,
                    null, null, null, "k"));
            assertThat(unchanged.updatedFlag()).isFalse();
            assertThat(stub.requests()).isEmpty();

            UpdatedEvent updated = port.updateEvent(new UpdateEventCommand("evt_100", "新标题", null, null,
                    null, "会议室B", null, "k2"));
            assertThat(updated.updatedFlag()).isTrue();
            FeishuStubServer.Request request = stub.lastRequest();
            assertThat(request.method()).isEqualTo("PATCH");
            assertThat(request.path()).isEqualTo("/open-apis/calendar/v4/calendars/" + CAL + "/events/evt_100");
            JsonNode body = objectMapper.readTree(request.body());
            assertThat(body.has("summary")).isTrue();
            assertThat(body.has("location")).isTrue();
            assertThat(body.has("start_time")).isFalse();
            assertThat(body.has("attendees")).isFalse();
        }
    }

    @Test
    void deleteEventTreatsAlreadyCancelledAsIdempotentSuccess() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> {
            if (req.path().endsWith("/evt_cancelled")) {
                return FeishuStubServer.Response.ok("{\"code\":193003,\"msg\":\"event is deleted\"}");
            }
            return FeishuStubServer.Response.ok("{\"code\":0,\"data\":{}}");
        })) {
            RealFeishuCalendarPort port = new RealFeishuCalendarPort(stub.newClient(), CAL);

            DeletedEvent first = port.deleteEvent("evt_ok", "k1");
            DeletedEvent cancelled = port.deleteEvent("evt_cancelled", "k2");

            assertThat(first).isEqualTo(new DeletedEvent("evt_ok", true));
            assertThat(cancelled).isEqualTo(new DeletedEvent("evt_cancelled", true));
            assertThat(stub.lastRequest().method()).isEqualTo("DELETE");
        }
    }

    @Test
    void writeOperationsFailFastWhenCalendarIdMissingAndRejectsBadInput() throws Exception {
        try (FeishuStubServer stub = FeishuStubServer.start(req -> FeishuStubServer.Response.ok("{\"code\":0}"))) {
            RealFeishuCalendarPort noCalendar = new RealFeishuCalendarPort(stub.newClient(), " ");
            assertThatThrownBy(() -> noCalendar.createEvent(new CreateEventCommand("x",
                    OffsetDateTime.now(), OffsetDateTime.now().plusHours(1), null, null, null, null, "k")))
                    .isInstanceOf(BizException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
            assertThatThrownBy(() -> noCalendar.deleteEvent("evt_1", "k"))
                    .isInstanceOf(BizException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());

            RealFeishuCalendarPort port = new RealFeishuCalendarPort(stub.newClient(), CAL);
            assertThatThrownBy(() -> port.listFreeBusy(List.of(), OffsetDateTime.now(), OffsetDateTime.now()))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> port.listFreeBusy(List.of("u1"), OffsetDateTime.now().plusHours(1),
                    OffsetDateTime.now()))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> port.createEvent(new CreateEventCommand("x",
                    OffsetDateTime.now(), OffsetDateTime.now().minusHours(1), null, null, null, null, "k")))
                    .isInstanceOf(BizException.class);
        }
    }
}
