package ai.neargo.shop.food.event;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.svc.client.ServiceCallException;

import tools.jackson.databind.ObjectMapper;


/** Dispatches original kitchen facts. Paper tickets come back when food joins the print center (D4 E1). */
public class DiningKitchenAcceptedConsumer implements OutboxHandler {
    private final KitchenTaskService kitchen;
    private final ObjectMapper json;

    public DiningKitchenAcceptedConsumer(KitchenTaskService kitchen, ObjectMapper json) {
        this.kitchen = kitchen;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return FoodOutboxRouting.KITCHEN_ACCEPTED_HANDLER;
    }

    @Override
    public boolean externalWorkflow() {
        return true;
    }

    @Override
    public boolean supports(String type) {
        return "DINING_ORDER_ACCEPTED".equals(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope event) {
        if (!supports(event.eventType()))
            throw new IllegalArgumentException("Unexpected kitchen event");
        var accepted = json.readValue(event.payload(), DiningOrderAccepted.class);
        if (!"FOOD_BATCH".equals(event.aggregateType())
                || !accepted.batchNo().equals(event.aggregateId())
                || event.eventNo() == null
                || accepted.acceptedAt() == null) {
            throw new IllegalStateException("Invalid original accepted event");
        }
        try {
            // accepted() durably replays the original MAKE ticket; scheduled batches wait for their intent.
            kitchen.accepted(
                    accepted.entityNo(), accepted.storeNo(), accepted.batchNo(), event.eventNo());
            return DeliveryResult.sent();
        } catch (ServiceCallException failure) {
            // accepted() is keyed by the original event, so transport uncertainty is safe to replay.
            var retry = new RetryableOutboxException("Original kitchen workflow transport unavailable");
            retry.initCause(failure);
            throw retry;
        }
    }
}
