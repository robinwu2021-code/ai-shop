package ai.neargo.shop.merchantbridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.user.IdentityType;
import ai.neargo.shop.user.entity.UsrIdentity;
import ai.neargo.shop.user.mapper.UserMappers.IdentityMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

/**
 * 按员工编号找人（19 号方案 §4.2 第 4 步、§4.4）：门店代码登录与店长授权共用，两处对「这个编号背后是谁」必须同一口径。
 */
@Component
public class EmployeeCodeAccounts {

    private final MchAccountMapper accounts;
    private final IdentityMapper credentials;

    public EmployeeCodeAccounts(MchAccountMapper accounts, IdentityMapper credentials) {
        this.accounts = accounts;
        this.credentials = credentials;
    }

    /** 主体内按编号找在职帐号，老板（1001）也在内 */
    public MchAccount find(String entityNo, String code, boolean lock) {
        return DataScopeContext.executeWithoutScope(() -> accounts.selectOne(Wrappers.<MchAccount>lambdaQuery()
                .eq(MchAccount::getEntityNo, entityNo).eq(MchAccount::getEmployeeCode, code)
                .eq(MchAccount::getStatus, MchAccount.ACTIVE)
                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1")));
    }

    /**
     * 这个帐号背后的人（usr_account）：老板是 user_no；员工是 login_user_no。手机号员工从没用 Email 登录过时
     * login_user_no 为空，按登录手机号的凭证找人（与员工号登录的 matchesEmployeeCredential 同一口径）。
     * Email 员工没绑过人、或手机号还没注册：为空 —— 还不能用密码登录。
     */
    public String personOf(MchAccount row) {
        if (Boolean.TRUE.equals(row.getIsOwner())) return row.getUserNo();
        if (row.getLoginUserNo() != null) return row.getLoginUserNo();
        if (row.getLoginEmail() != null || row.getLoginPhone() == null) return null;
        UsrIdentity phone = DataScopeContext.executeWithoutScope(() -> credentials.selectOne(
                Wrappers.<UsrIdentity>lambdaQuery().eq(UsrIdentity::getIdentityType, IdentityType.PHONE)
                        .eq(UsrIdentity::getIdentityValue, row.getLoginPhone()).last("LIMIT 1")));
        return phone == null ? null : phone.getUserNo();
    }
}
