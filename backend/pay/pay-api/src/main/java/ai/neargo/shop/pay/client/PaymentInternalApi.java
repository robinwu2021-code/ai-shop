package ai.neargo.shop.pay.client;

import ai.neargo.shop.spi.pay.InternalHeaders;
import ai.neargo.shop.spi.pay.PaymentPort.InternalCreatePaymentCmd;
import ai.neargo.shop.spi.pay.PaymentPort.InternalRefundCmd;
import ai.neargo.shop.spi.pay.PaymentPort.PaymentHandle;
import ai.neargo.shop.spi.pay.PaymentPort.RefundHandle;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.PostExchange;

/** {@link PaymentInternalPaths} 的 Http Interface。调用方身份逐次放在头里（同一进程替商城与餐饮各调各的） */
public interface PaymentInternalApi {

    // 每个方法的 source = CallSourceCodec 编好的来源头：命令对象里的来源不进请求体（PaymentPort M2.2），只走这个头

    @PostExchange(PaymentInternalPaths.PAYMENTS)
    PortResult<PaymentHandle> createPayment(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                            @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                            @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                            @RequestBody InternalCreatePaymentCmd cmd);

    @PostExchange(PaymentInternalPaths.PAYMENT_QUERY)
    PortResult<PaymentHandle> queryPayment(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                           @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                           @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                           @RequestBody Query query);

    @PostExchange(PaymentInternalPaths.PAYMENT_CLOSE)
    PortResult<PaymentHandle> closePayment(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                           @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                           @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                           @RequestBody Close close);

    @PostExchange(PaymentInternalPaths.REFUNDS)
    PortResult<RefundHandle> requestRefund(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                           @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                           @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                           @RequestBody InternalRefundCmd cmd);

    @PostExchange(PaymentInternalPaths.REFUND_PREPARE)
    PortResult<PreparedRefund> prepareRefund(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                             @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                             @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                             @RequestBody PrepareRefund cmd);

    @PostExchange(PaymentInternalPaths.REFUND_QUERY)
    PortResult<RefundView> queryRefund(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                       @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                       @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                       @RequestBody RefundQuery query);

    record RefundQuery(String refundNo, String outRefundNo) {
    }

    /**
     * near-pay {@code RefundView}；{@code status}：PREPARED / EXPIRED / PROCESSING / SUCCEEDED / FAILED / REJECTED。
     * {@code failCode}：失败时渠道给的原因码（如 {@code REFUND:1163}）；{@code pendingReason}：处理中的子原因，
     * {@code MANUAL_CONFIRM} 待人工确认。
     */
    record RefundView(String refundNo, String payOrderNo, String kind, String status, Long amountMinor, String currency,
                      Boolean needCard, Long expireAt, String operator, String approver, String executedBy,
                      Long executedAt, String failCode, String pendingReason) {
    }

    /** near-pay {@code TerminalPayViews.PrepareRefundReq}；{@code kind} 为 AUTO / VOID / REFUND，{@code approverNo} 可空 */
    record PrepareRefund(String payOrderNo, long amountMinor, String kind, String reason, String operatorNo,
                         String approverNo, String outRefundNo) {
    }

    /** near-pay {@code PrepareRefundView}：{@code requestNo} 等于 {@code refundNo}；{@code expireAt} 为毫秒时间戳 */
    record PreparedRefund(String refundNo, String requestNo, String kind, boolean needCard, long amountMinor,
                          long expireAt) {
    }

    record Query(String bizType, String payOrderNo) {
    }

    record Close(String bizType, String outOrderNo, String reason) {
    }
}
