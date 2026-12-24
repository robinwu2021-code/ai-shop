package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi.AttemptView;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderQuery;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderView;
import ai.neargo.shop.pay.client.AcquiringOrderApi.Owner;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort.ChannelStatus;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** TDD-订单支付改走near-pay收单v2 AC2：查单按订单号（outOrderNo）走 v2。 */
class AcquiringPaymentPortTest {

    private final AcquiringOrderApi api = mock(AcquiringOrderApi.class);
    private final AcquiringPaymentPort port = new AcquiringPaymentPort(api, null, Map.of("MALL", "cred"), "FOOD_CHECK");

    private static OrderView view(String status, long paid, AttemptView... attempts) {
        return new OrderView("PO1", "MALL_ORDER", "O1", "O1", new Owner("PM1", "ST1"), status, 10000, "TWD", paid,
                List.of(attempts), "NEWEBPAY_CARD_ONETIME");
    }

    private static AttemptView attempt(String no, String status) {
        return new AttemptView("PAY" + no, "RQ" + no, "NEWEBPAY", status, 10000, "TWD", "ACCEPTED", "NEWEBPAY_CARD_ONETIME");
    }

    @Test
    void successMapsSucceededOrderToSuccessReceiptQueriedByOrderNo() {
        when(api.query(eq("MALL"), eq("cred"), anyString(), any()))
                .thenReturn(PortResult.ok(view("SUCCEEDED", 10000, attempt("1", "FAILED"), attempt("2", "SUCCEEDED"))));

        var lookup = port.success(new OrdinaryPaymentPort.OrderReference("O1", "U1"));

        verify(api).query(eq("MALL"), eq("cred"), anyString(), eq(new OrderQuery("MALL_ORDER", null, "O1", null)));
        assertThat(lookup.found()).isTrue();
        var p = lookup.payment();
        assertThat(p.status()).isEqualTo("SUCCESS");
        assertThat(p.orderNo()).isEqualTo("O1");
        assertThat(p.userNo()).isEqualTo("U1");
        assertThat(p.outTradeNo()).isEqualTo("PO1");
        assertThat(p.paymentNo()).isEqualTo("PAY2");
        assertThat(p.tradeNo()).isEqualTo("RQ2");
        assertThat(p.payChannel()).isEqualTo("NEWEBPAY_CARD_ONETIME");
        assertThat(p.amountMinor()).isEqualTo(10000);
        assertThat(p.currency()).isEqualTo("TWD");
    }

    @Test
    void successIsNotFoundWhileAwaitingPaymentOrWhenPayHasNoOrder() {
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.ok(view("AWAITING_PAYMENT", 0, attempt("1", "PROCESSING"))));
        assertThat(port.success(new OrdinaryPaymentPort.OrderReference("O1", "U1")).found()).isFalse();

        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()));
        assertThat(port.success(new OrdinaryPaymentPort.OrderReference("O1", "U1")).found()).isFalse();
    }

    @Test
    void queryMapsStatusesAndRejectsForeignReference() {
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.ok(view("CLOSED", 0)));
        var lookup = port.query(new OrdinaryPaymentPort.Reference("O1", "U1", "PO1"));
        assertThat(lookup.found()).isTrue();
        assertThat(lookup.payment().status()).isEqualTo("CLOSED");

        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.ok(view("REFUNDED", 10000, attempt("1", "SUCCEEDED"))));
        assertThat(port.refresh(new OrdinaryPaymentPort.Reference("O1", "U1", "PO1")).payment().status()).isEqualTo("SUCCESS");

        assertThatThrownBy(() -> port.query(new OrdinaryPaymentPort.Reference("O1", "U1", "PO-OTHER")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void channelEvidenceIsPaidOnlyWhenSucceeded() {
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.ok(view("SUCCEEDED", 10000, attempt("1", "SUCCEEDED"))));
        assertThat(port.queryChannel(new OrdinaryPaymentPort.Reference("O1", "U1", "PO1")).status()).isEqualTo(ChannelStatus.PAID);
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.ok(view("AWAITING_PAYMENT", 0)));
        assertThat(port.queryChannel(new OrdinaryPaymentPort.Reference("O1", "U1", "PO1")).status()).isEqualTo(ChannelStatus.UNKNOWN);
    }
}
