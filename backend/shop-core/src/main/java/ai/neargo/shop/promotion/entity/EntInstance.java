package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 顾客手里的一张券（会员营销库）。规则看自己的 {@code ruleSnapshot}，模板之后怎么改都与它无关。时间列一律 UTC。 */
@Getter
@Setter
@TableName("ent_instance")
public class EntInstance extends BaseEntity {
    public static final String ACTIVE = "ACTIVE";
    public static final String EXHAUSTED = "EXHAUSTED";
    public static final String EXPIRED = "EXPIRED";
    public static final String REVOKED = "REVOKED";

    /** 到店券的券号 = 前缀 + 8 位核销码 */
    public static final String STORE_CODE_PREFIX = "SC";

    @TableField(exist = false)
    private String documentNo;

    private String instanceNo;
    private String templateVersionNo;
    private String grantNo;
    private Integer unitIndex;
    private String userNo;
    private String entityNo;
    private String kind;
    private String status;
    private Integer totalUnits;
    private Integer remainingUnits;
    private Integer reservedUnits;
    private String orderNo;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveUntil;
    private LocalDateTime activationAt;
    private LocalDateTime usedAt;
    private String ruleSnapshot;
    private Long assetSeq;

    /** 一次都没用过 */
    public boolean unused() {
        return remainingUnits.equals(totalUnits);
    }

    public boolean usableAt(LocalDateTime now) {
        return ACTIVE.equals(status) && remainingUnits > reservedUnits
                && !now.isBefore(effectiveFrom) && now.isBefore(effectiveUntil);
    }

    /** 券包里的状态：USED 用完 / EXPIRED 过期 / UNUSED 其余。过期按时刻算，不等任务来改状态 */
    public String walletStatus(LocalDateTime now) {
        if (EXHAUSTED.equals(status)) return "USED";
        return EXPIRED.equals(status) || !now.isBefore(effectiveUntil) ? "EXPIRED" : "UNUSED";
    }
}
