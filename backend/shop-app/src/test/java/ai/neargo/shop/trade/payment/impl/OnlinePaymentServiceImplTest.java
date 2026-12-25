package ai.neargo.shop.trade.payment.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 订单改造 C7：线上收款统一入口的业务类型、建单与关单回退 */
class OnlinePaymentServiceImplTest {

    private final PaymentPort port = mock(PaymentPort.class);
    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);

    private OnlinePaymentServiceImpl service(boolean unified) {
        return new OnlinePaymentServiceImpl(
                new StaticListableBeanFactory(Map.of("p", port)).getBeanProvider(PaymentPort.class),
                new StaticListableBeanFactory(Map.of("m", merchants)).getBeanProvider(MerchantQueryPort.class), unified);
    }

    @Test
    void bizTypeFollowsTheSwitch() {
        assertThat(service(false).bizType(false)).isEqualTo("MALL_ORDER");
        assertThat(service(false).bizType(true)).isEqualTo("FOOD_CHECK");
        assertThat(service(true).bizType(false)).isEqualTo("PAY_GROUP");
        assertThat(service(true).bizType(true)).isEqualTo("PAY_GROUP");
    }

    @Test
    void openCreatesAPayGroupPaymentForTheFirstStore() {
        when(merchants.payStoreOf("S1")).thenReturn(Optional.of(
                new MerchantQueryPort.PayStore(7L, "S1", "店", "E1", "商家", "TW", "DIRECT")));

        assertThat(service(true).open("PG1", "S1", false, 1200, "TWD", "订单 PG1", 99L)).isTrue();
        var cmd = ArgumentCaptor.forClass(PaymentPort.InternalCreatePaymentCmd.class);
        verify(port).createPayment(cmd.capture());
        assertThat(cmd.getValue().bizType()).isEqualTo("PAY_GROUP");
        assertThat(cmd.getValue().outOrderNo()).isEqualTo("PG1");
        assertThat(cmd.getValue().expireAt()).isEqualTo(99L);
        assertThat(cmd.getValue().storeId()).isEqualTo(7L);

        when(merchants.payStoreOf("S2")).thenReturn(Optional.empty());
        assertThat(service(true).open("PG2", "S2", false, 1200, "TWD", "x", null)).isFalse();
    }

    /** 店员收部分款之前用：只有确定关掉了、或根本没有这张单，才算可以收 */
    @Test
    void closeNowIsTrueOnlyWhenNothingCanStillBePaid() {
        assertThat(service(true).closeNow("PG1", false, "收部分")).as("没有这张支付单").isTrue();
        for (var state : List.of("CLOSED", "SUCCEEDED", "AWAITING_PAYMENT")) {
            when(port.closePayment(eq("PAY_GROUP"), eq("PG1"), anyString()))
                    .thenReturn(new PaymentPort.PaymentHandle(1L, "PO", state));
            assertThat(service(true).closeNow("PG1", false, "收部分")).as(state).isEqualTo("CLOSED".equals(state));
        }
        when(port.closePayment(eq("PAY_GROUP"), eq("PG1"), anyString()))
                .thenThrow(new IllegalStateException("timeout"));
        assertThat(service(true).closeNow("PG1", false, "收部分")).as("结果不明").isFalse();
    }

    @Test
    void closeFallsBackToTheLegacyTypeForOrdersMadeBeforeTheSwitch() {
        when(port.closePayment(eq("PAY_GROUP"), eq("PG1"), anyString())).thenReturn(null);
        service(true).close(port, "PG1", false, "逾期");
        verify(port).closePayment("MALL_ORDER", "PG1", "逾期");

        var p2 = mock(PaymentPort.class);
        when(p2.closePayment(eq("PAY_GROUP"), eq("PG2"), anyString()))
                .thenReturn(new PaymentPort.PaymentHandle(1L, "PO2", "CLOSED"));
        service(true).close(p2, "PG2", true, "逾期");
        verify(p2, never()).closePayment(eq("FOOD_CHECK"), any(), any());

        var p3 = mock(PaymentPort.class);
        service(false).close(p3, "PG3", false, "逾期");
        verify(p3).closePayment("MALL_ORDER", "PG3", "逾期");
        verify(p3, never()).closePayment(eq("PAY_GROUP"), any(), any());
    }

    /** 晚到付款没记业务类型（只有行业先付单会）：开关开着按 near-pay 认的类型退，切换前建的单退回旧类型 */
    @Test
    void aLateRefundWithoutATypeLooksItUpWhenUnified() {
        when(port.queryPayment("PAY_GROUP", "PO1")).thenReturn(new PaymentPort.PaymentHandle(null, "PO1", "SUCCEEDED"));
        assertThat(lateRefundType(true, "PO1", null)).isEqualTo("PAY_GROUP");
        assertThat(lateRefundType(true, "PO-BEFORE-SWITCH", null)).isEqualTo("FOOD_CHECK");
    }

    @Test
    void aLateRefundWithoutATypeIsAnIndustryOrderWhenNotUnified() {
        assertThat(lateRefundType(false, "PO1", null)).isEqualTo("FOOD_CHECK");
    }

    @Test
    void aLateRefundKeepsTheTypeItWasRecordedWith() {
        assertThat(lateRefundType(true, "PO1", "MALL_ORDER")).isEqualTo("MALL_ORDER");
        assertThat(lateRefundType(false, "PO1", "PAY_GROUP")).isEqualTo("PAY_GROUP");
        verify(port, never()).queryPayment(any(), any());
    }

    /** 退款送给 near-pay 的业务类型 */
    private String lateRefundType(boolean unified, String payOrderNo, String recorded) {
        service(unified).refundLate(recorded, payOrderNo, 1000, "LTR1", "SYSTEM", "晚到");
        var cmd = ArgumentCaptor.forClass(PaymentPort.InternalRefundCmd.class);
        verify(port, atLeastOnce()).requestRefund(cmd.capture());
        assertThat(cmd.getValue().payOrderNo()).isEqualTo(payOrderNo);
        return cmd.getValue().bizType();
    }
}
