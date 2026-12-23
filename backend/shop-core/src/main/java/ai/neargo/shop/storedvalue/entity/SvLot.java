package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 储值批次：每次充值到账一批，扣款从旧到新逐批用。时间列一律 UTC。 */
@Getter
@Setter
@TableName("sv_lot")
public class SvLot extends BaseEntity {
    private String lotNo;
    private String accountNo;
    private String rechargeNo;
    private String planNo;
    private Long originPrincipalAmount;
    private Long originBonusAmount;
    private Long principalAmount;
    private Long bonusAmount;
    private Long heldPrincipalAmount;
    private Long heldBonusAmount;
    private LocalDateTime creditedAt;

    /** 没冻结、没用过 */
    public boolean untouched() {
        return heldPrincipalAmount == 0 && heldBonusAmount == 0
                && principalAmount.equals(originPrincipalAmount) && bonusAmount.equals(originBonusAmount);
    }
}
