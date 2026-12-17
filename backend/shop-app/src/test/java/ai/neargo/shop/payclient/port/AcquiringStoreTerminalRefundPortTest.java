package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PaymentInternalApi;
import ai.neargo.shop.pay.client.PaymentInternalApi.PrepareRefund;
import ai.neargo.shop.pay.client.PaymentInternalApi.PreparedRefund;
import ai.neargo.shop.pay.client.PaymentInternalApi.RefundQuery;
import ai.neargo.shop.pay.client.PaymentInternalApi.RefundView;
import ai.neargo.shop.pay.client.PaymentInternalPaths;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort.Prepare;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort.Status;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** TDD-POS统一登录与角色权限 S-7：退款预建报文契约（06 号契约 §6.11，near-pay {@code /internal/pay/v1/refunds/prepare}）。 */
class AcquiringStoreTerminalRefundPortTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PaymentInternalApi api = mock(PaymentInternalApi.class);
    private final AcquiringStoreTerminalRefundPort port =
            new AcquiringStoreTerminalRefundPort(api, Map.of("MALL", "cred"));

    private static Prepare prepare(String kind, String approver) {
        return new Prepare("E1", "ST1", "PYO1", 30000, kind, "退货", "MA-CLK", approver, "TRA1");
    }

    @Test
    void prepare_sends_operator_approver_and_out_refund_no_as_mall() {
        when(api.prepareRefund(eq("MALL"), eq("cred"), anyString(), any())).thenReturn(
                PortResult.ok(new PreparedRefund("RF1", "RF1", "REFUND", true, 30000, 1_700_000_000_000L)));

        var p = port.prepare(prepare("AUTO", "MA-MGR"));

        var cmd = ArgumentCaptor.forClass(PrepareRefund.class);
        verify(api).prepareRefund(eq("MALL"), eq("cred"), anyString(), cmd.capture());
        JsonNode body = JSON.valueToTree(cmd.getValue());
        assertThat(body.path("payOrderNo").asString()).isEqualTo("PYO1");
        assertThat(body.path("amountMinor").asLong()).isEqualTo(30000);
        assertThat(body.path("kind").asString()).isEqualTo("AUTO");
        assertThat(body.path("reason").asString()).isEqualTo("退货");
        assertThat(body.path("operatorNo").asString()).isEqualTo("MA-CLK");
        assertThat(body.path("approverNo").asString()).isEqualTo("MA-MGR");
        assertThat(body.path("outRefundNo").asString()).isEqualTo("TRA1");
        assertThat(PaymentInternalPaths.REFUND_PREPARE).isEqualTo("/internal/pay/v1/refunds/prepare");

        assertThat(p.refundNo()).isEqualTo("RF1");
        assertThat(p.requestNo()).isEqualTo("RF1");
        assertThat(p.kind()).isEqualTo("REFUND");
        assertThat(p.needCard()).isTrue();
        assertThat(p.expireAt()).isEqualTo(Instant.ofEpochMilli(1_700_000_000_000L));
    }

    /** 扫码篇拒绝原因：near-pay 预建时先问渠道，蓝新请款前的部分退款 / 请款处理中带着原因码回 PAY_ORDER_STATE */
    @Test
    void a_channel_refusal_at_prepare_becomes_its_own_error_code() {
        when(api.prepareRefund(anyString(), anyString(), anyString(), any()))
                .thenReturn(PortResult.rejected("PAY_ORDER_STATE", List.of("PARTIAL_BEFORE_CAPTURE")));
        assertThatThrownBy(() -> port.prepare(prepare("AUTO", null))).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAY_REFUND_BEFORE_CAPTURE));
        when(api.prepareRefund(anyString(), anyString(), anyString(), any()))
                .thenReturn(PortResult.rejected("PAY_ORDER_STATE", List.of("CAPTURE_IN_PROGRESS")));
        assertThatThrownBy(() -> port.prepare(prepare("AUTO", null))).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAY_REFUND_CAPTURE_IN_PROGRESS));
        when(api.prepareRefund(anyString(), anyString(), anyString(), any()))
                .thenReturn(PortResult.rejected("PAY_ORDER_STATE", List.of("SUCCEEDED")));
        assertThatThrownBy(() -> port.prepare(prepare("AUTO", null))).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAY_ORDER_STATE));
    }

    @Test
    void contract_rejections_pass_through_and_other_codes_are_unknown() {
        for (var code : List.of(ErrorCode.PAY_ORDER_STATE, ErrorCode.PAY_REFUND_EXCEEDS, ErrorCode.PAY_APP_REFUND_LIMIT,
                ErrorCode.CONFLICT, ErrorCode.BAD_REQUEST)) {
            when(api.prepareRefund(anyString(), anyString(), anyString(), any()))
                    .thenReturn(PortResult.rejected(code.name(), List.of()));
            assertThatThrownBy(() -> port.prepare(prepare("AUTO", null)))
                    .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
        }
        // 契约外的码（含系统错误）：near-pay 可能已建成，当结果不明（非 BizException），调用方置 UNKNOWN 重发
        for (String other : List.of("PAY_SOMETHING_NEW", "SYSTEM_ERROR", "PAY_CHANNEL_UNAVAILABLE")) {
            when(api.prepareRefund(anyString(), anyString(), anyString(), any()))
                    .thenReturn(PortResult.rejected(other, List.of()));
            assertThatThrownBy(() -> port.prepare(prepare("AUTO", null))).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void a_reply_that_does_not_match_the_request_is_not_taken_as_prepared() {
        // 金额不符、显式 VOID 却回 REFUND：当结果不明（非 BizException），调用方置 UNKNOWN 再用同一号重发
        when(api.prepareRefund(anyString(), anyString(), anyString(), any())).thenReturn(
                PortResult.ok(new PreparedRefund("RF1", "RF1", "REFUND", true, 20000, 1L)));
        assertThatThrownBy(() -> port.prepare(prepare("AUTO", null))).isInstanceOf(IllegalStateException.class);
        when(api.prepareRefund(anyString(), anyString(), anyString(), any())).thenReturn(
                PortResult.ok(new PreparedRefund("RF1", "RF1", "REFUND", true, 30000, 1L)));
        assertThatThrownBy(() -> port.prepare(prepare("VOID", null))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void query_maps_status_and_not_found_is_empty() {
        when(api.queryRefund(eq("MALL"), eq("cred"), anyString(), any())).thenReturn(PortResult.ok(new RefundView("RF1",
                "PYO1", "REFUND", "PROCESSING", 30000L, "TWD", true, 1L, "MA-CLK", "MA-MGR", null, null, null, "MANUAL_CONFIRM")));
        assertThat(port.query("E1", "RF1", "TRA1")).contains(new Status("RF1", "PROCESSING", null, "MANUAL_CONFIRM"));
        var q = ArgumentCaptor.forClass(RefundQuery.class);
        verify(api).queryRefund(eq("MALL"), eq("cred"), anyString(), q.capture());
        assertThat(q.getValue()).isEqualTo(new RefundQuery("RF1", "TRA1"));
        assertThat(PaymentInternalPaths.REFUND_QUERY).isEqualTo("/internal/pay/v1/refunds/query");

        when(api.queryRefund(anyString(), anyString(), anyString(), any()))
                .thenReturn(PortResult.rejected("NOT_FOUND", List.of()));
        assertThat(port.query("E1", "RF1", "TRA1")).isEmpty();
        // 别的拒绝、单号对不上：不可用（抛），调用方不改本地状态
        when(api.queryRefund(anyString(), anyString(), anyString(), any()))
                .thenReturn(PortResult.rejected("BAD_REQUEST", List.of()));
        assertThatThrownBy(() -> port.query("E1", "RF1", "TRA1")).isInstanceOf(IllegalStateException.class);
        when(api.queryRefund(anyString(), anyString(), anyString(), any())).thenReturn(PortResult.ok(new RefundView("RF9",
                "PYO1", "REFUND", "SUCCEEDED", 30000L, "TWD", true, 1L, null, null, null, null, null, null)));
        assertThatThrownBy(() -> port.query("E1", "RF1", "TRA1")).isInstanceOf(IllegalStateException.class);
    }
}
