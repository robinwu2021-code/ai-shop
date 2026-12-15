package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.AcquiringOrderApi.AttemptView;
import ai.neargo.shop.pay.client.AcquiringOrderApi.CloseOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.CreateOrder;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderQuery;
import ai.neargo.shop.pay.client.AcquiringOrderApi.OrderView;
import ai.neargo.shop.pay.client.AcquiringOrderApi.Owner;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort.Create;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** TDD-门店销售单指定终端收款 AC1 / AC5 / AC13：建单报文契约（near-pay {@code /internal/pay/v2/payments}）。 */
class AcquiringStoreTerminalPaymentPortTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Owner OWNER = new Owner("PM1", "ST1");
    private static final Instant EXPIRE = Instant.ofEpochMilli(1_600_000L);

    private final AcquiringOrderApi api = mock(AcquiringOrderApi.class);
    private final PaySourceLinkApi links = mock(PaySourceLinkApi.class);
    private final AcquiringStoreTerminalPaymentPort port =
            new AcquiringStoreTerminalPaymentPort(api, links, "MAIN", Map.of("MALL", "cred"));

    private static Create create(long amount) {
        return new Create("TPA1", "SO1", "E1", "ST1", "T1", amount, "TWD", "门店销售", EXPIRE, "MA1");
    }

    private static OrderView view(String status, List<AttemptView> attempts) {
        return new OrderView("PYO1", "MALL_ORDER", "SO1", "TPA1", OWNER, status, 10000, "TWD",
                "SUCCEEDED".equals(status) ? 10000 : 0, attempts, "NEWEBPAY_POS_CARD_ONETIME");
    }

    private void linked() {
        when(links.status("MAIN", "E1")).thenReturn(new PaySourceLinkApi.Status("APPROVED", "PM1", "VERIFIED", null, null));
    }

    @Test
    void create_sends_terminal_and_attempt_no() {
        linked();
        when(api.create(eq("MALL"), eq("cred"), anyString(), any())).thenReturn(PortResult.ok(view("CREATED", List.of())));

        var created = port.create(create(10000));

        var cmd = ArgumentCaptor.forClass(CreateOrder.class);
        verify(api).create(eq("MALL"), eq("cred"), anyString(), cmd.capture());
        assertThat(cmd.getValue()).isEqualTo(new CreateOrder("MALL_ORDER", "SO1", "TPA1", OWNER, 10000, "TWD",
                "门店销售", 1_600_000L, "T1", "MA1"));
        assertThat(cmd.getValue().terminalMethod()).as("刷卡不带 terminalMethod（空 = CARD）").isNull();
        JsonNode body = JSON.valueToTree(cmd.getValue());
        assertThat(body.path("terminalNo").asString()).isEqualTo("T1");
        assertThat(body.path("operatorNo").asString()).as("S-6：操作人员工号带给 near-pay").isEqualTo("MA1");
        assertThat(body.path("bizNo").asString()).isEqualTo("SO1");
        assertThat(body.path("outOrderNo").asString()).isEqualTo("TPA1");
        assertThat(created.rejectCode()).isNull();
        assertThat(created.payment().payOrderNo()).isEqualTo("PYO1");
        assertThat(created.payment().status()).isEqualTo("PENDING");
    }

    @Test
    void legacy_create_omits_terminal_no() {
        JsonNode body = JSON.valueToTree(new CreateOrder("MALL_ORDER", "O1", "O1", OWNER, 10000, "TWD", "items", 1L));
        assertThat(body.has("terminalNo")).isFalse();
        assertThat(body.has("operatorNo")).isFalse();
        assertThat(body.path("outOrderNo").asString()).isEqualTo("O1");
    }

    @Test
    void terminal_rejection_is_returned_as_code() {
        linked();
        when(api.create(any(), any(), any(), any())).thenReturn(PortResult.rejected("BAD_REQUEST", List.of()));

        var created = port.create(create(10000));

        assertThat(created.payment()).isNull();
        assertThat(created.rejectCode()).isEqualTo("BAD_REQUEST");
    }

    @Test
    void non_whole_dollar_twd_is_rejected_without_calling_pay() {
        assertThatThrownBy(() -> port.create(create(10050)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
        verifyNoInteractions(api, links);
    }

    /** 06 号契约 §7.9：钱包单带 terminalMethod=WALLET_QR；刷卡不带（create_sends_terminal_and_attempt_no）；门店没开通原样回码 */
    @Test
    void wallet_qr_sends_terminal_method_and_passes_the_channel_rejection_back() {
        linked();
        when(api.create(eq("MALL"), eq("cred"), anyString(), any())).thenReturn(PortResult.ok(view("CREATED", List.of())))
                .thenReturn(PortResult.rejected("PAY_CHANNEL_UNAVAILABLE", List.of()));
        var wallet = new Create("TPA1", "SO1", "E1", "ST1", "T1", 10000, "TWD", "门店销售", EXPIRE, "MA1", "WALLET_QR");

        assertThat(port.create(wallet).payment().payOrderNo()).isEqualTo("PYO1");
        var cmd = ArgumentCaptor.forClass(CreateOrder.class);
        verify(api).create(eq("MALL"), eq("cred"), anyString(), cmd.capture());
        assertThat(cmd.getValue().terminalMethod()).isEqualTo("WALLET_QR");
        assertThat(JSON.valueToTree(cmd.getValue()).path("terminalMethod").asString()).isEqualTo("WALLET_QR");

        assertThat(port.create(wallet).rejectCode()).isEqualTo("PAY_CHANNEL_UNAVAILABLE");
    }

    /** 契约 §3.2：渠道交易号取顶层 channelTradeNo（蓝新 TradeNo），不取 attempts[].outTradeNo（发给蓝新的请求号） */
    @Test
    void query_maps_paid_order_with_channel_trade_no() {
        linked();
        var won = new AttemptView("PAY1", "REQ-TO-NEWEBPAY-1", "NEWEBPAY", "SUCCEEDED", 10000, "TWD", "ACCEPTED",
                "NEWEBPAY_POS_CARD_ONETIME");
        var paid = new OrderView("PYO1", "MALL_ORDER", "SO1", "TPA1", OWNER, "SUCCEEDED", 10000, "TWD", 10000,
                List.of(won), "NEWEBPAY_POS_CARD_ONETIME", null, null, null, null, "CH-TRADE-1", "P3-01");
        when(api.query(eq("MALL"), eq("cred"), anyString(), eq(new OrderQuery("MALL_ORDER", "PYO1", null, OWNER))))
                .thenReturn(PortResult.ok(paid)).thenReturn(PortResult.ok(view("SUCCEEDED", List.of(won))));

        var p = port.query("E1", "ST1", "PYO1", "TPA1").orElseThrow();

        assertThat(p.paid()).isTrue();
        assertThat(p.paidMinor()).isEqualTo(10000);
        assertThat(p.bizNo()).isEqualTo("SO1");
        assertThat(p.storeNo()).isEqualTo("ST1");
        assertThat(p.channelTradeNo()).isEqualTo("CH-TRADE-1");
        assertThat(p.terminalNo()).isEqualTo("P3-01");
        // 没有顶层字段的旧报文：不拿请求号顶替
        var legacy = port.query("E1", "ST1", "PYO1", "TPA1").orElseThrow();
        assertThat(legacy.channelTradeNo()).isNull();
        assertThat(legacy.terminalNo()).isNull();
    }

    @Test
    void query_without_pay_order_uses_attempt_no() {
        linked();
        when(api.query(eq("MALL"), eq("cred"), anyString(), eq(new OrderQuery("MALL_ORDER", null, "TPA1", OWNER))))
                .thenReturn(PortResult.ok(view("CREATED", List.of())));

        var p = port.query("E1", "ST1", null, "TPA1").orElseThrow();

        assertThat(p.payOrderNo()).isEqualTo("PYO1");
        assertThat(p.status()).isEqualTo("PENDING");
    }

    @Test
    void close_returns_closed_order_and_unknown_as_empty() {
        linked();
        when(api.close(eq("MALL"), eq("cred"), anyString(), eq(new CloseOrder("MALL_ORDER", "PYO1", null, OWNER))))
                .thenReturn(PortResult.ok(view("CLOSED", List.of())))
                .thenReturn(PortResult.rejected("PAY_ORDER_STATE", List.of()));

        assertThat(port.close("E1", "ST1", "PYO1", "TPA1").orElseThrow().status()).isEqualTo("CLOSED");
        assertThat(port.close("E1", "ST1", "PYO1", "TPA1")).isEmpty();
    }

    @Test
    void query_not_found_is_empty() {
        linked();
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()));

        assertThat(port.query("E1", "ST1", "PYO1", "TPA1")).isEmpty();
    }

    /** S-4：撤回没建成的单，near-pay 查无此单要明确回「没有」，不当成不可达 */
    @Test
    void close_not_found_is_reported_as_missing() {
        linked();
        when(api.close(eq("MALL"), eq("cred"), anyString(), eq(new CloseOrder("MALL_ORDER", null, "TPA1", OWNER))))
                .thenReturn(PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()));
        // 订单改造 C3：查不到再按另一种业务类型查一次，两种都没有才算没有
        when(api.close(eq("MALL"), eq("cred"), anyString(), eq(new CloseOrder("STORE_ORDER", null, "TPA1", OWNER))))
                .thenReturn(PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()));

        var p = port.close("E1", "ST1", null, "TPA1").orElseThrow();

        assertThat(p.missing()).isTrue();
        assertThat(p.paid()).isFalse();
        assertThat(p.outOrderNo()).isEqualTo("TPA1");
    }

    // ------------------------------------------------------------ 订单改造 C3：建单业务类型可配

    @Test
    void store_order_biz_type_is_sent_when_configured() {
        linked();
        var storeOrder = new AcquiringStoreTerminalPaymentPort(api, links, "MAIN", Map.of("MALL", "cred"), "STORE_ORDER");
        when(api.create(eq("MALL"), eq("cred"), anyString(), any())).thenReturn(PortResult.ok(view("CREATED", List.of())));

        storeOrder.create(create(10000));

        var cmd = ArgumentCaptor.forClass(CreateOrder.class);
        verify(api).create(eq("MALL"), eq("cred"), anyString(), cmd.capture());
        assertThat(cmd.getValue().bizType()).isEqualTo("STORE_ORDER");
        assertThat(cmd.getValue().bizNo()).as("bizNo 是门店订单号").isEqualTo("SO1");
    }

    /** 切到 STORE_ORDER 之前用 MALL_ORDER 建的尝试：先按 STORE_ORDER 查不到，再按 MALL_ORDER 查到 */
    @Test
    void attempts_created_before_the_switch_are_still_found_and_closed() {
        linked();
        var storeOrder = new AcquiringStoreTerminalPaymentPort(api, links, "MAIN", Map.of("MALL", "cred"), "STORE_ORDER");
        when(api.query(eq("MALL"), eq("cred"), anyString(), eq(new OrderQuery("STORE_ORDER", null, "TPA1", OWNER))))
                .thenReturn(PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()));
        when(api.query(eq("MALL"), eq("cred"), anyString(), eq(new OrderQuery("MALL_ORDER", null, "TPA1", OWNER))))
                .thenReturn(PortResult.ok(view("CREATED", List.of())));
        when(api.close(eq("MALL"), eq("cred"), anyString(), eq(new CloseOrder("STORE_ORDER", "PYO1", null, OWNER))))
                .thenReturn(PortResult.rejected("PAY_ORDER_NOT_FOUND", List.of()));
        when(api.close(eq("MALL"), eq("cred"), anyString(), eq(new CloseOrder("MALL_ORDER", "PYO1", null, OWNER))))
                .thenReturn(PortResult.ok(view("CLOSED", List.of())));

        assertThat(storeOrder.query("E1", "ST1", null, "TPA1").orElseThrow().payOrderNo()).isEqualTo("PYO1");
        assertThat(storeOrder.close("E1", "ST1", "PYO1", "TPA1").orElseThrow().status()).isEqualTo("CLOSED");
    }

    /** 查得到（或别的错误）就不再试另一种 */
    @Test
    void found_or_other_errors_do_not_try_the_other_type() {
        linked();
        when(api.query(eq("MALL"), eq("cred"), anyString(), eq(new OrderQuery("MALL_ORDER", "PYO1", null, OWNER))))
                .thenReturn(PortResult.ok(view("CREATED", List.of())));
        port.query("E1", "ST1", "PYO1", "TPA1");
        verify(api, org.mockito.Mockito.never()).query(any(), any(), any(),
                eq(new OrderQuery("STORE_ORDER", "PYO1", null, OWNER)));
    }

    @Test
    void unknown_biz_type_fails_at_startup() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new AcquiringStoreTerminalPaymentPort(api, links, "MAIN", Map.of("MALL", "cred"), "BIZ_COLLECT"))
                .isInstanceOf(IllegalStateException.class);
    }

    /** S-4：没登记的拒绝码不能经 ErrorCode.valueOf 变成 IllegalArgumentException（会被当成不可达） */
    @Test
    void unregistered_rejection_codes_become_pay_channel_unavailable() {
        linked();
        when(api.close(any(), any(), any(), any())).thenReturn(PortResult.rejected("TERMINAL_NOT_BOUND_X", List.of()));
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.rejected("SOMETHING_NEW", List.of()))
                .thenReturn(PortResult.rejected("PAY_FORBIDDEN", List.of()));

        assertThatThrownBy(() -> port.close("E1", "ST1", "PYO1", "TPA1")).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        assertThatThrownBy(() -> port.query("E1", "ST1", "PYO1", "TPA1")).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        assertThatThrownBy(() -> port.query("E1", "ST1", "PYO1", "TPA1")).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.PAY_FORBIDDEN);
    }

    /** S-6：查单返回 P3 字段（契约 §4.1）时原样带出；没返回时为空（OrderView 11 参构造即旧报文） */
    /** 06 号契约 §7.3：查单的 paymentMethod 原样带给交易域；旧查单没有该字段时为空 */
    @Test
    void query_carries_payment_method() throws Exception {
        linked();
        var wallet = new OrderView("PYO1", "MALL_ORDER", "SO1", "TPA1", OWNER, "SUCCEEDED", 10000, "TWD", 10000,
                List.of(), "NEWEBPAY_WALLET", null, null, 1_765_400_000_000L, 0L, "NW1", null, "APPLE_PAY", "WALLET_QR");
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.ok(wallet))
                .thenReturn(PortResult.ok(view("SUCCEEDED", List.of())));
        assertThat(port.query("E1", "ST1", "PYO1", "TPA1").orElseThrow().paymentMethod()).isEqualTo("APPLE_PAY");
        assertThat(port.query("E1", "ST1", "PYO1", "TPA1").orElseThrow().paymentMethod()).isNull();
        assertThat(JSON.readValue("{\"payOrderNo\":\"PYO1\",\"amountMinor\":1,\"paidMinor\":1,\"paymentMethod\":\"CARD_WEB\"}", OrderView.class)
                .paymentMethod()).isEqualTo("CARD_WEB");
    }

    @Test
    void query_carries_card_facts_when_near_pay_returns_them() {
        linked();
        var paid = new OrderView("PYO1", "MALL_ORDER", "SO1", "TPA1", OWNER, "PARTIALLY_REFUNDED", 10000, "TWD", 10000,
                List.of(), "NEWEBPAY_POS_CARD_ONETIME", "930412",
                new AcquiringOrderApi.CardView("VISA", "3294", "CHIP"), 1_765_400_000_000L, 300L);
        when(api.query(any(), any(), any(), any())).thenReturn(PortResult.ok(paid))
                .thenReturn(PortResult.ok(view("SUCCEEDED", List.of())));

        var p = port.query("E1", "ST1", "PYO1", "TPA1").orElseThrow();
        assertThat(p.paid()).isTrue();
        assertThat(p.orderStatus()).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(p.authCode()).isEqualTo("930412");
        assertThat(p.card()).isEqualTo(new ai.neargo.shop.spi.settle.StoreTerminalPaymentPort.Card("VISA", "3294", "CHIP"));
        assertThat(p.paidAt()).isEqualTo(1_765_400_000_000L);
        assertThat(p.refundedMinor()).isEqualTo(300L);

        var legacy = port.query("E1", "ST1", "PYO1", "TPA1").orElseThrow();
        assertThat(legacy.card()).isNull();
        assertThat(legacy.authCode()).isNull();
        assertThat(legacy.refundedMinor()).isNull();
        assertThat(JSON.readValue("{\"payOrderNo\":\"PYO1\",\"status\":\"SUCCEEDED\",\"amountMinor\":1,"
                + "\"paidMinor\":1,\"card\":{\"brand\":\"JCB\",\"last4\":\"0042\",\"entryMode\":\"SWIPE\","
                + "\"bin\":\"ignored\"},\"somethingNew\":1}", OrderView.class).card())
                .isEqualTo(new AcquiringOrderApi.CardView("JCB", "0042", "SWIPE"));
    }
}
