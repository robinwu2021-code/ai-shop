package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 散客登记与一次性认领（行业共用表，目前只有美业写）。版本：已登记为 1，已认领为 2。 */
@Getter
@Setter
@TableName("ind_guest_registration")
public class IndGuestRegistration extends BaseEntity {
    /** 状态取值（{@code status}）：只在这里写字面量。 */
    public static final String REGISTERED = "REGISTERED";
    public static final String CLAIMED = "CLAIMED";

    private String entityNo;
    private String storeNo;
    private String guestNo;
    /** 散客自报的称呼。 */
    private String displayName;
    /** 联系方式密文，不存明文。 */
    private String contactCipher;
    /** 认领令牌的摘要。 */
    private String claimTokenHash;
    private String status;
    private String actorNo;
    private String actorKind;
    private String claimedUserNo;
    private LocalDateTime claimedAt;
    private String claimActorNo;
    private String claimActorKind;
}
