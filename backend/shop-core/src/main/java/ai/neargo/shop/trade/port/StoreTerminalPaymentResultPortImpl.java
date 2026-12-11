package ai.neargo.shop.trade.port;

import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import org.springframework.stereotype.Component;

/** {@link StoreTerminalPaymentResultPort} 的薄转发：结果推送（网关）与补偿任务经 spi 进交易域。 */
@Component
public class StoreTerminalPaymentResultPortImpl implements StoreTerminalPaymentResultPort {

    private final StoreTerminalPaymentService service;

    public StoreTerminalPaymentResultPortImpl(StoreTerminalPaymentService service) {
        this.service = service;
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
        return service.refunded(attemptNo, eventId, refund);
    }

    @Override
    public int reconcile(int limit) {
        return service.reconcile(limit);
    }
}
