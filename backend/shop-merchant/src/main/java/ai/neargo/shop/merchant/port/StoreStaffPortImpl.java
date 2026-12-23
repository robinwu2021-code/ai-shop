package ai.neargo.shop.merchant.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.springframework.stereotype.Component;

/** {@link StoreStaffPort}：逐个在职帐号走登录时同一套身份解析，算出来的权限与他自己登录进来的一致。 */
@Component
public class StoreStaffPortImpl implements StoreStaffPort {

    private final MchAccountMapper accounts;
    private final BizIdentityResolver identities;

    public StoreStaffPortImpl(MchAccountMapper accounts, BizIdentityResolver identities) {
        this.accounts = accounts;
        this.identities = identities;
    }

    @Override
    public List<StoreStaff> staffWith(String merchantNo, String storeNo, String permCode) {
        return DataScopeContext.executeWithoutScope(() -> accounts.selectList(Wrappers.<MchAccount>lambdaQuery()
                        .eq(MchAccount::getEntityNo, merchantNo)
                        .eq(MchAccount::getStatus, MchAccount.ACTIVE)
                        .orderByAsc(MchAccount::getId)).stream()
                .filter(account -> can(account, merchantNo, storeNo, permCode))
                .map(account -> new StoreStaff(account.getMchAccountNo(), account.getDisplayName())).toList());
    }

    private boolean can(MchAccount account, String merchantNo, String storeNo, String permCode) {
        boolean owner = Boolean.TRUE.equals(account.getIsOwner());
        String principal = owner ? account.getLoginNo() : account.getMchAccountNo();
        if (principal == null || principal.isBlank()) return false;
        // 严格解析：门店不在他名下就是空身份，不会退回他的默认店
        BizContext context = identities.resolveStrict(owner ? LoginUser.merchantByUser(principal, null)
                : LoginUser.merchant(principal, null), storeNo);
        return merchantNo.equals(context.merchantNo()) && context.can(permCode);
    }
}
