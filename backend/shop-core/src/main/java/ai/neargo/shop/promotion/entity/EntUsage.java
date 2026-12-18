package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 使用记录：用了哪张券、抵了多少；退回另记一行，原行标已回补（会员营销库）。时间列一律 UTC。 */
@Getter
@Setter
@TableName("ent_usage")
public class EntUsage extends BaseEntity {
    public static final String USE = "USE";
    public static final String REVERSAL = "REVERSAL";
    public static final String ENTITLEMENT = "ENTITLEMENT";
    public static final String STANDARD = "STANDARD";
    public static final String COMMITTED = "COMMITTED";
    public static final String REVERTED = "REVERTED";

    private String usageNo;
    private String usageType;
    private String promoType;
    private String instanceNo;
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
    private String operatorNo;
    private String status;
    private LocalDateTime occurredAt;
    private LocalDateTime revertedAt;
    private String protocol;
}
