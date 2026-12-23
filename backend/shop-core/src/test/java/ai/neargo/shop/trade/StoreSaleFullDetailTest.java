package ai.neargo.shop.trade;

import ai.neargo.shop.trade.entity.*;
import ai.neargo.shop.trade.order.mapper.*;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.impl.MerchantOrderServiceImpl;
import ai.neargo.shop.spi.user.UserQueryPort;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class StoreSaleFullDetailTest {
    @Test void storeSaleMustNotReadLegacyLogOrInvoiceTables() {
        var subs = mock(StoreOrderMapper.class);
        var logs = mock(OrderStatusLogMapper.class);
        var requests = mock(InvoiceRequestMapper.class);
        var sub = new OrdSubOrder();
        sub.setStoreOrderNo("OS1");
        sub.setPayGroupNo("OD1");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setAdmissionKind("STORE_SALE");
        sub.setStatus("REFUNDED");
        when(subs.selectOne(any())).thenReturn(sub);
        var orders = mock(OrderService.class);
        var service = new MerchantOrderServiceImpl(subs, mock(OrderItemMapper.class),
                mock(PaymentMapper.class), orders, logs, mock(UserQueryPort.class), null, null);
        service.setInvoiceRequests(requests);
        service.setLineDelivery(mock(ai.neargo.shop.trade.delivery.OrderLineDelivery.class));
        service.setPaymentExceptions(mock(ai.neargo.shop.trade.service.PaymentExceptionNotices.class));
        var journal = mock(ai.neargo.shop.trade.mapper.OfflinePaymentMapper.class);
        sub.setTenantNo("MAIN");
        when(journal.storeSaleEvents("MAIN", "E1", "S1", "OS1")).thenReturn(java.util.List.of(
                new ai.neargo.shop.trade.mapper.OfflinePaymentMapper.SaleEvent("REFUND", -100,
                        java.time.LocalDateTime.of(2026, 12, 13, 13, 39), null, null, "REFUND", null)));
        var beans = new org.springframework.beans.factory.support.DefaultListableBeanFactory();
        service.setStoreSaleDetail(new ai.neargo.shop.trade.service.impl.StoreSaleDetail(journal,
                beans.getBeanProvider(ai.neargo.shop.spi.invoice.InvoicePort.class)));
        service.setStoreSaleDiscounts(mock(ai.neargo.shop.trade.service.impl.StoreSaleDiscounts.class));
        var detail = service.full("E1", "S1", "OS1");
        assertEquals("OS1", detail.order().orderNo());
        assertEquals("REFUND_SUCCEEDED", detail.operations().getFirst().event());
        verify(orders, never()).returnedOf(sub);
        verifyNoInteractions(logs, requests);
    }
}
