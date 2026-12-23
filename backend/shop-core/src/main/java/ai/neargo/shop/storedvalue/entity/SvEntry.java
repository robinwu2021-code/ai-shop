package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/** 储值凭证明细：一张凭证动了哪几批、各多少。 */
@Getter
@Setter
@TableName("sv_entry")
public class SvEntry extends BaseEntity {
    private String voucherNo;
    private String lotNo;
    private Long principalDeltaAmount;
    private Long bonusDeltaAmount;
}
