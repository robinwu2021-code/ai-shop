package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 储值凭证：账户余额每变一次一张，也是店员和顾客看的流水。时间列一律 UTC。 */
@Getter
@Setter
@TableName("sv_voucher")
public class SvVoucher extends BaseEntity {
    public static final String RECHARGE = "RECHARGE";
    public static final String RECHARGE_REVERSE = "RECHARGE_REVERSE";
    public static final String CONSUME = "CONSUME";
    public static final String REFUND = "REFUND";
    /** 人档合并，余额转到另一个账户 */
    public static final String TRANSFER = "TRANSFER";

    private String voucherNo;
    private String accountNo;
    private Long accountSeq;
    private String bizType;
    private String bizNo;
    private String entityNo;
    private String storeNo;
    private String orderNo;
    private String originVoucherNo;
    private String title;
    private String operatorNo;
    private String currency;
    private Long principalDeltaAmount;
    private Long bonusDeltaAmount;
    private Long afterPrincipalAmount;
    private Long afterBonusAmount;
    private LocalDateTime occurredAt;
}
