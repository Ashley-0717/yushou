package com.yushou.api.modules.meeting.service;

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
import com.yushou.api.modules.meeting.vo.MeetingVO;
import com.yushou.api.modules.meeting.vo.MinutesVO;
import com.yushou.api.modules.meeting.vo.MinutesVersionVO;
import com.yushou.api.modules.meeting.vo.SpeakerCorrectionVO;
import com.yushou.api.modules.meeting.vo.TranscriptVO;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

/**
 * 第十章 会议纪要（10.1~10.11）业务接口。Controller 只做参数校验与路由，全部委托此处。
 */
public interface MeetingService {

    /** 10.1 创建会议 */
    MeetingVO create(CreateMeetingRequest request);

    /** 10.2 会议列表 */
    PageResult<MeetingVO> list(MeetingListQuery query);

    /** 10.3 会议详情 */
    MeetingVO detail(String meetingId);

    /** 10.4 发起语音转写（异步任务，202；走 TaskPort 建任务） */
    TranscriptionAcceptedVO startTranscription(String meetingId, StartTranscriptionRequest request);

    /** 10.5 查询转写结果 */
    TranscriptVO transcript(String meetingId);

    /** 10.6 校正发言人 */
    SpeakerCorrectionVO updateSpeakers(String meetingId, UpdateSpeakersRequest request);

    /** 10.7 生成会议纪要（异步任务，202；走 TaskPort 建任务） */
    TaskAcceptedVO generateMinutes(String meetingId, GenerateMinutesRequest request);

    /** 10.8 查询当前纪要（未生成返回 status=NONE 的结构） */
    MinutesVO minutes(String meetingId);

    /** 10.9 编辑纪要（version 乐观锁） */
    MinutesVO updateMinutes(String meetingId, UpdateMinutesRequest request);

    /** 10.10 纪要版本记录 */
    PageResult<MinutesVersionVO> minuteVersions(String meetingId, PageQuery pageQuery);

    /** 10.11 分发纪要（两步确认，202；走 ConfirmationPort 创建 MINUTES_DISTRIBUTE 确认单） */
    ConfirmationRefVO distribute(String meetingId, DistributeMinutesRequest request);

    /** 删除会议当前纪要及其历史版本（纪要列表删除按钮） */
    void deleteMinutes(String meetingId);
}
