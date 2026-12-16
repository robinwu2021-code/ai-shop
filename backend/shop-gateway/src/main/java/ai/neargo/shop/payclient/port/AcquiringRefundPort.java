package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.pay.PaymentPort.InternalRefundCmd;
import ai.neargo.shop.spi.pay.PaymentPort.RefundHandle;
import ai.neargo.shop.spi.settle.OrdinaryRefundPort;
import ai.neargo.shop.spi.settle.RefundDispatchResult;
import ai.neargo.shop.spi.settle.RefundDispatchResult.DispatchStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 退款走 near-pay 收单库新链路 {@code POST /internal/pay/v1/refunds}，复用已有的 {@link PaymentPort#requestRefund}
 * （TDD-订单支付改走near-pay收单v2）。
 *
 * <p>near-pay 没有退款查询接口（G1），但按 {@code app + outRefundNo} 幂等：{@link #query} 用同一请求体重放，
 * 拿回同一笔退款的当前状态。业务拒绝是终态失败；传输异常照旧往上抛，由调用方按「不确定」恢复。
 */
@Component
@ConditionalOnProperty(name = "shop.pay.acquiring.mode", havingValue = "v2")
public class AcquiringRefundPort implements OrdinaryRefundPort {

    private static final Logger log = LoggerFactory.getLogger(AcquiringRefundPort.class);

    private final PaymentPort payments;

    public AcquiringRefundPort(PaymentPort payments) {
        this.payments = payments;
    }

    @Override
    public Receipt request(Execution execution) {
        return send(execution);
    }

    @Override
    public Receipt query(Execution execution) {
        return send(execution);
    }

    private Receipt send(Execution e) {
        var r = e.refund();
        // D2：端口里的原支付单号就是 near-pay 的 payOrderNo
        var cmd = new InternalRefundCmd(PaymentPort.MALL_ORDER, e.originOutTradeNo(), r.executionNo(), r.afterSaleNo(),
                r.amountMinor(), r.reason(), r.requestedBy() == null || r.requestedBy().isBlank() ? "system" : r.requestedBy());
        RefundDispatchResult outcome;
        try {
            outcome = outcome(r.executionNo(), payments.requestRefund(cmd));
        } catch (BizException rejected) {
            String code = rejected.errorCode() == null ? null : rejected.errorCode().name();
            log.warn("[acquiring] near-pay 拒绝退款 order={} execution={} code={}", e.orderNo(), r.executionNo(), code);
            outcome = new RefundDispatchResult(r.executionNo(), null, DispatchStatus.FAILED, code, false, null);
        }
        return new Receipt(e, outcome);
    }

    private static RefundDispatchResult outcome(String executionNo, RefundHandle h) {
        DispatchStatus status = switch (ai.neargo.shop.pay.client.RemoteRefundOutcome.of(h.status())) {
            case SUCCEEDED -> DispatchStatus.SUCCEEDED;
            case FAILED -> DispatchStatus.FAILED;
            case PROCESSING -> DispatchStatus.ACCEPTED;
        };
        return new RefundDispatchResult(executionNo, h.payRefundNo(), status, h.errorCode(),
                status == DispatchStatus.ACCEPTED, null);
    }
}
