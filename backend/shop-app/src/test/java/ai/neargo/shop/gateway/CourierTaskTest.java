package ai.neargo.shop.gateway;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.CourierTaskMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.impl.CourierTaskServiceImpl;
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
}
