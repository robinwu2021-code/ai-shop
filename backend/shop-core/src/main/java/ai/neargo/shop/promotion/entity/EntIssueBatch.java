package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 一次批量发放（会员营销库）。领券中心自领不记批次。时间列一律 UTC。 */
@Getter
@Setter
@TableName("ent_issue_batch")
public class EntIssueBatch extends BaseEntity {
    public static final String COMPLETED = "COMPLETED";
    /** 平台发给指定的一个人；商家按人群发的是 {@code PmtCoupon.ISSUE_TARGETED} */
    public static final String SINGLE_USER = "SINGLE_USER";

    @TableField(exist = false)
    private String documentNo;

    private String batchNo;
    private String entityNo;
    private String templateVersionNo;
    private String issueMode;
    private String activityRef;
    private String segmentNo;
    private String audienceFactRef;
    private String audienceSnapshot;
    private Integer plannedCount;
    private Integer issuedCount;
    private Integer skippedCount;
    private Integer failedCount;
    private Integer pendingCount;
    private String skipReasons;
    private String currency;
    private Long maxExposureAmount;
    private String status;
    private String operatorNo;
    private LocalDateTime issuedAt;
}
