package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PaymentInternalApi;
import ai.neargo.shop.pay.client.PaymentInternalApi.PrepareRefund;
import ai.neargo.shop.pay.client.PaymentInternalApi.PreparedRefund;
import ai.neargo.shop.pay.client.PaymentInternalApi.RefundQuery;
import ai.neargo.shop.pay.client.PaymentInternalApi.RefundView;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.payclient.nearpay.NearPayClients;
import ai.neargo.shop.spi.pay.CallSourceCodec;
import ai.neargo.shop.spi.pay.CallSources;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 终端退款预建走 near-pay 内部接口 {@code /internal/pay/v1/refunds/prepare}（06 号契约 §6.11），调用方凭证 MALL
 * （与终端收款同一调用方，{@link AcquiringStoreTerminalPaymentPort}）。
 *
 * <p>契约列明的拒绝码 PAY_ORDER_STATE（70085）、PAY_REFUND_EXCEEDS（70086）、PAY_APP_REFUND_LIMIT（70092）、
 * PAY_REFUND_OPERATOR_REQUIRED（本端总带 operatorNo，不应出现）、CONFLICT、BAD_REQUEST 原样透出，调用方置 FAILED；
 * 其余码（含系统错误）near-pay 那边可能已建成，按结果不明抛普通异常，调用方置 UNKNOWN 用同一 outRefundNo 重发。
 */
@Component
@ConditionalOnProperty(name = "shop.pay.acquiring.mode", havingValue = "v2")
public class AcquiringStoreTerminalRefundPort implements StoreTerminalRefundPort {

    private static final Logger log = LoggerFactory.getLogger(AcquiringStoreTerminalRefundPort.class);
    private static final Set<String> KINDS = Set.of("VOID", "REFUND");
    private static final String NOT_FOUND = "NOT_FOUND";
    /** 06 号契约 §6.11 列明的预建拒绝 */
    private static final Map<String, ErrorCode> REJECTIONS = Map.of(
            "PAY_ORDER_STATE", ErrorCode.PAY_ORDER_STATE,
            "PAY_REFUND_EXCEEDS", ErrorCode.PAY_REFUND_EXCEEDS,
            "PAY_APP_REFUND_LIMIT", ErrorCode.PAY_APP_REFUND_LIMIT,
            "PAY_REFUND_OPERATOR_REQUIRED", ErrorCode.PAY_REFUND_OPERATOR_REQUIRED,
            "CONFLICT", ErrorCode.CONFLICT,
            "BAD_REQUEST", ErrorCode.BAD_REQUEST);
    /** near-pay 预建时先问渠道（扫码篇 NP-10）：PAY_ORDER_STATE 的参数是渠道拒绝码，翻成店员看得懂的错误 */
    static final Map<String, ErrorCode> CHANNEL_REFUSALS = Map.of(
            "PARTIAL_BEFORE_CAPTURE", ErrorCode.PAY_REFUND_BEFORE_CAPTURE,
            "CAPTURE_IN_PROGRESS", ErrorCode.PAY_REFUND_CAPTURE_IN_PROGRESS);

    private final PaymentInternalApi api;
    private final Map<String, String> credentials;

    @Autowired
    public AcquiringStoreTerminalRefundPort(PaymentInternalApi api, Environment env) {
        this(api, NearPayClients.credentials(env));
    }

    AcquiringStoreTerminalRefundPort(PaymentInternalApi api, Map<String, String> credentials) {
        this.api = api;
        this.credentials = credentials;
    }

    @Override
    public Prepared prepare(Prepare cmd) {
        String app = AcquiringCallers.appOf(PaymentPort.MALL_ORDER);
        String credential = AcquiringCallers.credential(credentials, app);
        String source = CallSourceCodec.encode(CallSources.current());
        var body = new PrepareRefund(cmd.payOrderNo(), cmd.amountMinor(), cmd.kind(), cmd.reason(), cmd.operatorNo(),
                cmd.approverNo(), cmd.outRefundNo());
        PortResult<PreparedRefund> r = ServiceCalls.call(ServiceName.PAY,
                () -> api.prepareRefund(app, credential, source, body));
        if (r.errorCode() != null) {
            // 只有契约列明的拒绝才算「明确没建成」；别的码（含系统错误）near-pay 那边可能已建成，按结果不明交给重发
            ErrorCode rejected = REJECTIONS.get(r.errorCode());
            if (rejected == null) {
                log.warn("[terminal-refund] near-pay 预建回了契约外的错误码，按结果不明 out={} code={}", cmd.outRefundNo(),
                        r.errorCode());
                throw new IllegalStateException("PAY_REFUND_PREPARE_" + r.errorCode());
            }
            throw BizException.of(CHANNEL_REFUSALS.getOrDefault(rejected == ErrorCode.PAY_ORDER_STATE && r.args() != null
                    && !r.args().isEmpty() ? r.args().getFirst() : "", rejected));
        }
        PreparedRefund v = r.value();
        // 应答对不上请求（金额、方式、缺单号）：当结果不明，不落 PREPARED
        if (v == null || v.refundNo() == null || v.refundNo().isBlank() || v.amountMinor() != cmd.amountMinor()
                || !KINDS.contains(v.kind()) || !"AUTO".equals(cmd.kind()) && !cmd.kind().equals(v.kind())) {
            throw new IllegalStateException("PAY_REMOTE_REFERENCE_CONFLICT");
        }
        return new Prepared(v.refundNo(), v.requestNo() == null ? v.refundNo() : v.requestNo(), v.kind(),
                v.needCard(), v.amountMinor(), Instant.ofEpochMilli(v.expireAt()));
    }

    /**
     * near-pay {@code /internal/pay/v1/refunds/query}（按调用方范围）。NOT_FOUND 回空，由调用方按时限收尾；
     * 回来的退款单号与所查不符时当不可用（抛异常），不改本地状态。
     */
    @Override
    public Optional<Status> query(String entityNo, String refundNo, String outRefundNo) {
        String app = AcquiringCallers.appOf(PaymentPort.MALL_ORDER);
        String credential = AcquiringCallers.credential(credentials, app);
        String source = CallSourceCodec.encode(CallSources.current());
        var q = new RefundQuery(refundNo, outRefundNo);
        PortResult<RefundView> r = ServiceCalls.call(ServiceName.PAY, () -> api.queryRefund(app, credential, source, q));
        if (NOT_FOUND.equals(r.errorCode())) return Optional.empty();
        if (r.errorCode() != null) {
            log.warn("[terminal-refund] near-pay 查退款被拒 out={} code={}", outRefundNo, r.errorCode());
            throw new IllegalStateException("PAY_REFUND_QUERY_" + r.errorCode());
        }
        RefundView v = r.value();
        if (v == null || v.refundNo() == null || refundNo != null && !refundNo.equals(v.refundNo())) {
            throw new IllegalStateException("PAY_REMOTE_REFERENCE_CONFLICT");
        }
        return Optional.of(new Status(v.refundNo(), v.status()));
    }
}
