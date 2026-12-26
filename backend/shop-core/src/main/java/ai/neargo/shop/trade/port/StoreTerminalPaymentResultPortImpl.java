package ai.neargo.shop.trade.port;

import ai.neargo.shop.job.RecoveryBatch.Tally;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import org.springframework.stereotype.Component;

/** {@link StoreTerminalPaymentResultPort} 的薄转发：结果推送（网关）与补偿任务经 spi 进交易域。 */
@Component
public class StoreTerminalPaymentResultPortImpl implements StoreTerminalPaymentResultPort {

    private final StoreTerminalPaymentService service;
    private final StoreTerminalRefundService refunds;
    private final StoreOrderRefundService orderRefunds;

    public StoreTerminalPaymentResultPortImpl(StoreTerminalPaymentService service, StoreTerminalRefundService refunds,
                                              StoreOrderRefundService orderRefunds) {
        this.service = service;
        this.refunds = refunds;
        this.orderRefunds = orderRefunds;
    }

    @Override
    public Outcome apply(String attemptNo, String eventId, PaidFacts pushed) {
        return service.apply(attemptNo, eventId, pushed);
    }

    @Override
    public Outcome closed(String attemptNo, String eventId) {
        return service.closed(attemptNo, eventId);
    }

    @Override
    public Outcome refunded(String attemptNo, String eventId, RefundFacts refund) {
        Outcome outcome = service.refunded(attemptNo, eventId, refund);
        // 终端退款申请（S-7）按 near-pay 退款单号跟上；不是本端申请的退款（如运营端发起）不受影响
        if (outcome == Outcome.APPLIED || outcome == Outcome.DUPLICATE) refunds.succeeded(refund.refundNo());
        return outcome;
    }

    @Override
    public Tally reconcile(int limit) {
        var paid = service.reconcile(limit);
        var terminal = refunds.reconcile(limit);
        var orders = orderRefunds.reconcile(limit);
        return new Tally(paid.done() + terminal.done() + orders.done(),
                paid.pending() + terminal.pending() + orders.pending(),
                paid.failed() + terminal.failed() + orders.failed());
    }
}
