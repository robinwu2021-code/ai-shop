package ai.neargo.shop.promotion.event;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.promotion.service.TimesCardSaleService;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 付清后发次卡，退款后收次卡，没付款就取消的放开名额。事件只当触发，发几张、收几张按订单现状算。 */
@Component
public class TimesCardOrderConsumer extends PayloadOutboxConsumer {

    private static final String AFTER_SALE_REFUNDED = "AFTER_SALE_REFUNDED";
    private static final Set<String> TYPES = Set.of("STORE_ORDER_PAID", "STORE_ORDER_CANCELLED",
            "STORE_ORDER_REFUNDED", AFTER_SALE_REFUNDED);

    private final TimesCardSaleService cards;
    private final ObjectMapper json;

    public TimesCardOrderConsumer(TimesCardSaleService cards, ObjectMapper json) {
        this.cards = cards;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "times-card-sale";
    }

    @Override
    public Set<String> eventTypes() {
        return TYPES;
    }

    @Override
    public boolean supports(String eventType) {
        return TYPES.contains(eventType);
    }

    @Override
    protected void consume(String eventType, String payload) {
        JsonNode event = json.readTree(payload);
        cards.sync(event.path(AFTER_SALE_REFUNDED.equals(eventType) ? "subOrderNo" : "storeOrderNo").asString());
    }
}
