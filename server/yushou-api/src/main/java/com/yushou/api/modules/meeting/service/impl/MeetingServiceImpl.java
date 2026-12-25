package com.yushou.api.modules.meeting.service.impl;

import com.yushou.api.modules.common.support.NotImplemented;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.common.vo.TaskAcceptedVO;
import com.yushou.api.modules.common.vo.TranscriptionAcceptedVO;
import com.yushou.api.modules.meeting.dto.CreateMeetingRequest;
import com.yushou.api.modules.meeting.dto.DistributeMinutesRequest;
import com.yushou.api.modules.meeting.dto.GenerateMinutesRequest;
import com.yushou.api.modules.meeting.dto.MeetingListQuery;
import com.yushou.api.modules.meeting.dto.StartTranscriptionRequest;
import com.yushou.api.modules.meeting.dto.UpdateMinutesRequest;
import com.yushou.api.modules.meeting.dto.UpdateSpeakersRequest;
import com.yushou.api.modules.meeting.service.MeetingService;
import com.yushou.api.modules.meeting.vo.MeetingVO;
import com.yushou.api.modules.meeting.vo.MinutesVO;
import com.yushou.api.modules.meeting.vo.MinutesVersionVO;
import com.yushou.api.modules.meeting.vo.SpeakerCorrectionVO;
import com.yushou.api.modules.meeting.vo.TranscriptVO;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import org.springframework.stereotype.Service;

/**
 * Step 1 契约骨架：MeetingService 占位实现，所有方法明确抛出“未实现”（B0201），不返回假成功。
 * Step 3 将按 10.1~10.11 逐项替换为基于 meeting / transcription / minute 表的真实实现。
 */
@Service
public class MeetingServiceImpl implements MeetingService {

    @Override
    public MeetingVO create(CreateMeetingRequest request) {
        throw NotImplemented.of("10.1 POST /api/meetings");
    }

    @Override
    public PageResult<MeetingVO> list(MeetingListQuery query) {
        throw NotImplemented.of("10.2 GET /api/meetings");
    }

    @Override
    public MeetingVO detail(String meetingId) {
        throw NotImplemented.of("10.3 GET /api/meetings/{meetingId}");
    }

    @Override
    public TranscriptionAcceptedVO startTranscription(String meetingId, StartTranscriptionRequest request) {
        throw NotImplemented.of("10.4 POST /api/meetings/{meetingId}/transcriptions");
    }

    @Override
    public TranscriptVO transcript(String meetingId) {
        throw NotImplemented.of("10.5 GET /api/meetings/{meetingId}/transcript");
    }

    @Override
    public SpeakerCorrectionVO updateSpeakers(String meetingId, UpdateSpeakersRequest request) {
        throw NotImplemented.of("10.6 PUT /api/meetings/{meetingId}/transcript/speakers");
    }

    @Override
    public TaskAcceptedVO generateMinutes(String meetingId, GenerateMinutesRequest request) {
        throw NotImplemented.of("10.7 POST /api/meetings/{meetingId}/minutes");
    }

    @Override
    public MinutesVO minutes(String meetingId) {
        throw NotImplemented.of("10.8 GET /api/meetings/{meetingId}/minutes");
    }

    @Override
    public MinutesVO updateMinutes(String meetingId, UpdateMinutesRequest request) {
        throw NotImplemented.of("10.9 PUT /api/meetings/{meetingId}/minutes");
    }

    @Override
    public PageResult<MinutesVersionVO> minuteVersions(String meetingId, PageQuery pageQuery) {
        throw NotImplemented.of("10.10 GET /api/meetings/{meetingId}/minutes/versions");
    }

    @Override
    public ConfirmationRefVO distribute(String meetingId, DistributeMinutesRequest request) {
        throw NotImplemented.of("10.11 POST /api/meetings/{meetingId}/distributions");
    }
}
