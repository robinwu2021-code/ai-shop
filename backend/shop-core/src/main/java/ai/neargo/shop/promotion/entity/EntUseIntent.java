package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 一次用券：先占住，订单成了再算用掉，没成就放开（会员营销库）。时间列一律 UTC。 */
@Getter
@Setter
@TableName("ent_use_intent")
public class EntUseIntent extends BaseEntity {
    public static final String USE = "USE";
    public static final String ORDER = "ORDER";
    public static final String HELD = "HELD";
    public static final String COMMITTED = "COMMITTED";
    public static final String RELEASED = "RELEASED";

    private String operationNo;
    private String intentType;
    private String sourceType;
    private String sourceNo;
    private String userNo;
    private String entityNo;
    private String assetKind;
    private String instanceNo;
    private String periodKey;
    private Integer units;
    private String currency;
    private Long discountMinor;
    private Integer reversedUnits;
    private Long reversedDiscountMinor;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime committedAt;
    private String usageNo;
}
