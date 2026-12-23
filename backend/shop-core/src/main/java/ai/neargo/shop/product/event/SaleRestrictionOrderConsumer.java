package ai.neargo.shop.product.event;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 没付款就取消或超时关掉的单，把占的限量还回去（TDD-限量与临时停售 §2.5 K4）。
 * 付款之后退款的不还：限量代表当天能供多少，退掉的不会变回一份。
 */
@Component
public class SaleRestrictionOrderConsumer extends PayloadOutboxConsumer {

    private static final String STORE_ORDER_CANCELLED = "STORE_ORDER_CANCELLED";

    private final SaleRestrictionPort restrictions;
    private final ObjectMapper json;

    public SaleRestrictionOrderConsumer(SaleRestrictionPort restrictions, ObjectMapper json) {
        this.restrictions = restrictions;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "sale-restriction-release";
    }

    @Override
    public Set<String> eventTypes() {
        return Set.of(STORE_ORDER_CANCELLED);
    }

    @Override
    public boolean supports(String eventType) {
        return STORE_ORDER_CANCELLED.equals(eventType);
    }

    @Override
    protected void consume(String eventType, String payload) {
        restrictions.release(json.readTree(payload).path("storeOrderNo").asString());
    }
}
