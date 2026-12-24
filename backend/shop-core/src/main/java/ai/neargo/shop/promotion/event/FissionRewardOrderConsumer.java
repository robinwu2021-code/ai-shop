package ai.neargo.shop.promotion.event;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.promotion.service.FissionRewardService;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 好友首单的付清与整单退款 → 邀请奖进度。线上、柜台、餐饮、美业付清都发 {@code STORE_ORDER_PAID}。
 *
 * <p>退款可能先于付清被处理，所以先按退款事件里的付清信息记上这一单，再判退款。
 */
@Component
public class FissionRewardOrderConsumer extends PayloadOutboxConsumer {

    private static final String PAID = "STORE_ORDER_PAID";
    private static final String STORE_REFUNDED = "STORE_ORDER_REFUNDED";
    private static final String AFTER_SALE_REFUNDED = "AFTER_SALE_REFUNDED";
    private static final Set<String> TYPES = Set.of(PAID, STORE_REFUNDED, AFTER_SALE_REFUNDED);

    private final FissionRewardService rewards;
    private final ObjectMapper json;

    public FissionRewardOrderConsumer(FissionRewardService rewards, ObjectMapper json) {
        this.rewards = rewards;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "fission-reward-order";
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
        String userNo = event.path("userNo").asString(null);
        String orderNo = event.path(AFTER_SALE_REFUNDED.equals(eventType) ? "subOrderNo" : "storeOrderNo").asString(null);
        if (userNo == null || orderNo == null) {
            return;   // 散客没有顾客号
        }
        long paidAt = event.path("paidAt").asLong(0);
        if (paidAt > 0) {
            rewards.onOrderPaid(userNo, orderNo, paidAt);
        }
        if (!PAID.equals(eventType) && event.path("full").asBoolean(false)) {
            rewards.onOrderFullyRefunded(userNo, orderNo);
        }
    }
}
