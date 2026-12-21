package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 一次发放：发给了谁、因为什么（会员营销库）。时间列一律 UTC。 */
@Getter
@Setter
@TableName("ent_grant")
public class EntGrant extends BaseEntity {
    public static final String ISSUE = "ISSUE";
    public static final String CLAIM = "CLAIM";
    public static final String BATCH = "BATCH";
    public static final String ACTIVITY = "ACTIVITY";
    public static final String COMMITTED = "COMMITTED";

    private String grantNo;
    private String grantType;
    private String batchNo;
    private String sourceType;
    private String sourceNo;
    private String templateVersionNo;
    private String activityNo;
    private String userNo;
    private String entityNo;
    private Integer quantity;
    private String currency;
    private String operatorNo;
    private String status;
    private LocalDateTime committedAt;
}
