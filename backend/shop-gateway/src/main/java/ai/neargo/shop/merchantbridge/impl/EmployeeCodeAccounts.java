package ai.neargo.shop.merchantbridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

/**
 * 按员工编号找人（19 号方案 §4.2 第 4 步、§4.4）：门店代码登录与店长授权共用，两处对「这个编号背后是谁」必须同一口径。
 */
@Component
public class EmployeeCodeAccounts {

    private final MchAccountMapper accounts;

    public EmployeeCodeAccounts(MchAccountMapper accounts) {
        this.accounts = accounts;
    }

    /** 主体内按编号找在职帐号，老板（1001）也在内 */
    public MchAccount find(String entityNo, String code, boolean lock) {
        return DataScopeContext.executeWithoutScope(() -> accounts.selectOne(Wrappers.<MchAccount>lambdaQuery()
                .eq(MchAccount::getEntityNo, entityNo).eq(MchAccount::getEmployeeCode, code)
                .eq(MchAccount::getStatus, MchAccount.ACTIVE)
                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1")));
    }

    /**
     * 这个帐号背后的登录人（mch_login.login_no，TDD-商家端独立登录与员工帐号）：老板是全局登录人，员工是本主体登录人。
     * 迁移前的旧行没有登录人时为空 —— 还不能用密码登录。
     */
    public String personOf(MchAccount row) {
        return row.getLoginNo();
    }
}
