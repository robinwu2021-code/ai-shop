package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/** 顾客的过敏提醒，一位顾客在一个主体里一行；删除是删掉整行（TDD-美业过敏提醒）。 */
@Getter
@Setter
@TableName("bty_customer_allergy")
public class BtyCustomerAllergy extends BaseEntity {
    private String entityNo;
    /** {@code USER} 账号、{@code GUEST} 散客。 */
    private String identityKind;
    private String identityRef;
    /** 密文，不存明文。 */
    private String contentCipher;
}
