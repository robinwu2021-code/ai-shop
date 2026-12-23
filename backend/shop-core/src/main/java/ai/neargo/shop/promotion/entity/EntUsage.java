package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 使用记录：用了哪张券、哪个活动，减了多少；退回另记一行，原行标已回补（会员营销库）。时间列一律 UTC。 */
@Getter
@Setter
@TableName("ent_usage")
public class EntUsage extends BaseEntity {
    public static final String USE = "USE";
    public static final String REVERSAL = "REVERSAL";
    public static final String ENTITLEMENT = "ENTITLEMENT";
    public static final String ACTIVITY = "ACTIVITY";
    public static final String STANDARD = "STANDARD";
    public static final String COMMITTED = "COMMITTED";
    public static final String REVERTED = "REVERTED";
    /** 使用方式：柜台建单时用的活动 */
    public static final String POS_ORDER = "POS_ORDER";
    /**
     * 使用方式：限量或预算已满仍成交（并发下必然有的一点重叠）。订单已按算价时的金额落库，这一单照样减了钱，要留账；
     * 它没占名额，取消时也不退。
     */
    public static final String QUOTA_OVERRUN = "QUOTA_OVERRUN";

    private String usageNo;
    private String usageType;
    private String promoType;
    private String activityNo;
    private String activityVersionNo;
    private String instanceNo;
    /** 意图号；活动是占用台账的预留号（{@code pmt_reservation}） */
    private String operationNo;
    private String originUsageNo;
    private String userNo;
    private String entityNo;
    private String storeNo;
    private String assetKind;
    private String title;
    private String redeemMode;
    private Integer units;
    private Long amountMinor;
    private String currency;
    private String funder;
    private String sourceOrderNo;
    private String subOrderNo;
    private String operatorNo;
    private String status;
    private LocalDateTime occurredAt;
    private LocalDateTime revertedAt;
    private String protocol;
}
