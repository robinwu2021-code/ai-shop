package ai.neargo.shop.beauty.job;

import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.event.PayloadOutboxConsumer;

import tools.jackson.databind.ObjectMapper;

import java.util.Set;

/**
 * 零售门店订单事件 → 美业送审行（TDD-美业结账改走零售门店订单 S4、规则 4、6、7）：已付、取消、退款都交给
 * {@link StoreSaleCheckout}，只认 {@code caller=BEAUTY} 的单；找不到送审行（旧 V4 单）由它忽略。
 *
 * <p>提交后通知型：丢一次可以接受——开工闸门按需向零售查、{@code BeautyStoreSaleRecoveryJob} 定时刷新待付单，都能补上。
 * 载荷按字段名读（{@code OrderEvents.StoreOrderPaid/Cancelled/Refunded}），交易进度只前进，重复投递无害。
 */
public class BeautyStoreOrderEventConsumer extends PayloadOutboxConsumer {
    static final String STORE_ORDER_PAID = "STORE_ORDER_PAID";
    static final String STORE_ORDER_CANCELLED = "STORE_ORDER_CANCELLED";
    static final String STORE_ORDER_REFUNDED = "STORE_ORDER_REFUNDED";
    private static final Set<String> TYPES = Set.of(STORE_ORDER_PAID, STORE_ORDER_CANCELLED, STORE_ORDER_REFUNDED);

    private final StoreSaleCheckout checkout;
    private final ObjectMapper json;

    public BeautyStoreOrderEventConsumer(StoreSaleCheckout checkout, ObjectMapper json) {
        this.checkout = checkout;
        this.json = json;
    }

    @Override public String handlerId() { return "beauty-store-sale"; }
    @Override public boolean afterCommitOnly() { return true; }
    @Override public Set<String> eventTypes() { return TYPES; }
    @Override public boolean supports(String eventType) { return TYPES.contains(eventType); }

    @Override
    protected void consume(String eventType, String body) {
        var payload = json.readTree(body);
        // 别的行业（餐饮、零售）的单不碰
        if (!StoreSaleCheckout.CALLER.equals(payload.path("caller").asString(null))) return;
        String entity = payload.path("entityNo").asString(null);
        String storeOrder = payload.path("storeOrderNo").asString(null);
        switch (eventType) {
            case STORE_ORDER_PAID -> checkout.onPaid(entity, storeOrder, payload.path("payAmount").asLong());
            case STORE_ORDER_CANCELLED -> checkout.onCancelled(entity, storeOrder);
            case STORE_ORDER_REFUNDED -> checkout.onRefunded(entity, storeOrder, payload.path("full").asBoolean());
            default -> { }
        }
    }
}
