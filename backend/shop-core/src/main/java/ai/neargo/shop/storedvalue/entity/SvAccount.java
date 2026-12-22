package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 储值账户：一个人在一家店一个币种一行。余额含冻结部分。时间列一律 UTC。 */
@Getter
@Setter
@TableName("sv_account")
public class SvAccount extends BaseEntity {
    public static final String ACTIVE = "ACTIVE";
    public static final String FROZEN = "FROZEN";
    public static final String CHECK_OK = "OK";
    public static final String CHECK_MISMATCH = "MISMATCH";

    private String accountNo;
    /** 人档号（{@code usr_person.person_no}） */
    private String customerNo;
    private String entityNo;
    private String storeNo;
    private String currency;
    private String status;
    private Long principalAmount;
    private Long bonusAmount;
    private Long heldPrincipalAmount;
    private Long heldBonusAmount;
    private Long accountSeq;
    private LocalDateTime checkedAt;
    private String checkStatus;

    /** 余额，含冻结 */
    public long balance() {
        return principalAmount + bonusAmount;
    }

    /** 现在能付的 */
    public long available() {
        return balance() - heldPrincipalAmount - heldBonusAmount;
    }
}
