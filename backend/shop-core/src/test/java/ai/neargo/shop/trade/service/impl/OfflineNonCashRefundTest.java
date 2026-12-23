package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.service.StoreOrderRefundService.AfterSaleRefund;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Preview;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 店里自己收的转账、外接刷卡机、其他，现在不能退（TDD-线下非现金收款的退款 §1）。
 *
 * <p>这是商家岗位授权时有意收紧的，不是漏做：外部退款要不要单独一个权限还没定。放开时改这里的预期，不是删掉。
 */
class OfflineNonCashRefundTest {

    /** 退款权限全有，拒绝与权限无关 */
    private static final Scope SCOPE = new Scope("E1", "S1", "U1", true, true, true);

    private final OfflinePaymentMapper payments = mock(OfflinePaymentMapper.class);
    private final StoreOrderRefundMapper plans = mock(StoreOrderRefundMapper.class);
    private final StoreOrderSettlementService booked = mock(StoreOrderSettlementService.class);
    private final OrdSubOrder order = new OrdSubOrder();
    private StoreOrderRefundServiceImpl service;

    @BeforeEach
    void setUp() {
        order.setStoreOrderNo("SO1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.COMPLETED);
        var orders = mock(TradeMappers.SubOrderMapper.class);
        when(orders.selectOne(any())).thenReturn(order);
        service = new StoreOrderRefundServiceImpl(orders, payments, plans, mock(TradeMappers.OrderItemMapper.class),
                mock(RefundLedgerMapper.class), booked, absent(), absent(), mock(ServiceLineRefunds.class),
                CashStepsFixture.taiwan(), mock(PlatformTransactionManager.class), absent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRANSFER", "CARD", "OTHER"})
    void aNonCashOfflineReceiptIsRefused(String method) {
        received(offline("R1", method, 300));

        refused(() -> service.refund(SCOPE, new RefundCmd("SO1", 300L, "退", "K1")));
        refused(() -> service.refund(SCOPE, new RefundCmd("SO1", 100L, "退", "K2")));
        refused(() -> service.preview(SCOPE, "SO1", null, List.of()));
        nothingWritten();
    }

    @Test
    void theSameReceiptInCashCanBeReturned() {
        received(offline("R1", "CASH", 300));

        assertThat(service.preview(SCOPE, "SO1", null, List.of())).returns(300L, Preview::refundableMinor);
    }

    /** 分笔从最近一笔收款往前：只在分到非现金那笔时才拒，所以同一张单退得少能退、退得多不能 */
    @Test
    void aMixedOrderIsRefusedOnlyOnceTheRefundReachesTheNonCashReceipt() {
        received(offline("R2", "CASH", 300), offline("R1", "TRANSFER", 500));

        assertThat(service.preview(SCOPE, "SO1", 300L, List.of()).legs()).singleElement()
                .satisfies(leg -> assertThat(leg.amountMinor()).isEqualTo(300));
        refused(() -> service.preview(SCOPE, "SO1", 400L, List.of()));
        // 打开退款页时不带金额，按全额预览：整张单看起来都退不了
        refused(() -> service.preview(SCOPE, "SO1", null, List.of()));
        refused(() -> service.refund(SCOPE, new RefundCmd("SO1", 800L, "退", "K1")));
        nothingWritten();
    }

    /** 售后只用能原路退的收款，本该跳过转账那笔；现在一碰到它，整张售后的退款就登记成失败，哪怕另一笔够退 */
    @Test
    void anAfterSaleOnAMixedOrderFailsEvenWhenTheOnlinePartCoversIt() {
        received(offline("R2", "TRANSFER", 500), collected("R1", "PO1", 300));

        service.planAfterSale(order, new AfterSaleRefund("SRX1", "AS1", 300, "U1"));

        verify(plans).insertRefused(eq("SRX1"), eq("SO1"), eq("AS1"), any(), eq(300L),
                eq(ErrorCode.STORE_ORDER_STATE_INVALID.name()), any(), anyLong());
        nothingWritten();
    }

    @Test
    void anAfterSaleSkipsACashReceipt() {
        received(offline("R2", "CASH", 500), collected("R1", "PO1", 300));

        service.planAfterSale(order, new AfterSaleRefund("SRX1", "AS1", 300, "U1"));

        verify(plans).insertLeg(eq("SRX1"), eq("SO1"), any(), eq("R1"), any(), eq(300L), eq("PO1"), any(), any(),
                anyLong());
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

    private static void refused(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID));
    }

    private void nothingWritten() {
        verify(booked, never()).recordOrderRefund(any());
        verify(plans, never()).insertLeg(any(), any(), any(), any(), any(), anyLong(),
                any(), any(), any(), anyLong());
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
