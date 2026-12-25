package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.MaskScope;
import ai.neargo.shop.common.Masks;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class PasswordTargetTest {
    @Test
    void lookupIsStoreScopedAndDoesNotReturnContactOrManagerAccounts() {
        var accounts = mock(MchAccountMapper.class);
        var grants = mock(StoreRoleGrants.class);
        var logins = mock(MerchantLoginService.class);
        var service = new MerchantStaffServiceImpl(accounts, null, null, grants, null, null, null, null);
        service.setLogins(logins);
        var a = new MchAccount();
        a.setMchAccountNo("A");
        a.setLoginNo("L");
        a.setDisplayName("王小明");
        a.setEmployeeCode("1007");
        a.setStatus(MchAccount.ACTIVE);
        var login = new MchLogin();
        login.setScopeEntityNo("E");
        when(accounts.selectList(any())).thenReturn(List.of(a));
        when(logins.byNo("L")).thenReturn(Optional.of(login));
        when(logins.view("L")).thenReturn(new MerchantLoginService.View("L","ACTIVE",null,false,null,false,true,false));
        var clerk = new StoreRoleGrants.StoreRole("A","S","CLERK");
        when(grants.ofAccounts(List.of("A"))).thenReturn(List.of(clerk));
        assertEquals("王小明", service.passwordTarget("E", "S", "M", "1007").maskedName());
        Masks.install(EnumSet.allOf(MaskScope.class));
        try {
            assertEquals("王**", service.passwordTarget("E", "S", "M", "1007").maskedName());
        } finally {
            Masks.install(Masks.defaults());
        }
        assertThrows(BizException.class, () -> service.passwordTarget("E", "S", "A", "1007"));
        assertThrows(BizException.class, () -> service.passwordTarget("E", "S2", "M", "1007"));
        assertThrows(BizException.class, () -> service.passwordTarget("E", "S", "M", "1008"));
        a.setIsOwner(true);
        assertThrows(BizException.class, () -> service.passwordTarget("E", "S", "M", "1007"));
        a.setIsOwner(false);
        a.setStatus("DISABLED");
        assertThrows(BizException.class, () -> service.passwordTarget("E", "S", "M", "1007"));
        a.setStatus(MchAccount.ACTIVE);
        a.setEntityNo("E");
        var localManager = new StoreRoleGrants.StoreRole("A","S","R123");
        when(grants.ofAccounts(List.of("A"))).thenReturn(List.of(localManager));
        when(grants.hasManagerOrigin("E", List.of("R123"))).thenReturn(true);
        assertThrows(BizException.class, () -> service.passwordTarget("E", "S", "M", "1007"));
        when(grants.ofAccounts(List.of("A"))).thenReturn(List.of(clerk, new StoreRoleGrants.StoreRole("A","S2","MANAGER")));
        assertThrows(BizException.class, () -> service.passwordTarget("E", "S", "M", "1007"));
        when(grants.ofAccounts(List.of("A"))).thenReturn(List.of(clerk));
        when(logins.view("L")).thenReturn(new MerchantLoginService.View("L","ACTIVE","123",true,null,false,true,false));
        assertThrows(BizException.class, () -> service.passwordTarget("E", "S", "M", "1007"));
    }
}
