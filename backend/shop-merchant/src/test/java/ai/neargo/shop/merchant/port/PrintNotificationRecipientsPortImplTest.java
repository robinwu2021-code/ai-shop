package ai.neargo.shop.merchant.port;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.print.api.PrintScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 按角色码找人，不自己多加：要不要算上餐饮店长由 PrintNotifyBridge 按「印好了」「出错了」分别给。 */
class PrintNotificationRecipientsPortImplTest {
    private final MchAccountMapper accounts = mock(MchAccountMapper.class);
    private final BizIdentityResolver identities = mock(BizIdentityResolver.class);
    private final List<MchAccount> rows = new ArrayList<>();

    private void staff(String no, String role, String... perms) {
        var row = new MchAccount();
        row.setMchAccountNo(no);
        row.setIsOwner(false);
        rows.add(row);
        when(identities.resolve(no, "S")).thenReturn(new BizContext("E", Set.of(), Set.of(), Set.of("S"), "S", false,
                Map.of("S", Set.of(role)), Map.of("S", Set.of(perms)), Set.of()));
    }

    @Test
    void onlyTheRolesThatWereAskedFor() {
        staff("M", "MANAGER", "biz:print:read");
        staff("FM", "SYS_FNB_MANAGER", "biz:print:read");
        staff("C", "CLERK", "biz:print:read");
        staff("FC", "SYS_FNB_CASHIER", "biz:print:read");
        staff("FW", "SYS_FNB_WAITER", "biz:order:view");
        when(accounts.selectList(any())).thenReturn(rows);
        var port = new PrintNotificationRecipientsPortImpl(accounts, identities);
        var scope = new PrintScope("MAIN", "E", "S");
        assertEquals(List.of("M"), port.recipients(scope, Set.of("STORE_MANAGER")));
        assertEquals(List.of("M", "FM", "FC"),
                port.recipients(scope, Set.of("STORE_MANAGER", "SYS_FNB_MANAGER", "SYS_FNB_CASHIER")));
    }
}
