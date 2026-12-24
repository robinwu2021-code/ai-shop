package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.list;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Line;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.View;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.port.IndustryOrderRefundPortImpl;
import ai.neargo.shop.trade.service.IndustryOrderAmendmentService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.AfterSaleRefund;
import ai.neargo.shop.trade.service.StoreOrderRefundService.PlanLeg;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Preview;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Route;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.stock.IndustryStockHolds;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * 店里自己收的转账、外接刷卡机、其他：单独一个权限才能退，分笔与现金同一套规则（TDD-线下非现金收款的退款）。
 * 记成什么样、进不进班次，见 {@link CashRefundShiftTest}。
 */
class OfflineNonCashRefundTest {

    private static final Scope EXTERNAL_ONLY = new Scope("E1", "S1", "U1", false, false, false, true);
    private static final Scope CASH_AND_CHANNEL = new Scope("E1", "S1", "U1", true, true, true, false);
    private static final Scope ALL = new Scope("E1", "S1", "U1", true, true, true, true);

    private final OfflinePaymentMapper payments = mock(OfflinePaymentMapper.class);
    private final StoreOrderRefundMapper plans = mock(StoreOrderRefundMapper.class);
    private final StoreOrderSettlementService booked = mock(StoreOrderSettlementService.class);
    private final TradeMappers.SubOrderMapper orders = mock(TradeMappers.SubOrderMapper.class);
    private final TradeMappers.OrderItemMapper items = mock(TradeMappers.OrderItemMapper.class);
    private final RefundLedgerMapper ledger = mock(RefundLedgerMapper.class);
    private final OrdSubOrder order = new OrdSubOrder();
    private StoreOrderRefundServiceImpl service;

    @BeforeEach
    void setUp() {
        order.setStoreOrderNo("SO1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.COMPLETED);
        when(orders.selectOne(any())).thenReturn(order);
        service = new StoreOrderRefundServiceImpl(orders, payments, plans, items, ledger, booked, absent(), absent(), mock(ServiceLineRefunds.class),
                CashStepsFixture.taiwan(), mock(PlatformTransactionManager.class), absent());
    }

    @ParameterizedTest
    @CsvSource({"TRANSFER,BANK_TRANSFER", "CARD,EXTERNAL_POS", "OTHER,OTHER"})
    void aNonCashReceiptIsHandedBackInPerson(String stored, String shown) {
        received(offline("R1", stored, 300));

        assertThat(service.preview(EXTERNAL_ONLY, "SO1", null, List.of())).returns(300L, Preview::refundableMinor)
                .extracting(Preview::legs, list(PlanLeg.class))
                .containsExactly(new PlanLeg("EXTERNAL", Route.CASH, shown, null, 300));
        service.refund(EXTERNAL_ONLY, new RefundCmd("SO1", 100L, "退", "K1"));
        planned("EXTERNAL", "R1", 100);
    }

    /** 权限互不包含：能退现金的不能退转账，能退转账的不能退现金 */
    @Test
    void itNeedsItsOwnPermission() {
        received(offline("R1", "TRANSFER", 300));
        forbidden(() -> service.refund(CASH_AND_CHANNEL, new RefundCmd("SO1", 300L, "退", "K1")));

        received(offline("R1", "CASH", 300));
        forbidden(() -> service.refund(EXTERNAL_ONLY, new RefundCmd("SO1", 300L, "退", "K2")));
        verify(booked, never()).recordOrderRefund(any());
    }

    /** 从最近一笔收款往前分，每一种的权限都要有 */
    @Test
    void aMixedOrderIsSplitFromTheLatestReceipt() {
        received(offline("R2", "CASH", 300), offline("R1", "TRANSFER", 500));

        assertThat(service.preview(ALL, "SO1", 400L, List.of()).legs()).extracting(PlanLeg::kind, PlanLeg::amountMinor)
                .containsExactly(tuple("CASH", 300L), tuple("EXTERNAL", 100L));
        forbidden(() -> service.refund(CASH_AND_CHANNEL, new RefundCmd("SO1", 400L, "退", "K1")));
        service.refund(ALL, new RefundCmd("SO1", 400L, "退", "K2"));
        planned("EXTERNAL", "R1", 100);
    }

    /** 售后只替人退能原路退的：转账与现金一样跳过，不拖累另一笔 */
    @ParameterizedTest
    @ValueSource(strings = {"TRANSFER", "CASH"})
    void anAfterSaleSkipsWhatHasToBeHandedBack(String method) {
        received(offline("R2", method, 500), collected("R1", "PO1", 300));

        service.planAfterSale(order, new AfterSaleRefund("SRX1", "AS1", 300, "M1", "U1"));

        verify(plans).insertLeg(eq("SRX1"), eq("SO1"), eq("COLLECT"), eq("R1"), any(), eq(300L), eq("PO1"), any(),
                any(), anyLong());
        verify(plans, never()).insertRefused(any(), any(), any(), any(), anyLong(), any(), any(), anyLong());
    }

    /** 餐饮、美业那边没有判过这个权限：照旧回「退不了」，预览也一样，不会说能退又退不成 */
    @Test
    void theIndustrySideStillRefusesIt() {
        received(offline("R1", "TRANSFER", 300));
        when(items.selectList(any())).thenReturn(List.of(item(7L, 300)));
        when(ledger.addItemRefund(anyLong(), anyInt(), anyLong())).thenReturn(1);
        var industry = new IndustryOrderRefundPortImpl(service, orders, items, mock(TradeMappers.IndustryOrderSourceMapper.class),
                absent(), mock(StockPort.class), mock(IndustryStockHolds.class), new JsonMapper(),
                mock(IndustryOrderAmendmentService.class));
        var command = new Command("E1", "S1", "U1", "SO1", List.of(new Line(7L, 1)), null, "退菜", "KEY-0001");

        for (var view : List.of(industry.preview(command), industry.refund(command))) {
            assertThat(view).returns(IndustryOrderRefundPort.REFUSED, View::status)
                    .returns(ErrorCode.STORE_ORDER_STATE_INVALID.name(), View::failCode);
        }
        verify(plans, never()).insertLeg(any(), any(), any(), any(), any(), anyLong(), any(), any(), any(), anyLong());
    }

    // ------------------------------------------------------------------ 夹具

    @SafeVarargs
    private void received(Map<String, Object>... latestFirst) {
        when(payments.refundSources("SO1")).thenReturn(List.of(latestFirst));
    }

    private static Map<String, Object> offline(String recordNo, String method, long amount) {
        return Map.of("record_no", recordNo, "source", Source.OFFLINE, "method", method, "amount_minor", amount,
                "refunded_minor", 0L, "terminal", 0);
    }

    /** 收款码收的，有支付单号，能原路退 */
    private static Map<String, Object> collected(String recordNo, String payOrderNo, long amount) {
        return Map.of("record_no", recordNo, "source", Source.STORE_COLLECT, "method", "CARD", "pay_order_no",
                payOrderNo, "amount_minor", amount, "refunded_minor", 0L, "terminal", 0);
    }

    private static OrdItem item(long id, long paid) {
        var item = new OrdItem();
        item.setId(id);
        item.setQty(1);
        item.setPaidShareMinor(paid);
        return item;
    }

    private static void forbidden(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BIZ_ROLE_FORBIDDEN));
    }

    private void planned(String kind, String source, long amount) {
        verify(plans).insertLeg(any(), eq("SO1"), eq(kind), eq(source), eq("TWD"), eq(amount), isNull(), any(),
                eq("U1"), anyLong());
    }

    private static <T> ObjectProvider<T> absent() {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return null;
            }

            @Override
            public T getIfAvailable() {
                return null;
            }
        };
    }
}
