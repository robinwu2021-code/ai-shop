package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 储值付款的使用记录（{@code ent_usage}）。时间列一律 UTC。 */
@Getter
@Setter
@TableName("ent_usage")
public class SvUsage extends BaseEntity {
    public static final String USE = "USE";
    public static final String ENTITLEMENT = "ENTITLEMENT";
    public static final String COMMITTED = "COMMITTED";
    public static final String REVERTED = "REVERTED";
    public static final String STANDARD = "STANDARD";
    /** 资产类别 */
    public static final String STORED_VALUE = SvPlan.KIND;
    /** 使用方式：柜台付款 */
    public static final String POS_ORDER = "POS_ORDER";

    private String usageNo;
    private String usageType;
    private String promoType;
    private String instanceNo;
    private String operationNo;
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
