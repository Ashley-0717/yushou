package com.yushou.api.modules;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.modules.common.support.TimeFormat;
import com.yushou.api.modules.meeting.dto.CreateMeetingRequest;
import com.yushou.api.modules.meeting.vo.MeetingVO;
import com.yushou.api.modules.meeting.vo.MinuteActionItemVO;
import com.yushou.api.modules.meeting.vo.MinutesVO;
import com.yushou.api.modules.schedule.vo.RoomAvailabilityVO;
import com.yushou.api.modules.schedule.vo.ScheduleDraftVO;
import com.yushou.api.modules.support.ContractTestSupport;
import com.yushou.api.modules.workitem.vo.WorkItemVO;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * VO 序列化契约：字符串 ID、UTC 时间格式、空值约定（"" / [] / {}）、未生成纪要的 NONE 结构。
 */
class VoContractTest {

    private final ObjectMapper mapper = ContractTestSupport.objectMapper();

    @Test
    void emptyMeetingVoUsesEmptyCollectionsAndEmptyObjectsInsteadOfNull() throws Exception {
        JsonNode node = mapper.readTree(mapper.writeValueAsString(new MeetingVO()));
        assertThat(node.get("meetingId").asText()).isEmpty();
        assertThat(node.get("endTime").asText()).isEmpty();
        assertThat(node.get("location").asText()).isEmpty();
        assertThat(node.get("participants").isArray()).isTrue();
        assertThat(node.get("participants").size()).isZero();
        assertThat(node.get("participantCount").asInt()).isZero();
        assertThat(node.get("transcription").isObject()).isTrue();
        assertThat(node.get("transcription").size()).isZero();
        assertThat(node.get("minutes").isObject()).isTrue();
        assertThat(node.get("minutes").size()).isZero();
        assertThat(node.get("failedReason").isObject()).isTrue();
        assertThat(node.get("failedReason").size()).isZero();
    }

    @Test
    void minutesNoneStructureMatchesDesignDoc() throws Exception {
        JsonNode node = mapper.readTree(mapper.writeValueAsString(MinutesVO.none("1938471029384756501")));
        assertThat(node.get("meetingId").asText()).isEqualTo("1938471029384756501");
        assertThat(node.get("status").asText()).isEqualTo("NONE");
        assertThat(node.get("version").asInt()).isZero();
        assertThat(node.get("actionItems").isArray()).isTrue();
        assertThat(node.get("actionItems").size()).isZero();
        assertThat(node.get("resolutions").isArray()).isTrue();
        assertThat(node.get("resolutions").size()).isZero();
        assertThat(node.get("keyPoints").isArray()).isTrue();
        assertThat(node.get("summary").asText()).isEmpty();
        assertThat(node.get("confirmedBy").asText()).isEmpty();
        assertThat(node.get("confirmedAt").asText()).isEmpty();
        assertThat(node.get("lastGeneratedAt").asText()).isEmpty();
    }

    @Test
    void minutesVoKeepsIdsAsJsonStringsAndGmtTimeFormat() throws Exception {
        MinutesVO vo = new MinutesVO();
        vo.setMinutesId("1938471029384757001");
        vo.setMeetingId("1938471029384756501");
        vo.setStatus("DRAFT");
        vo.setVersion(1);
        vo.setLastGeneratedAt(TimeFormat.format(OffsetDateTime.of(2026, 12, 23, 15, 40, 12, 0,
                ZoneOffset.ofHours(8))));
        MinuteActionItemVO item = new MinuteActionItemVO();
        item.setActionItemId("ai_1");
        item.setOwnerId("1938471029384751008");
        item.setDueTime("2026-12-30 10:00:00");
        vo.getActionItems().add(item);

        JsonNode node = mapper.readTree(mapper.writeValueAsString(vo));
        assertThat(node.get("minutesId").isTextual()).isTrue();
        assertThat(node.get("minutesId").asText()).isEqualTo("1938471029384757001");
        assertThat(node.get("lastGeneratedAt").asText()).isEqualTo("2026-12-23 07:40:12");
        assertThat(node.get("actionItems").get(0).get("ownerId").isTextual()).isTrue();
        assertThat(node.get("actionItems").get(0).get("ownerId").asText()).isEqualTo("1938471029384751008");
        assertThat(node.get("actionItems").get(0).get("dueTime").asText()).isEqualTo("2026-12-30 10:00:00");
    }

    @Test
    void pageResultEmptyListHasZeroPagesAndEmptyArray() throws Exception {
        JsonNode node = mapper.readTree(mapper.writeValueAsString(PageResult.empty(new PageQuery())));
        assertThat(node.get("pageNum").asInt()).isEqualTo(1);
        assertThat(node.get("pageSize").asInt()).isEqualTo(20);
        assertThat(node.get("total").asLong()).isZero();
        assertThat(node.get("pages").asInt()).isZero();
        assertThat(node.get("list").isArray()).isTrue();
        assertThat(node.get("list").size()).isZero();
    }

    @Test
    void timeFormatConvertsOffsetToUtcAndNullToEmptyString() {
        OffsetDateTime beijing = OffsetDateTime.of(2026, 12, 23, 15, 30, 0, 0, ZoneOffset.ofHours(8));
        assertThat(TimeFormat.format(beijing)).isEqualTo("2026-12-23 07:30:00");
        assertThat(TimeFormat.format((OffsetDateTime) null)).isEmpty();
        assertThat(TimeFormat.format((LocalDateTime) null)).isEmpty();
    }

    @Test
    void requestTimeFieldsUseGmtPatternRoundTrip() throws Exception {
        CreateMeetingRequest request = mapper.readValue(
                "{\"title\":\"评审\",\"startTime\":\"2026-12-30 06:00:00\"}", CreateMeetingRequest.class);
        assertThat(request.getStartTime()).isEqualTo(LocalDateTime.of(2026, 12, 30, 6, 0, 0));
        JsonNode node = mapper.readTree(mapper.writeValueAsString(request));
        assertThat(node.get("startTime").asText()).isEqualTo("2026-12-30 06:00:00");
    }

    @Test
    void scheduleAndWorkItemDefaultsFollowContract() throws Exception {
        JsonNode draft = mapper.readTree(mapper.writeValueAsString(new ScheduleDraftVO()));
        assertThat(draft.get("status").asText()).isEqualTo("DRAFT");
        assertThat(draft.get("timeZone").asText()).isEqualTo("Asia/Shanghai");
        assertThat(draft.get("conflicts").isArray()).isTrue();
        assertThat(draft.get("conflicts").size()).isZero();
        assertThat(draft.get("alternatives").isArray()).isTrue();
        assertThat(draft.get("missingFields").isArray()).isTrue();
        assertThat(draft.get("version").asInt()).isZero();

        JsonNode rooms = mapper.readTree(mapper.writeValueAsString(new RoomAvailabilityVO()));
        assertThat(rooms.get("sourceStatus").asText()).isEqualTo("UNAVAILABLE");
        assertThat(rooms.get("rooms").isArray()).isTrue();
        assertThat(rooms.get("rooms").size()).isZero();

        JsonNode workItem = mapper.readTree(mapper.writeValueAsString(new WorkItemVO()));
        assertThat(workItem.get("dueTime").asText()).isEmpty();
        assertThat(workItem.get("completedAt").asText()).isEmpty();
        assertThat(workItem.get("commentCount").asInt()).isZero();
        assertThat(workItem.get("version").asInt()).isZero();
    }
}
