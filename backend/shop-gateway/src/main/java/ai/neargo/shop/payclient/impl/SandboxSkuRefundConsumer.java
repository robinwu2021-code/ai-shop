package ai.neargo.shop.payclient.impl;

import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.idem.EventIdempotency;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Reconciles the completed refund against the original inventory record in the candidate store. */
@Component
@ConditionalOnProperty(name = "shop.pay.sandbox-sku.enabled", havingValue = "true")
final class SandboxSkuRefundConsumer implements OutboxConsumer {

    private static final String HANDLER = "sandbox-sku-refund-reconciliation";
    private final SandboxSkuSettlement settlements;
    private final EventIdempotency idempotency;
    private final ObjectMapper json;

    SandboxSkuRefundConsumer(SandboxSkuSettlement settlements, EventIdempotency idempotency, ObjectMapper json) {
        this.settlements = settlements;
        this.idempotency = idempotency;
        this.json = json;
    }

    @Override public String handlerId() { return HANDLER; }
    @Override public boolean supports(String eventType) { return SandboxSkuRefunded.TYPE.equals(eventType); }

    @Override
    public void consume(SysOutbox row) {
        var event = json.readValue(row.getPayload(), SandboxSkuRefunded.class);
        if (!row.getEventNo().equals(event.payRefundNo()) || !row.getAggregateId().equals(event.subOrderNo())) {
            throw new IllegalArgumentException("Refund event identity mismatch");
        }
        idempotency.once(row.getEventNo(), HANDLER, () -> {
            if (!settlements.refundRecorded(event)) throw new IllegalStateException("Missing original refund inventory evidence");
        });
    }
}
