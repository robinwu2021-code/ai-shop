package ai.neargo.shop.trade;

import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.entity.*;
import ai.neargo.shop.trade.order.mapper.*;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.impl.MerchantOrderServiceImpl;
import ai.neargo.shop.spi.user.UserQueryPort;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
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
        sub.setPayState("REFUNDED");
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
                        java.time.LocalDateTime.of(2026, 12, 13, 13, 39), null, null, "REFUND", null, null)));
        var beans = new org.springframework.beans.factory.support.DefaultListableBeanFactory();
        service.setStoreSaleDetail(new ai.neargo.shop.trade.service.impl.StoreSaleDetail(journal,
                beans.getBeanProvider(ai.neargo.shop.spi.invoice.InvoicePort.class)));
        service.setStoreSaleDiscounts(mock(ai.neargo.shop.trade.service.impl.StoreSaleDiscounts.class));
        var detail = service.full("E1", "S1", "OS1");
        assertEquals("OS1", detail.order().orderNo());
        assertEquals("REFUNDED", detail.payState());
        assertEquals("REFUND_SUCCEEDED", detail.operations().getFirst().event());
        verify(orders, never()).returnedOf(sub);
        verifyNoInteractions(logs, requests);
    }

    /** 商家逐行看得到已退几件、已退多少；没退过给 0。顾客端的行不给（TDD-Pocket只读数据补充 AC1） */
    @Test
    void everyLineSaysHowMuchOfItWasRefunded() {
        var sub = new OrdSubOrder();
        sub.setStoreOrderNo("OS1");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setStatus(OrdSubOrder.COMPLETED);
        var subs = mock(StoreOrderMapper.class);
        when(subs.selectOne(any())).thenReturn(sub);
        var partly = line(3);
        partly.setId(7L);
        partly.setRefundedQty(2);
        partly.setRefundedMinor(180L);
        var items = mock(OrderItemMapper.class);
        when(items.selectList(any())).thenReturn(List.of(partly, line(1)));
        var service = new MerchantOrderServiceImpl(subs, items, mock(PaymentMapper.class), mock(OrderService.class),
                mock(OrderStatusLogMapper.class), mock(UserQueryPort.class), null, null);

        assertThat(service.detail("E1", "S1", "OS1").items())
                .extracting(OrderVO.ItemVO::refundedQty, OrderVO.ItemVO::refundedMinor)
                .containsExactly(tuple(2, 180L), tuple(0, 0L));
        // 售后的退货行按行号对回来
        assertThat(service.detail("E1", "S1", "OS1").items().getFirst().itemId()).isEqualTo(7);
        var shopper = new OrderVO.ItemVO("G1", "E1", "K1", "茶", null, null, 90, 3, 270, "GOODS", false);
        assertThat(JsonMapper.builder().build().writeValueAsString(shopper)).doesNotContain("refunded", "itemId");
    }

    private static OrdItem line(int qty) {
        var item = new OrdItem();
        item.setQty(qty);
        return item;
    }
}
