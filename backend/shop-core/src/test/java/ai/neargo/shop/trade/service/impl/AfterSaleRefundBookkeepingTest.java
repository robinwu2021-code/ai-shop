package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.CountingNumbers;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.aftersale.AfterSaleRefundSettlement;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.payment.OrderPaymentCodes;
import ai.neargo.shop.trade.service.StoreOrderSettlementService.OrderRefund;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** 同一笔退款落帐：店员退的由这里还库存、发退款事件；售后退的两样都归售后，这里只记钱并交给它收尾 */
class AfterSaleRefundBookkeepingTest {

    /** 单跑这个类时没有别的类替它建过实体的列缓存 */
    static {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), OrdItem.class);
    }

    private final OfflinePaymentMapper payments = mock(OfflinePaymentMapper.class);
    private final EventPublisher events = mock(EventPublisher.class);
    private final StockPort stock = mock(StockPort.class);
    private final AfterSaleRefundSettlement afterSales = mock(AfterSaleRefundSettlement.class);
    private final OrdSubOrder order = order();

    @Test
    void staffRefundRestoresStockAndPublishes() {
        refund(false);

        assertThat(published()).contains(OrderEvents.SubOrderRefunded.class, OrderEvents.StoreOrderRefunded.class);
        verify(stock).restoreSale(anyString(), eq("SO1"), any());
    }

    @Test
    void afterSaleRefundLeavesBothToTheAfterSale() {
        refund(true);

        assertThat(published()).contains(OrderEvents.SubOrderRefunded.class)
                .doesNotContain(OrderEvents.StoreOrderRefunded.class);
        verify(stock, never()).restoreSale(any(), any(), any());
        // 收尾会放开占位，是不是售后退的要先问
        var steps = inOrder(afterSales);
        steps.verify(afterSales).owns(order, "PR1");
        steps.verify(afterSales).settle(order);
    }

    private void refund(boolean byAfterSale) {
        when(afterSales.owns(order, "PR1")).thenReturn(byAfterSale);
        settlement().recordOrderRefund(new OrderRefund("SO1", OrderPaymentCodes.Source.ONLINE, null, "PAY1", "WX", "PR1",
                "R1", 2000, OrderPaymentCodes.RefundKind.REFUND, LocalDateTime.now(java.time.ZoneOffset.UTC), "M1"));
    }

    private List<Class<?>> published() {
        var event = ArgumentCaptor.forClass(DomainEvent.class);
        verify(events, atLeastOnce()).publish(event.capture());
        return event.getAllValues().stream().<Class<?>>map(Object::getClass).toList();
    }

    private StoreOrderSettlementServiceImpl settlement() {
        var orders = mock(TradeMappers.SubOrderMapper.class);
        when(orders.selectOne(any())).thenReturn(order);
        when(orders.update(any(), any())).thenReturn(1);
        when(payments.onlinePaid("SO1")).thenReturn(2000L);
        when(payments.orderRefunds("E1", "SO1")).thenReturn(List.of())
                .thenReturn(List.of(Map.of("amount_minor", 2000L, "kind", OrderPaymentCodes.RefundKind.REFUND)));
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var writer = mock(TradeStatusWriter.class);
        when(writer.order(any(), eq(OrderEvent.FULLY_REFUNDED), any(), any(), any(), any())).thenReturn(new Fired<>(
                OrderStatus.WAIT_FULFILL, OrderStatus.REFUNDED, OrderEvent.FULLY_REFUNDED, Actor.SYSTEM, List.of()));
        var item = new OrdItem();
        item.setId(7L);
        item.setSkuNo("SKU-A");
        item.setQty(2);
        item.setLineKind(OrdItem.LINE_SKU);
        var items = mock(TradeMappers.OrderItemMapper.class);
        when(items.selectList(any())).thenReturn(List.of(item));
        var service = new StoreOrderSettlementServiceImpl(mock(TradeMappers.OrderMapper.class), orders, payments, events,
                none(PaidCollectionPort.class), none(InvoicePort.class), transactions);
        service.setSequenceNumbers(new CountingNumbers());
        service.setStatusWriter(writer);
        service.setAfterSales(afterSales);
        ReflectionTestUtils.setField(service, "stock", stock);
        ReflectionTestUtils.setField(service, "itemLines", items);
        ReflectionTestUtils.setField(service, "posFacts", mock(PosActivitySaleMapper.class));
        ReflectionTestUtils.setField(service, "refundPlans", mock(StoreOrderRefundMapper.class));
        return service;
    }

    private static OrdSubOrder order() {
        var order = new OrdSubOrder();
        order.setId(1L);
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCaller(StoreOrderValues.Caller.RETAIL);
        order.setAdmissionKind(StoreOrderValues.Admission.LEGACY_FUNDED);
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.WAIT_FULFILL);
        order.setPayAmount(2000L);
        order.setRefundedMinor(0L);
        return order;
    }

    private static <T> ObjectProvider<T> none(Class<T> type) {
        return new StaticListableBeanFactory().getBeanProvider(type);
    }
}
