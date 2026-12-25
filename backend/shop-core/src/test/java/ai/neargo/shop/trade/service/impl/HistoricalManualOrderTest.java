package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.CountingNumbers;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.InvoiceDataFillMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.payment.OfflineReceipt;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** 旧柜台结帐留下的人工收款单（ADR-072，TDD-美业旧柜台单收尾与明细码词条）：不再新建，已有的能收款、取消、退款到结清 */
class HistoricalManualOrderTest {

    private static final Scope CLERK = new Scope("E1", "S1", "U1", false, false);

    private final OrderMapper orders = mock(OrderMapper.class);
    private final SubOrderMapper subOrders = mock(SubOrderMapper.class);
    private final OrderItemMapper items = mock(OrderItemMapper.class);
    private final OfflinePaymentMapper payments = mock(OfflinePaymentMapper.class);
    private final StockPort stock = mock(StockPort.class);
    private final EventPublisher events = mock(EventPublisher.class);
    private final TradeStatusWriter writer = mock(TradeStatusWriter.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final StoreOrderSettlementService collected = mock(StoreOrderSettlementService.class);
    private final OrdSubOrder order = historical("NONE");

    @BeforeEach
    void wire() {
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(subOrders.selectOne(any())).thenReturn(order);
        when(orders.update(any(), any())).thenReturn(1);
    }

    @Test
    void v4OrderTakesMoneyAndSettlesUnderItsPayGroup() {
        assertThat(StoreOrderGate.counter(order)).isTrue();
        when(payments.sumRecordedOfOrder("MAIN", "E1", "S1", "SO1", "TWD")).thenReturn(80000L);
        var context = ArgumentCaptor.forClass(OrderContext.class);
        when(writer.order(eq(order), eq(OrderEvent.PAY_CONFIRMED), eq(Actor.SYSTEM), any(), any(), context.capture()))
                .thenReturn(fired(OrderStatus.FULFILLING, OrderEvent.PAY_CONFIRMED, Actor.SYSTEM));

        settlement().afterOfflineRecorded(cash(80000L), null, Instant.now());

        assertThat(context.getValue().serviceClass()).as("进履约中，与其他已付旧单同一状态").isTrue();
        verify(stock).confirm("PG1");
        verify(stock, never()).confirm("SO1");
        var published = ArgumentCaptor.forClass(DomainEvent.class);
        verify(events, atLeastOnce()).publish(published.capture());
        assertThat(published.getAllValues()).as("不开票、不积分，只发门店订单已付").hasSize(1)
                .first().isInstanceOf(OrderEvents.StoreOrderPaid.class);
    }

    @Test
    void earlierOfflineOrderNeverTakesNewMoney() {
        assertThat(StoreOrderGate.counter(historical("OFFLINE"))).isFalse();
        when(subOrders.selectOne(any())).thenReturn(null);
        when(subOrders.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> settlement().afterOfflineRecorded(cash(80000L), null, Instant.now()))
                .as("现金记录随事务回滚").isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID));
    }

    @Test
    void refundOfAnOrderPaidAfterRetirementReturnsWhatWasLockedUnderThePayGroup() {
        var settlement = settlement();
        var goods = new OrdItem();
        goods.setId(1L);
        goods.setSkuNo("SKU-CREAM");
        goods.setQty(2);
        goods.setLineKind(OrdItem.LINE_SKU);
        goods.setCategoryType(GoodsTypes.NORMAL);
        when(items.selectList(any())).thenReturn(List.of(goods));

        ReflectionTestUtils.invokeMethod(settlement, "restoreStock", order);

        verify(stock).restoreSale("SRFSO1", "PG1", List.of(new StockPort.SkuQty("SKU-CREAM", 2, "S1")));
    }

    @Test
    void clerkCancelsAnUnpaidOrderOfEitherGenerationAndReleasesItsStock() {
        for (String stage : List.of("NONE", "OFFLINE")) {
            order.setPayStage(stage);
            order.setStatus(OrdSubOrder.WAIT_PAY);
            when(writer.order(eq(order), eq(OrderEvent.CANCEL), eq(Actor.MERCHANT), any(), any(), any()))
                    .thenAnswer(call -> {
                        order.setStatus(OrdSubOrder.CANCELLED);
                        return fired(OrderStatus.CANCELLED, OrderEvent.CANCEL, Actor.MERCHANT);
                    });

            assertThat(service().cancel(CLERK, "SO1", "改走新单").status()).isEqualTo(OrdSubOrder.CANCELLED);
        }
        verify(stock, org.mockito.Mockito.times(2)).release("PG1");
        @SuppressWarnings("unchecked") ArgumentCaptor<UpdateWrapper<OrdOrder>> group = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(orders, org.mockito.Mockito.times(2)).update(any(), group.capture());
        assertThat(group.getValue().getSqlSegment()).contains("status IN");
        assertThat(group.getValue().getParamNameValuePairs().values())
                .contains(OrdOrder.WAIT_PAY, OrdOrder.WAIT_OFFLINE_PAY, OrdOrder.CANCELLED);
    }

    @Test
    void partlyPaidOrderCannotBeCancelled() {
        when(collected.paidMinor("E1", "S1", "SO1", "TWD")).thenReturn(100L);
        assertThatThrownBy(() -> service().cancel(CLERK, "SO1", "改走新单")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID));
        verify(stock, never()).release(any());
    }

    private StoreOrderSettlementServiceImpl settlement() {
        var settlement = new StoreOrderSettlementServiceImpl(orders, subOrders, payments, events,
                none(PaidCollectionPort.class), none(InvoicePort.class), tx);
        settlement.setSequenceNumbers(new CountingNumbers());
        settlement.setStatusWriter(writer);
        settlement.setDeliveries(mock(OrderLineDelivery.class));
        ReflectionTestUtils.setField(settlement, "posMembers", mock(PosSaleMemberPort.class));
        ReflectionTestUtils.setField(settlement, "posFacts", mock(PosActivitySaleMapper.class));
        ReflectionTestUtils.setField(settlement, "stock", stock);
        ReflectionTestUtils.setField(settlement, "itemLines", items);
        return settlement;
    }

    private StoreOrderServiceImpl service() {
        var service = new StoreOrderServiceImpl(orders, subOrders, items, mock(InvoiceDataFillMapper.class),
                mock(GoodsQueryPort.class), mock(GoodsPricingPolicyPort.class), mock(StoreOwnershipWritePort.class),
                mock(SequenceNumbers.class), none(InvoicePort.class), tx, collected);
        service.setStatusWriter(writer);
        var steps = mock(CashSteps.class);
        when(steps.of("TWD")).thenReturn(100L);
        ReflectionTestUtils.setField(service, "cashSteps", steps);
        ReflectionTestUtils.setField(service, "stock", stock);
        ReflectionTestUtils.setField(service, "events", events);
        ReflectionTestUtils.setField(service, "lineDelivery", mock(OrderLineDelivery.class));
        ReflectionTestUtils.setField(service, "benefits", mock(OrderBenefitPort.class));
        ReflectionTestUtils.setField(service, "posFacts", mock(PosActivitySaleMapper.class));
        ReflectionTestUtils.setField(service, "counterQuotes", mock(PriceQuoteMapper.class));
        ReflectionTestUtils.setField(service, "terminalPayments",
                none(ai.neargo.shop.trade.service.StoreTerminalPaymentService.class));
        return service;
    }

    private static OrdSubOrder historical(String payStage) {
        var sub = new OrdSubOrder();
        sub.setId(7L);
        sub.setTenantNo("MAIN");
        sub.setStoreOrderNo("SO1");
        sub.setPayGroupNo("PG1");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setCaller(StoreOrderValues.Caller.BEAUTY);
        sub.setAdmissionKind(StoreOrderValues.Admission.MANUAL_OFFLINE);
        sub.setPayStage(payStage);
        sub.setFulfillment(Fulfillments.STORE_VERIFY);
        sub.setFulfillmentAuthority(OrdSubOrder.SERVICE_EXECUTION);
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setCurrency("TWD");
        sub.setPayAmount(80000L);
        return sub;
    }

    private static OfflineReceipt cash(long minor) {
        var record = new OfflineReceipt();
        record.setEntityNo("E1");
        record.setStoreNo("S1");
        record.setOrderNo("SO1");
        record.setCurrency("TWD");
        record.setAmountMinor(minor);
        return record;
    }

    private static Fired<OrderStatus, OrderEvent> fired(OrderStatus to, OrderEvent event, Actor actor) {
        return new Fired<>(OrderStatus.WAIT_PAY, to, event, actor, List.of());
    }

    private static <T> ObjectProvider<T> none(Class<T> type) {
        return new StaticListableBeanFactory().getBeanProvider(type);
    }
}
