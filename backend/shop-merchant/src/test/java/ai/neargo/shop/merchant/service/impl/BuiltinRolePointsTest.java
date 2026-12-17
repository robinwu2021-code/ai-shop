package ai.neargo.shop.merchant.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.merchant.entity.MchRole;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchRoleMapper;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BuiltinRolePointsTest {
    @Test
    void editingManagerPreservesOnlyPreviouslyHeldFixedPoints() {
        var mapper = mock(MchRoleMapper.class);
        var role = new MchRole();
        role.setRoleCode("MANAGER");
        when(mapper.selectOne(any())).thenReturn(role);
        when(mapper.updateById(role)).thenReturn(1);
        var points = mock(RolePointStore.class);
        when(points.of("*", "MANAGER")).thenReturn(Set.of(BizPerms.STAFF_PWD_RESET, BizPerms.INVOICE_SETUP,
                BizPerms.GOODS));
        var service = new MerchantRoleServiceImpl(mapper, null, null, null, points);
        var result = service.updateBuiltinPoints("MANAGER", List.of(BizPerms.CASH_RECEIVE));
        var expected = Set.of(BizPerms.STAFF_PWD_RESET, BizPerms.INVOICE_SETUP, BizPerms.CASH_RECEIVE);
        assertEquals(expected, Set.copyOf(result.perms()));
        verify(points).replaceAfterRoleWrite("*", "MANAGER", expected);
        assertThrows(BizException.class, () -> service.updateBuiltinPoints("CLERK",
                List.of(BizPerms.CASH_RECEIVE, BizPerms.STAFF_PWD_RESET)));
        assertThrows(BizException.class, () -> service.updateBuiltinPoints("MANAGER", List.of(BizPerms.STORE_ADMIN)));
    }
}
