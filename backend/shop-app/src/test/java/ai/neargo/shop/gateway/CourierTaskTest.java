package ai.neargo.shop.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.mapper.CourierTaskMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.service.CourierTaskService.Scope;
import ai.neargo.shop.trade.service.DeliveryTaskCodes;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.impl.CourierTaskServiceImpl;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CourierTaskTest {
    private static CourierTaskServiceImpl service(CourierTaskMapper mapper, MerchantOrderService orders) {
        return new CourierTaskServiceImpl(mapper, mock(StatusCasMapper.class), orders, mock(StoreStaffPort.class),
                mock(MerchantQueryPort.class));
    }

    @Test
    void missingAssignmentScopeFailsBeforeQuery() {
        var mapper = mock(CourierTaskMapper.class);
        var service = service(mapper, mock(MerchantOrderService.class));
        assertThrows(BizException.class, () -> service.tasks("E", "S", " "));
        assertThrows(BizException.class, () -> service.complete(null, "S", "A", "O"));
        assertThrows(BizException.class, () -> service.complete("E", null, "A", "O"));
        verifyNoInteractions(mapper);
    }

    @Test
    void onlyLockedCurrentAssignmentCanCompleteOnce() {
        var mapper = mock(CourierTaskMapper.class);
        var orders = mock(MerchantOrderService.class);
        var service = service(mapper, orders);
        when(mapper.lockAssigned("E", "S", "A", "O")).thenReturn(1L, (Long) null);
        when(mapper.finish(1L, "E", "S", "A")).thenReturn(1);
        assertThrows(BizException.class, () -> service.complete("E", "S", "B", "O"));
        assertThrows(BizException.class, () -> service.complete("E", "S2", "A", "O"));
        verifyNoInteractions(orders);
        service.complete("E", "S", "A", "O");
        assertThrows(BizException.class, () -> service.complete("E", "S", "A", "O"));
        verify(orders, times(1)).delivered("E", "S", "O");
    }

    /** 地址电话跟着「看订单」的权限走：有的人给，与订单详情一样；只有本人配送任务权限的不给，也不去查 */
    @Test
    void theAddressIsForThoseWhoMayOpenTheOrder() {
        var mapper = mock(CourierTaskMapper.class);
        var orders = mock(MerchantOrderService.class);
        var service = service(mapper, orders);
        var receiver = new OrderVO.Receiver("王先生", "13800001234", "文三路 100 号");
        when(mapper.assigned("E", "S", "A")).thenReturn(List.of(new CourierTaskMapper.OwnRow("O", "PENDING")));
        when(mapper.page("E", "S", null, null, 20, 0)).thenReturn(List.of(new CourierTaskMapper.TaskRow("T", "O",
                DeliveryTaskCodes.RIDER_PREFIX + "A", "PENDING", "B", null, null)));
        when(orders.receivers("E", "S", List.of("O"))).thenReturn(Map.of("O", receiver));
        try {
            BizContext.set(staff(BizPerms.DELIVERY_SELF));
            assertNull(service.tasks("E", "S", "A").getFirst().receiver());
            BizContext.set(staff(BizPerms.SHIP));
            assertNull(service.storeTasks(new Scope("E", "S", "B"), null, null, 1, 20).records().getFirst().receiver());
            verifyNoInteractions(orders);

            BizContext.set(staff(BizPerms.DELIVERY_SELF, BizPerms.SHIP, BizPerms.ORDER_VIEW));
            assertEquals(receiver, service.tasks("E", "S", "A").getFirst().receiver());
            assertEquals(receiver,
                    service.storeTasks(new Scope("E", "S", "B"), null, null, 1, 20).records().getFirst().receiver());
        } finally {
            BizContext.clear();
        }
    }

    private static BizContext staff(String... perms) {
        return new BizContext("E", Set.of(), Set.of(), Set.of("S"), "S", false, Map.of("S", Set.of()),
                Map.of("S", Set.of(perms)), Set.of());
    }
}
