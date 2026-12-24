package ai.neargo.shop.trade.order.refund.service.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.trade.order.mapper.RefundObligationMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class RefundCouponScopeServiceImplTest {
    private final RefundObligationMapper obligations = mock(RefundObligationMapper.class);
    private final StoreOrderMapper children = mock(StoreOrderMapper.class);

    /** 正式库没有券范围这张表：开关关着时，下单不能碰它 */
    @Test
    void placementWritesNoScopeWhileRefundClosureIsOff() {
        service(false).freeze("P1", null, null);
        verifyNoInteractions(obligations, children);
    }

    @Test
    void placementFreezesTheScopeOnceRefundClosureIsOn() {
        when(children.selectList(any())).thenReturn(List.of());
        when(obligations.freezeScope(anyString(), any(), anyString(), anyString())).thenReturn(1);
        service(true).freeze("P1", null, null);
        verify(obligations).freezeScope(eq("P1"), isNull(), anyString(), anyString());
    }

    private RefundCouponScopeServiceImpl service(boolean closureEnabled) {
        return new RefundCouponScopeServiceImpl(obligations, children, new ObjectMapper(), closureEnabled);
    }
}
