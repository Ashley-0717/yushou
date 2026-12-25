package com.yushou.api.modules.meeting.dto;

import com.yushou.api.modules.meeting.vo.MinuteActionItemVO;
import com.yushou.api.modules.meeting.vo.MinuteResolutionVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 10.9 编辑纪要请求体：PUT /api/meetings/{meetingId}/minutes。
 *
 * <p>未传字段不修改；actionItems 为完整覆盖语义（须整组回传）；
 * ownerPending/duePending 仍为 true 时不可将 confirmed 置 true（业务校验 A0402）。</p>
 */
@Data
public class UpdateMinutesRequest {

    /** 读取时的纪要版本，乐观锁必填 */
    @NotNull
    private Integer version;

    private String summary;

    private List<String> keyPoints;

    @Valid
    private List<MinuteResolutionVO> resolutions;

    @Valid
    private List<MinuteActionItemVO> actionItems;
}
