package com.yushou.api.modules.meeting.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yushou.api.modules.meeting.vo.MinuteActionItemVO;
import com.yushou.api.modules.meeting.vo.MinuteResolutionVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 10.9 编辑纪要请求体：PUT /api/meetings/{meetingId}/minutes。
 *
 * <p>字段均可不传（未传不变）；显式传 {@code null} 表示清空（summary → ""，列表 → []）；
 * {@code actionItems} 为完整覆盖语义（须整组回传）；
 * {@code ownerPending}/{@code duePending} 仍为 true 时不可将 {@code confirmed} 置 true（业务校验 A0402）。</p>
 *
 * <p>为区分“未传”与“显式 null”，每个可编辑字段带一个 presence 标记：
 * Jackson 仅在 JSON 中出现该字段时调用 setter（缺省不调用），因此 setter 中置标记即可。</p>
 */
@Data
public class UpdateMinutesRequest {

    /** 读取时的纪要版本，乐观锁必填 */
    @NotNull
    private Integer version;

    @JsonIgnore
    private boolean summarySet;
    private String summary;

    @JsonIgnore
    private boolean keyPointsSet;
    private List<String> keyPoints;

    @JsonIgnore
    private boolean resolutionsSet;
    @Valid
    private List<MinuteResolutionVO> resolutions;

    @JsonIgnore
    private boolean actionItemsSet;
    @Valid
    private List<MinuteActionItemVO> actionItems;

    public void setSummary(String summary) {
        this.summary = summary;
        this.summarySet = true;
    }

    public void setKeyPoints(List<String> keyPoints) {
        this.keyPoints = keyPoints;
        this.keyPointsSet = true;
    }

    public void setResolutions(List<MinuteResolutionVO> resolutions) {
        this.resolutions = resolutions;
        this.resolutionsSet = true;
    }

    public void setActionItems(List<MinuteActionItemVO> actionItems) {
        this.actionItems = actionItems;
        this.actionItemsSet = true;
    }
}
