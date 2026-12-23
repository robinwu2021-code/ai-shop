package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi.AttemptView;
import ai.neargo.shop.pay.client.AcquiringOrderApi.CreateOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderView;
import ai.neargo.shop.pay.client.AcquiringOrderApi.Owner;
import ai.neargo.shop.pay.client.AcquiringOrderApi.StartOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.StartView;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AcquiringPaymentInitiationPortTest {

    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC);
    private static final Owner OWNER = new Owner("PM1", "ST1");

    private final AcquiringOrderApi api = mock(AcquiringOrderApi.class);
    private final PaySourceLinkApi links = mock(PaySourceLinkApi.class);
    private final AcquiringPaymentInitiationPort port = new AcquiringPaymentInitiationPort(
            api, links, "MAIN", Map.of("MALL", "cred"), new CashSteps(new TaiwanMarketPort()), CLOCK, Duration.ofMinutes(30), "PAY_GROUP",
            no -> this.subs);
    private List<OrdSubOrder> subs = List.of(sub("S1", "ST1"));

    /** 与 {@code OrderServiceImpl#pay} 一致：商城单的请求不带主体、门店 */
    private static SettlePort.PaymentOpen open(long amount, String currency) {
        return new SettlePort.PaymentOpen("O1", "U1", null, "NEWEBPAY_CARD_ONETIME", amount, "items", currency, List.of());
    }

    private static OrdSubOrder sub(String no, String storeNo) {
        var sub = new OrdSubOrder();
        sub.setStoreOrderNo(no);
        sub.setEntityNo("E1");
        sub.setStoreNo(storeNo);
        return sub;
    }

    private static OrderView order() {
        return new OrderView("PO1", "MALL_ORDER", "O1", "O1", OWNER, "CREATED", 10000, "TWD", 0, List.of(), null);
    }

    @Test
    void initiateCreatesThenStartsAndReturnsFormPost() {
        when(links.status("MAIN", "E1")).thenReturn(new PaySourceLinkApi.Status("APPROVED", "PM1", "VERIFIED", null, null));
        when(api.create(eq("MALL"), eq("cred"), anyString(), any())).thenReturn(PortResult.ok(order()));
        var params = new LinkedHashMap<String, String>();
        params.put("instructionType", "FORM_POST");
        params.put("action", "https://ccore.newebpay.com/MPG/mpg_gateway");
        params.put("fieldsJson", "{\"MerchantID\":\"MS1\",\"TradeInfo\":\"t\",\"TradeSha\":\"s\",\"Version\":\"2.0\"}");
        params.put("expiresAt", "999");
        var attempt = new AttemptView("PAY1", "RQ1", "NEWEBPAY", "PREPARED", 10000, "TWD", "ACCEPTED", "NEWEBPAY_CARD_ONETIME");
        when(api.start(eq("MALL"), eq("cred"), anyString(), any()))
                .thenReturn(PortResult.ok(new StartView(order(), attempt, "ACCEPTED", params)));

        var result = port.initiate(open(10000, "TWD"));

        var created = ArgumentCaptor.forClass(CreateOrder.class);
        verify(api).create(eq("MALL"), eq("cred"), anyString(), created.capture());
        assertThat(created.getValue()).isEqualTo(new CreateOrder("MALL_ORDER", "O1", "O1", OWNER, 10000, "TWD",
                "items", 1_000_000L + Duration.ofMinutes(30).toMillis()));
        var started = ArgumentCaptor.forClass(StartOrder.class);
        verify(api).start(eq("MALL"), eq("cred"), anyString(), started.capture());
        assertThat(started.getValue()).isEqualTo(new StartOrder("MALL_ORDER", "PO1", OWNER, "NEWEBPAY_CARD_ONETIME"));
        assertThat(result.success()).isTrue();
        assertThat(result.outTradeNo()).isEqualTo("PO1");
        assertThat(result.payChannel()).isEqualTo("NEWEBPAY_CARD_ONETIME");
        assertThat(result.payParams()).containsExactly(
                Map.entry("MerchantID", "MS1"), Map.entry("TradeInfo", "t"), Map.entry("TradeSha", "s"),
                Map.entry("Version", "2.0"), Map.entry("formAction", "https://ccore.newebpay.com/MPG/mpg_gateway"));
    }

    @Test
    void rejectedDispatchIsNotSuccessAndCarriesNoParams() {
        when(links.status("MAIN", "E1")).thenReturn(new PaySourceLinkApi.Status("APPROVED", "PM1", "VERIFIED", null, null));
        when(api.create(any(), any(), any(), any())).thenReturn(PortResult.ok(order()));
        var attempt = new AttemptView("PAY1", "RQ1", "NEWEBPAY", "FAILED", 10000, "TWD", "REJECTED", "NEWEBPAY_CARD_ONETIME");
        when(api.start(any(), any(), any(), any()))
                .thenReturn(PortResult.ok(new StartView(order(), attempt, "REJECTED", Map.of())));

        var result = port.initiate(open(10000, "TWD"));

        assertThat(result.success()).isFalse();
        assertThat(result.outTradeNo()).isEqualTo("PO1");
        assertThat(result.payParams()).isEmpty();
    }

    @Test
    void payRejectionIsReportedAsUnsuccessfulWithItsCode() {
        when(links.status("MAIN", "E1")).thenReturn(new PaySourceLinkApi.Status("APPROVED", "PM1", "VERIFIED", null, null));
        when(api.create(any(), any(), any(), any())).thenReturn(PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()));

        var result = port.initiate(open(10000, "TWD"));

        assertThat(result.success()).isFalse();
        assertThat(result.message()).isEqualTo("PAY_ORDER_NOT_FOUND");
        verify(api, never()).start(any(), any(), any(), any());
    }

    /** 有角分的币种不受整元限制 */
    @Test
    void otherCurrenciesKeepTheirCents() {
        when(links.status("MAIN", "E1")).thenReturn(new PaySourceLinkApi.Status("APPROVED", "PM1", "VERIFIED", null, null));
        when(api.create(any(), any(), any(), any())).thenReturn(PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()));
        port.initiate(open(10050, "CNY"));
        var created = ArgumentCaptor.forClass(CreateOrder.class);
        verify(api).create(any(), any(), any(), created.capture());
        assertThat(created.getValue().amountMinor()).isEqualTo(10050);
    }

    @Test
    void rejectsNonWholeDollarTwdWithoutCallingPay() {
        assertThatThrownBy(() -> port.initiate(open(10050, "TWD")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
        verifyNoInteractions(api, links);
    }

    @Test
    void mallOrderMustBelongToExactlyOneStore() {
        for (var bad : List.of(List.of(sub("S1", "ST1"), sub("S2", "ST2")), List.of(sub("S1", null)), List.<OrdSubOrder>of())) {
            subs = bad;
            assertThatThrownBy(() -> port.initiate(open(10000, "TWD")))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
        }
        verifyNoInteractions(api, links);
    }

    @Test
    void entityWithoutPlatformMerchantCannotPay() {
        when(links.status("MAIN", "E1")).thenReturn(new PaySourceLinkApi.Status("NONE", null, null, null, null));

        assertThatThrownBy(() -> port.initiate(open(10000, "TWD")))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        verifyNoInteractions(api);
    }
}
