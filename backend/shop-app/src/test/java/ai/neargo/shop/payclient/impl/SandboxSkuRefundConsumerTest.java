package ai.neargo.shop.payclient.impl;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.idem.EventIdempotency;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SandboxSkuRefundConsumerTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final SandboxSkuSettlement settlement = mock(SandboxSkuSettlement.class);
    private final EventIdempotency once = mock(EventIdempotency.class);
    private final SandboxSkuRefundConsumer consumer = new SandboxSkuRefundConsumer(settlement, once, json);
    private final SandboxSkuRefunded refund = new SandboxSkuRefunded("S", "O", "SUB", "P", "R");

    private SysOutbox message(String eventNo, String subOrderNo) {
        var row = new SysOutbox();
        row.setEventType(refund.eventType());
        row.setEventNo(eventNo);
        row.setAggregateId(subOrderNo);
        row.setPayload(json.writeValueAsString(refund));
        return row;
    }

    @Test
    void rejectsBothIdentityMismatchesBeforeMarkingConsumed() {
        assertThatThrownBy(() -> consumer.consume(message("other", "SUB")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> consumer.consume(message("R", "other")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(once, settlement);
    }

    @Test
    void missingEvidenceFailsInsideTheIdempotentAction() {
        when(once.once(eq("R"), eq("sandbox-sku-refund-reconciliation"), any())).thenAnswer(call -> {
            call.getArgument(2, Runnable.class).run();
            return true;
        });
        assertThatThrownBy(() -> consumer.consume(message("R", "SUB")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("inventory evidence");
        verify(settlement).refundRecorded(refund);
    }
}
