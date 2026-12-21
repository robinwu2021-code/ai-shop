package ai.neargo.shop.trade.job;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.trade.service.ManualServiceAdmissionService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import java.util.Set;

/**
 * 订单改造 V4：美业柜台结帐的门店订单付清（{@code STORE_ORDER_PAID}，caller=BEAUTY）→ 立刻推进那笔美业收款的库存确认，
 * 收款转 ADMITTED，美业工单的帐单随即显示已收（结清）。
 *
 * <p>提交后通知型（与餐饮的 {@code DiningPaidEventConsumer} 同一模式）：丢一次可以接受，
 * {@link ManualServiceAdmissionRecoveryJob} 照旧兜底；推进走同一条 {@code progress}，重复投递不重复扣库存。
 */
@Component
public class BeautyStoreOrderPaidConsumer extends PayloadOutboxConsumer {
    static final String STORE_ORDER_PAID = "STORE_ORDER_PAID";
    /** 订单领域 E4：退完 → 反转美业那笔收款（部分退款 full=false，不动它） */
    static final String STORE_ORDER_REFUNDED = "STORE_ORDER_REFUNDED";
    static final String BEAUTY = ai.neargo.shop.trade.order.StoreOrderValues.Caller.BEAUTY;

    private final ObjectProvider<ManualServiceAdmissionService> admissions;
    private final ObjectMapper json = new ObjectMapper();

    public BeautyStoreOrderPaidConsumer(ObjectProvider<ManualServiceAdmissionService> admissions) {
        this.admissions = admissions;
    }

    @Override public String handlerId() { return "beauty-store-order-paid"; }
    @Override public boolean afterCommitOnly() { return true; }
    @Override public Set<String> eventTypes() { return Set.of(STORE_ORDER_PAID, STORE_ORDER_REFUNDED); }
    @Override public boolean supports(String eventType) { return eventTypes().contains(eventType); }

    @Override
    protected void consume(String eventType, String body) {
        var payload = json.readTree(body);
        if (!BEAUTY.equals(payload.path("caller").asString(null))) return;
        String storeOrderNo = payload.path("storeOrderNo").asString(null);
        var service = admissions.getIfAvailable();
        if (storeOrderNo == null || service == null) return;
        if (STORE_ORDER_PAID.equals(eventType)) service.progressStoreOrder(storeOrderNo);
        else if (payload.path("full").asBoolean(false)) service.reverseRefundedStoreOrder(storeOrderNo);
    }
}
