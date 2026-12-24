package com.yushou.api.modules.meeting.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 10.6 校正发言人响应：{speakers, updatedSegments}。 */
@Data
public class SpeakerCorrectionVO {
    private List<TranscriptSpeakerVO> speakers = new ArrayList<>();
    /** 本次被纠正的片段数量 */
    private Integer updatedSegments = 0;
}
