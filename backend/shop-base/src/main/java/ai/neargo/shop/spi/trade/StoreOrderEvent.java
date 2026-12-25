package ai.neargo.shop.spi.trade;

import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 门店订单事件（{@code STORE_ORDER_PAID / CANCELLED / REFUNDED}，载荷见 {@link OrderEvents}）在行业侧的读法：
 * 先看是不是自己行业的单，再按字段名读。缺的文字字段为 {@code null}，缺的数为 0。
 *
 * <p>只管过滤与读取。必达还是提交后通知、要不要挂起发件箱的事务，由各消费者自己定。
 */
public final class StoreOrderEvent {

    private final JsonNode payload;

    private StoreOrderEvent(JsonNode payload) {
        this.payload = payload;
    }

    /** 不是 {@code caller} 这个行业的单回空，别的字段一概不读。 */
    public static Optional<StoreOrderEvent> ofCaller(ObjectMapper json, String body, String caller) {
        var payload = json.readTree(body);
        return caller.equals(payload.path("caller").asString(null))
                ? Optional.of(new StoreOrderEvent(payload)) : Optional.empty();
    }

    public String entityNo() { return text("entityNo"); }
    public String storeNo() { return text("storeNo"); }
    public String storeOrderNo() { return text("storeOrderNo"); }
    public String userNo() { return text("userNo"); }
    public String currency() { return text("currency"); }

    /** 已付：实付金额 */
    public long payAmount() { return payload.path("payAmount").asLong(); }

    /** 已取消：怎么取消的（店员取消、到期关单……）与填写的原因 */
    public String event() { return text("event"); }
    public String reason() { return text("reason"); }

    /** 已退款：本次金额、累计金额、是否退完 */
    public String refundNo() { return text("refundNo"); }
    public String refundOrderNo() { return text("refundOrderNo"); }
    public long refundMinor() { return payload.path("refundMinor").asLong(); }
    public long refundedMinorTotal() { return payload.path("refundedMinorTotal").asLong(); }
    public boolean full() { return payload.path("full").asBoolean(); }

    private String text(String field) {
        return payload.path(field).asString(null);
    }
}
