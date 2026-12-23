package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/** 储值冻结明细：一笔付款在每一批里冻结多少。 */
@Getter
@Setter
@TableName("sv_hold_allocation")
public class SvHoldAllocation extends BaseEntity {
    private String operationNo;
    private String lotNo;
    private Long principalAmount;
    private Long bonusAmount;
}
