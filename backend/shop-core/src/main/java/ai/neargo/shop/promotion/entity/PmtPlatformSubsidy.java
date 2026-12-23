package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 平台补贴明细：平台在一单里出了多少，要随结算单补给商家（会员营销库，TDD-平台补贴随结算单补给商家）。
 *
 * <p>只增不改金额：退款另记一行负数，已送去结算的那行不动。时间一律 UTC。
 */
@Getter
@Setter
@TableName("pmt_platform_subsidy")
public class PmtPlatformSubsidy extends BaseEntity {

    /** 应补：付清时平台出的那份 */
    public static final String ACCRUAL = "ACCRUAL";
    /** 冲回：退款或取消，金额为负 */
    public static final String REVERSAL = "REVERSAL";

    public static final String SOURCE_ACTIVITY = "ACTIVITY";
    public static final String SOURCE_COUPON = "COUPON";

    /** 待送支付服务 */
    public static final String PENDING = "PENDING";
    /** 支付服务已收下 */
    public static final String SENT = "SENT";
    /** 线下收款，不随结算单，留给人处理 */
    public static final String HELD = "HELD";

    private String entryNo;
    private String entryKind;
    private String storeOrderNo;
    private String payGroupNo;
    private String entityNo;
    private String storeNo;
    private String sourceType;
    /** 活动号；平台券为空串，这样唯一键才管得住 */
    private String sourceNo;
    /** 同一单同一来源的第几行，0 是应补 */
    private Integer seqNo;
    private String title;
    private String refundNo;
    private Long subsidyAmount;
    private String currency;
    private LocalDateTime occurredAt;
    private String status;
    private LocalDateTime sentAt;
}
