package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 储值方案：{@code ent_template} 里 {@code kind=STORED_VALUE} 的行，只属于一家门店。建好后只能启停，不改内容。 */
@Getter
@Setter
@TableName("ent_template")
public class SvPlan extends BaseEntity {
    public static final String KIND = "STORED_VALUE";
    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";

    private String templateNo;
    private String versionNo;
    private String status;
    private LocalDateTime effectiveFrom;
    private String kind;
    private String entityNo;
    private String storeNo;
    /** 恒为空：有值的是储值活动的档位，不是门店方案 */
    private String activityNo;
    private String title;
    private String funder;
    private String currency;
    private String benefitMode;
    private Long benefitValue;
    /** 应收本金 */
    private Long paidAmountMinor;
    /** 赠金 */
    private Long bonusAmountMinor;
    private String reviewStatus;
    private String publishedBy;
    private LocalDateTime publishedAt;
}
