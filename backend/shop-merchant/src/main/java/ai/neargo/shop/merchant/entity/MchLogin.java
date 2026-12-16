package ai.neargo.shop.merchant.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 商家登录人（TDD-商家端独立登录与员工帐号）：能登录商家端的人，与会员帐号 {@code usr_account} 无关。
 *
 * <p>{@link #scopeEntityNo} 为空是全局登录人（老板，可拥有多个主体）；非空是只属于该主体的员工登录人 ——
 * 同一个人在三家店工作就是三个登录人，密码互不影响（F2）。成员关系与角色不在这里，见 {@link MchAccount#getLoginNo()}。
 */
@Getter
@Setter
@TableName("mch_login")
public class MchLogin extends BaseEntity {
    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";
    public static final String ORIGIN_SIGNUP = "SIGNUP";
    public static final String ORIGIN_STAFF = "STAFF";
    public static final String ORIGIN_MIGRATED = "MIGRATED";
    public static final String ORIGIN_TRANSFER = "TRANSFER";

    private String loginNo;
    private String scopeEntityNo;
    private String displayName;
    private String status;
    private Integer pwdChangeRequired;
    private LocalDateTime tempPwdExpiresAt;
    private String pwdSetBy;
    private LocalDateTime pwdChangedAt;
    private LocalDateTime lastLoginAt;
    private String origin;
    /** 帐号地区（老板）：开首店时决定经营市场；员工为空 */
    private String market;
    private String migratedFromUserNo;

    public boolean global() { return scopeEntityNo == null; }

    public boolean usable() { return ACTIVE.equals(status); }

    public boolean mustChangePassword() { return Integer.valueOf(1).equals(pwdChangeRequired); }
}
