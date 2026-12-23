package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 卡券流水：每次增减一行，按 {@code assetSeq} 排序（会员营销库）。 */
@Getter
@Setter
@TableName("ent_ledger")
public class EntLedger extends BaseEntity {
    public static final String GRANT = "GRANT";
    public static final String HOLD = "HOLD";
    public static final String USE = "USE";
    public static final String RELEASE = "RELEASE";
    public static final String REVERSE = "REVERSE";
    public static final String REVOKE = "REVOKE";

    private String entryNo;
    private String instanceNo;
    private Long assetSeq;
    private String bizType;
    private String bizNo;
    private Integer unitsDelta;
    private Integer reservedDelta;
    private Integer afterUnits;
    private Integer afterReserved;
    private String originEntryNo;
    private LocalDateTime occurredAt;
}
