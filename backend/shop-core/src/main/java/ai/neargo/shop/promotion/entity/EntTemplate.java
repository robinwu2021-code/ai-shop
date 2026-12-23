package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 卡券模板的一版（会员营销库）。同一张券改一次多一行，{@code templateNo} 不变；发出的券按当时那一版执行。
 * 发行量、每人限领、预算在 {@code pmt_quota}，适用范围在 {@code pmt_activity_scope}。时间列一律 UTC。
 */
@Getter
@Setter
@TableName("ent_template")
public class EntTemplate extends BaseEntity {
    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";
    public static final String ORDER_COUPON = "ORDER_COUPON";
    public static final String STORE_EXCHANGE = "STORE_EXCHANGE";
    /** 次卡：当商品卖，付清后发给买家 */
    public static final String PAID_CARD = "PAID_CARD";
    /** 次卡的权益：服务次数 */
    public static final String SERVICE_UNITS = "SERVICE_UNITS";
    /** 次卡的发放方式：付费购买 */
    public static final String PAID_ORDER = "PAID_ORDER";
    /** 储值卡：储值活动的一个充值档位 */
    public static final String STORED_VALUE = "STORED_VALUE";

    @TableField(exist = false)
    private String documentNo;

    private String templateNo;
    private String versionNo;
    private String status;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    private Integer issuePaused;
    private String kind;
    private String entityNo;
    /** 储值卡：由哪场储值活动产生 */
    private String activityNo;
    /** 次卡：卖它的规格 */
    private String saleSkuNo;
    private String title;
    private String funder;
    private String currency;
    private String benefitMode;
    private Long benefitValue;
    private Long benefitCapMinor;
    private String benefitRef;
    private Long minAmountMinor;
    private Integer minQty;
    /** 储值卡：应实收本金、赠送金额 */
    private Long paidAmountMinor;
    private Long bonusAmountMinor;
    private String usageModel;
    private Integer totalUnits;
    private String validityMode;
    private LocalDateTime validFrom;
    private LocalDateTime validUntil;
    private Integer validDays;
    private String startBasis;
    private String periodBasis;
    private String marketZone;
    private String allowedIssueModes;
    private String redeemMode;
    private String policySnapshot;
    private String reviewStatus;
    private String publishedBy;
    private LocalDateTime publishedAt;
    private LocalDateTime archivedAt;

    /** 商家看到的券状态：停发记在单独一列，下架就是结束 */
    public String couponStatus() {
        if (DISABLED.equals(status)) return PmtCoupon.ENDED;
        return Integer.valueOf(1).equals(issuePaused) ? PmtCoupon.PAUSED : PmtCoupon.ACTIVE;
    }
}
