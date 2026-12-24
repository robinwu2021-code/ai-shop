package ai.neargo.shop.merchant.port;

import ai.neargo.shop.spi.printing.*;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.*;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.print.api.*;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class PrintNotificationRecipientsPortImpl implements PrintNotificationRecipientsPort {
    /** 策略里的「店长」「店员」对应哪些角色；餐饮的店长、收银员是平台模板角色，码不同（TDD-餐饮角色权限与待授权入桌）。 */
    private static final Map<String, Set<String>> ROLES = Map.of(
            "STORE_MANAGER", Set.of("MANAGER", "SYS_FNB_MANAGER"),
            "MANAGER", Set.of("MANAGER", "SYS_FNB_MANAGER"),
            "CLERK", Set.of("CLERK", "SYS_FNB_CASHIER"));

    private final MchAccountMapper accounts;
    private final BizIdentityResolver identities;

    public PrintNotificationRecipientsPortImpl(MchAccountMapper a, BizIdentityResolver i) {
        accounts = a;
        identities = i;
    }

    public List<String> recipients(PrintScope scope, Set<String> roleKeys) {
        return DataScopeContext.executeWithoutScope(
                () -> {
                    var active =
                            accounts.selectList(
                                    Wrappers.<MchAccount>lambdaQuery()
                                            .eq(MchAccount::getTenantNo, scope.tenantNo())
                                            .eq(MchAccount::getEntityNo, scope.entityNo())
                                            .eq(MchAccount::getStatus, MchAccount.ACTIVE)
                                            .last("LIMIT 501"));
                    if (active.size() > 500) throw new PrintFailure("print.recipientLimit");
                    var roles = new HashSet<String>();
                    for (var role : roleKeys)
                        roles.addAll(ROLES.getOrDefault(role, Set.of(role)));
                    var receivers = new LinkedHashSet<String>();
                    for (var a : active) {
                        // 收件人与会话主体号一致：老板是商家登录人号，员工是成员号
                        String receiver = Boolean.TRUE.equals(a.getIsOwner()) && a.getLoginNo() != null
                                ? a.getLoginNo() : a.getMchAccountNo();
                        var context = identities.resolve(receiver, scope.storeNo());
                        if (context == null
                                || !scope.entityNo().equals(context.merchantNo())
                                || !context.storeNos().contains(scope.storeNo())) continue;
                        var store = context.withStore(scope.storeNo());
                        if (store.can("biz:print:read")
                                && (store.owner()
                                        || store.staffRoles().stream().anyMatch(roles::contains)))
                            receivers.add(receiver);
                    }
                    return List.copyOf(receivers);
                });
    }
}
