package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.promotion.service.PlatformSubsidyService;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 付清、退款、取消后核对这一单的平台补贴（TDD-平台补贴随结算单补给商家 §2.2）。
 *
 * <p>事件只当触发，金额按订单现状算，所以重复投递、先退款后付清都不影响结果。
 */
@Component
public class PlatformSubsidyEventConsumer extends PayloadOutboxConsumer {
    static final String PAID = "STORE_ORDER_PAID";
    static final String CANCELLED = "STORE_ORDER_CANCELLED";
    static final String STORE_REFUNDED = "STORE_ORDER_REFUNDED";
    static final String AFTER_SALE_REFUNDED = "AFTER_SALE_REFUNDED";
    private static final Set<String> TYPES = Set.of(PAID, CANCELLED, STORE_REFUNDED, AFTER_SALE_REFUNDED);

    private final PlatformSubsidyService subsidies;
    private final ObjectMapper json;

    public PlatformSubsidyEventConsumer(PlatformSubsidyService subsidies, ObjectMapper json) {
        this.subsidies = subsidies;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "platform-subsidy";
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
        boolean afterSale = AFTER_SALE_REFUNDED.equals(eventType);
        subsidies.reconcile(event.path(afterSale ? "subOrderNo" : "storeOrderNo").asString(),
                event.path(afterSale ? "afterSaleNo" : "refundNo").asString(null));
    }
}
