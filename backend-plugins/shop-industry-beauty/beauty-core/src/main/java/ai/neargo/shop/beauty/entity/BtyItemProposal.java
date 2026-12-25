package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 待确认的加项；时刻都是 UTC（TDD-美业顾客自助付款与加项确认 §2.6）。 */
@Getter
@Setter
@TableName("bty_item_proposal")
public class BtyItemProposal extends BaseEntity {
    public static final String PENDING = "PENDING";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String DECLINED = "DECLINED";
    public static final String EXPIRED = "EXPIRED";
    public static final String WITHDRAWN = "WITHDRAWN";
    /** 顾客本人处理的。 */
    public static final String CUSTOMER = "CUSTOMER";
    /** 店员处理的。 */
    public static final String STAFF = "STAFF";

    private String entityNo;
    private String storeNo;
    private String proposalNo;
    private String workOrderNo;
    private String appointmentNo;
    private String skuNo;
    private String goodsNo;
    /** 店员填的，没指定为空；后两项同。 */
    private String personnelNo;
    private String requestedPersonnelNo;
    private LocalDateTime startAt;
    /** 顾客看到的价格与时间。 */
    private Long priceMinor;
    private String currency;
    private Integer addedMinutes;
    private LocalDateTime plannedEndAt;
    private String status;
    /** 等确认时是服务单号，其余为空。 */
    private String openKey;
    private LocalDateTime expiresAt;
    private String decidedKind;
    private String decidedBy;
    private LocalDateTime decidedAt;
    private String confirmReason;
    private String confirmNote;
    private String requestKeyHash;
    private String requestHash;
}
