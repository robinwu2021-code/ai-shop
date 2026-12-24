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
    public static final String PAID_CARD = "PAID_CARD";
    public static final String CLAIM = "CLAIM";
    public static final String BATCH = "BATCH";
    public static final String ACTIVITY = "ACTIVITY";
    /** 卖出去的卡：来源是订单 */
    public static final String ORDER = "ORDER";
    public static final String COMMITTED = "COMMITTED";
    /** 该发而没发出去，原因在 {@code reasonCode}；补发成了转 COMMITTED */
    public static final String EXCEPTION = "EXCEPTION";
    /** 没发出去，之后退款或取消了，不用再发 */
    public static final String ABORTED = "ABORTED";

    private String grantNo;
    private String grantType;
    private String batchNo;
    private String sourceType;
    private String sourceNo;
    private String sourceSnapshot;
    private String templateVersionNo;
    private String activityNo;
    private String userNo;
    private String entityNo;
    private String storeNo;
    private Integer quantity;
    private String currency;
    private String operatorNo;
    private String status;
    private LocalDateTime committedAt;
    private String reasonCode;
}
