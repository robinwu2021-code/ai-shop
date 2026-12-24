package ai.neargo.shop.promotion.event;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.promotion.service.TimesCardSaleService;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 付清后发次卡，退款后收次卡，没付款就取消的放开名额。事件只当触发，发几张、收几张按订单现状算。
 *
 * <p>发卡先取券号再开会员库事务，不能套在投递的事务里，所以走外部流程；重投按订单现状算，不会多发，失败一律可重试。
 */
@Component
public class TimesCardOrderConsumer extends PayloadOutboxConsumer {

    private static final Logger log = LoggerFactory.getLogger(TimesCardOrderConsumer.class);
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
    public boolean externalWorkflow() {
        return true;
    }

    @Override
    protected void consume(String eventType, String payload) {
        JsonNode event = json.readTree(payload);
        String orderNo = event.path(AFTER_SALE_REFUNDED.equals(eventType) ? "subOrderNo" : "storeOrderNo").asString();
        try {
            cards.sync(orderNo);
        } catch (RuntimeException failed) {
            log.warn("[次卡] 按订单发卡收卡失败，稍后重投 order={}", orderNo, failed);
            throw new RetryableOutboxException("TIMES_CARD_SYNC_FAILED");
        }
    }
}
