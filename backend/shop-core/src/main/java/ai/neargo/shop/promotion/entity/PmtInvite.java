package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 裂变邀请台账（会员营销库，原 {@code mkt_fission_invite}，TDD-会员营销库收敛 P6-F）。
 * <b>「邀了多少、成了多少」的唯一真源</b>：活动上不存计数，列表现算。
 *
 * <p>唯一键 {@code (tenant_no, activity_no, invitee_user_no)} 就是发奖幂等锁：
 * 同一个人同时点两下邀请链接，只有一行能落下。
 */
@Getter
@Setter
@TableName("pmt_invite")
public class PmtInvite extends BaseEntity {

    /** 已邀请：落了行，奖励还没发出（发奖失败时看 {@link #rewardError}） */
    public static final String INVITED = "INVITED";
    /** 已达成：被邀请人有了首单（预留；现行发奖在注册时，不等首单） */
    public static final String QUALIFIED = "QUALIFIED";
    /** 已发奖励 */
    public static final String REWARDED = "REWARDED";
    /** 无效：非新客等，照样落行让运营看得见，但不发奖 */
    public static final String INVALID = "INVALID";

    /** 无效原因：设备或手机号后四位已出现过 */
    public static final String NOT_NEW_USER = "NOT_NEW_USER";

    private String inviteNo;
    /** 裂变活动号（{@code pmt_activity.activity_no}） */
    private String activityNo;
    private Integer activityVersionNo;
    private String inviterUserNo;
    private String inviteeUserNo;
    private String storeNo;
    private String status;
    /** 被邀请人首单，下单那一刻回填 = 转化 */
    private String qualifyOrderNo;
    private LocalDateTime qualifiedAt;
    private String rewardType;
    /** 发出的奖励：当前是旧券模板号 */
    private String rewardRef;
    private LocalDateTime rewardedAt;
    private String invalidReason;
    /** 被邀请人设备号，新客因子 DEVICE */
    private String deviceId;
    /** 手机号后四位，新客因子 PHONE。<b>完整号码不进来</b>（B12） */
    private String phoneTail;
    private Integer isNewUser;
    /** 发奖失败原因（券停用、预算耗尽）。发奖失败不打断注册 */
    private String rewardError;
}
