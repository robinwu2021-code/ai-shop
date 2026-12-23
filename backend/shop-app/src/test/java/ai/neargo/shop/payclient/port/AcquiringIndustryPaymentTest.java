package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderQuery;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.pay.client.PaymentInternalApi;
import ai.neargo.shop.pay.client.port.RemotePaymentPort;
import ai.neargo.shop.payclient.PayClientConfig;
import ai.neargo.shop.spi.pay.CallSources;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentInitiationPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort.PaymentRoute;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.payment.impl.OnlinePaymentServiceImpl;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** TDD-餐饮先付接收单v2：行业单在收单 v2 下登记、发起、查单、关单都是同一张支付单 */
class AcquiringIndustryPaymentTest {

    private final PaymentPort refunds = mock(PaymentPort.class);
    private final InMemoryAcquiring pay = new InMemoryAcquiring("PAY_GROUP", refunds);

    private static SettlePort.PaymentOpen request(long amount) {
        var route = new PaymentRoute("E1", "ST1", "PM1", "LINEPAY", "SUB", "V1", "DIRECT");
        return new SettlePort.PaymentOpen("PG1", "U1", "E1", "LINEPAY", amount, "订单 PG1", "TWD",
                List.of(new SettlePort.PaymentStore("OS1", route)));
    }

    @Test
    void openingAndInitiatingShareOnePayOrderAndRepeatsAddNothing() {
        var opened = pay.payments.open(request(10000));
        assertThat(opened.outTradeNo()).isEqualTo("PO1");
        assertThat(opened.entityNo()).isEqualTo("E1");
        assertThat(opened.payChannel()).as("还没发起，用请求的渠道").isEqualTo("LINEPAY");
        assertThat(opened.status()).isEqualTo("PENDING");
        assertThat(pay.payments.open(request(10000))).isEqualTo(opened);

        var first = pay.initiation.initiateIndustry(request(10000));
        var again = pay.initiation.initiateIndustry(request(10000));

        assertThat(first.success()).isTrue();
        assertThat(first.outTradeNo()).isEqualTo("PO1");
        assertThat(again).isEqualTo(first);
        assertThat(pay.orderCount()).isEqualTo(1);
        assertThat(pay.attemptCount("PG1")).isEqualTo(1);
        assertThat(pay.bizType("PG1")).isEqualTo("PAY_GROUP");
        assertThat(pay.initiation.replaySafe()).isTrue();
    }

    @Test
    void changedContentIsRefusedInsteadOfOpeningAnotherOrder() {
        pay.payments.open(request(10000));
        assertThatThrownBy(() -> pay.payments.open(request(20000))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> pay.payments.open(request(10050))).as("台币只收整元").isInstanceOf(BizException.class);
        assertThat(pay.orderCount()).isEqualTo(1);
    }

    @Test
    void paidOrderIsFoundByOrderNoAndCannotBeStartedAgain() {
        pay.payments.open(request(10000));
        pay.initiation.initiateIndustry(request(10000));
        assertThat(pay.payments.success(new OrdinaryPaymentPort.OrderReference("PG1", "U1")).found()).isFalse();
        pay.pay("PG1");

        var paid = pay.payments.refresh(new OrdinaryPaymentPort.Reference("PG1", "U1", "PO1")).payment();

        assertThat(paid.status()).isEqualTo("SUCCESS");
        assertThat(paid.tradeNo()).isEqualTo("PO1-RQ1");
        assertThat(paid.payChannel()).isEqualTo("LINEPAY");
        assertThat(pay.initiation.initiateIndustry(request(10000)).success()).isFalse();
        assertThat(pay.payOrders.closePayment("PAY_GROUP", "PG1", "逾期").status()).as("已付不关").isEqualTo("SUCCEEDED");
        assertThat(pay.attemptCount("PG1")).isEqualTo(1);
    }

    @Test
    void closeHitsTheSameOrderAndTheOldTypeWithoutCredentialIsSkipped() {
        pay.payments.open(request(10000));
        assertThat(pay.payOrders.closePayment("FOOD_CHECK", "PG1", "取消")).isNull();
        assertThat(pay.payOrders.closePayment("PAY_GROUP", "NONE", "取消")).isNull();
        assertThat(pay.payOrders.closePayment("PAY_GROUP", "PG1", "取消").status()).isEqualTo("CLOSED");
        assertThat(pay.payOrders.queryPayment("PAY_GROUP", "PO1").status()).isEqualTo("CLOSED");
        assertThat(pay.payments.refresh(new OrdinaryPaymentPort.Reference("PG1", "U1", "PO1")).payment().status())
                .isEqualTo("CLOSED");
        assertThat(pay.initiation.initiateIndustry(request(10000)).success()).isFalse();
    }

    @Test
    void createIsLeftToOpeningAndRefundKeepsItsEndpoint() {
        assertThat(pay.payOrders.createPayment(null)).isNull();
        var cmd = new PaymentPort.InternalRefundCmd("PAY_GROUP", "PO1", "R1", "R1", 100, "x", "OP", CallSources.current());
        when(refunds.requestRefund(cmd)).thenReturn(new PaymentPort.RefundHandle("PR1", "SUCCEEDED", null));
        assertThat(pay.payOrders.requestRefund(cmd).payRefundNo()).isEqualTo("PR1");
    }

    /** 统一口径是全店开关：打开后商城单仍以 MALL_ORDER 发起，关单、退款要能回落到它 */
    @Test
    void withTheUnifiedSwitchOnMallOrdersAreStillClosedAndRefunded() {
        var online = new OnlinePaymentServiceImpl(
                new StaticListableBeanFactory(Map.of("p", pay.payOrders)).getBeanProvider(PaymentPort.class),
                new StaticListableBeanFactory().getBeanProvider(MerchantQueryPort.class), true);
        when(refunds.requestRefund(any())).thenReturn(new PaymentPort.RefundHandle("PR1", "SUCCEEDED", null));
        pay.create("MALL", "cred", null, new AcquiringOrderApi.CreateOrder(PaymentPort.MALL_ORDER, "PG1", "PG1",
                new AcquiringOrderApi.Owner("PM1", "ST1"), 10000, "TWD", "订单 PG1", Long.MAX_VALUE));

        assertThat(online.refund(false, "PO1", 5000, "R1", "OP", "退货").payRefundNo()).isEqualTo("PR1");
        var cmd = ArgumentCaptor.forClass(PaymentPort.InternalRefundCmd.class);
        verify(refunds).requestRefund(cmd.capture());
        assertThat(cmd.getValue().bizType()).isEqualTo("MALL_ORDER");
        assertThat(cmd.getValue().payOrderNo()).isEqualTo("PO1");

        online.closeAfterCommit("PG1", false, "取消");
        assertThat(pay.status("PG1")).isEqualTo("CLOSED");
    }

    @Test
    void mallOrderIsStillAskedFirstAndOnlyOnceWhenFound() {
        var api = mock(AcquiringOrderApi.class);
        var port = new AcquiringPaymentPort(api, null, Map.of("MALL", "cred"), "PAY_GROUP");
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.ok(new AcquiringOrderApi.OrderView("PO9",
                "MALL_ORDER", "O9", "O9", null, "CLOSED", 100, "TWD", 0, List.of(), null)));
        port.success(new OrdinaryPaymentPort.OrderReference("O9", "U1"));
        verify(api).query(any(), any(), any(), eq(new OrderQuery("MALL_ORDER", null, "O9", null)));
        verifyNoMoreInteractions(api);
    }

    @Test
    void modePicksExactlyOnePaymentPort() {
        var runner = new ApplicationContextRunner().withUserConfiguration(PayClientConfig.class)
                .withBean(AcquiringOrderApi.class, () -> mock(AcquiringOrderApi.class))
                .withBean(PaymentInternalApi.class, () -> mock(PaymentInternalApi.class))
                .withBean(OrdinaryPaymentInitiationPort.class, () -> mock(OrdinaryPaymentInitiationPort.class))
                .withBean(OrdinaryPaymentPort.class, () -> mock(OrdinaryPaymentPort.class))
                .withBean(TradeMappers.OrderMapper.class, () -> mock(TradeMappers.OrderMapper.class));
        runner.run(c -> assertThat(c.getBean(PaymentPort.class)).isInstanceOf(RemotePaymentPort.class));
        runner.withPropertyValues("shop.pay.acquiring.mode=v2")
                .run(c -> assertThat(c.getBean(PaymentPort.class)).isInstanceOf(AcquiringPayOrderPort.class));
        verifyNoInteractions(refunds);
    }
}
