package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.food.service.impl.DiningOrderServiceImpl;
import ai.neargo.shop.food.service.impl.DiningTransactionRecoveryServiceImpl;
import ai.neargo.shop.spi.trade.StoreOrderEvent;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;

/**
 * 门店订单已付（{@code SUB_ORDER_PAID}）→ 立刻受理餐饮结账、下达制作（契约 §6.2、§八）。
 *
 * <p>提交后通知型：丢一次可以接受，{@code DiningTransactionRecoveryJob} 的轮询照旧兜底；
 * 所以不让这个事件因餐饮而落发件箱。受理走与轮询同一租约、同一条 {@code recoverOriginal}，重复投递不会重复出菜。
 * 只在本进程持有餐饮结账（嵌入部署）时生效；独立部署的餐饮服务收不到核心事件，仍靠轮询。
 */
public class DiningPaidEventConsumer extends PayloadOutboxConsumer {
    static final String SUB_ORDER_PAID = "SUB_ORDER_PAID";
    /** 订单改造 K5：门店订单付清，带 caller；只认餐饮的单。SUB_ORDER_PAID 留到所有发布方都改完（K7） */
    static final String STORE_ORDER_PAID = "STORE_ORDER_PAID";
    /** 订单改造 V2：后付结帐建的门店订单取消 → 结帐单 CANCELLED、这桌照常用餐（同样只认餐饮的单） */
    static final String STORE_ORDER_CANCELLED = "STORE_ORDER_CANCELLED";
    static final String FOOD = "FOOD";

    private final ObjectProvider<DiningTransactionRecoveryService> recovery;
    private final ObjectMapper json;

    public DiningPaidEventConsumer(ObjectProvider<DiningTransactionRecoveryService> recovery, ObjectMapper json) {
        this.recovery = recovery;
        this.json = json;
    }

    @Override public String handlerId() { return "food-dining-paid"; }
    @Override public boolean afterCommitOnly() { return true; }
    @Override public Set<String> eventTypes() { return Set.of(SUB_ORDER_PAID, STORE_ORDER_PAID, STORE_ORDER_CANCELLED); }
    @Override public boolean supports(String eventType) { return eventTypes().contains(eventType); }

    @Override
    protected void consume(String eventType, String body) {
        if (!(recovery.getIfAvailable() instanceof DiningTransactionRecoveryServiceImpl local)) return;
        if (SUB_ORDER_PAID.equals(eventType)) {
            var payload = json.readTree(body);
            accept(local, payload.path("entityNo").asString(null), payload.path("subOrderNo").asString(null), null);
            return;
        }
        // 别的行业的单不碰；同一张单两个事件都到时 recoverPaid 按租约去重，不会重复出菜
        // 店员撤单的原因是店员自己填的，看零售写明的「取消」；到期关单写的是 TIMEOUT
        StoreOrderEvent.ofCaller(json, body, FOOD).ifPresent(event -> accept(local, event.entityNo(), event.storeOrderNo(),
                !STORE_ORDER_CANCELLED.equals(eventType) ? null
                        : "CANCEL".equals(event.event()) ? DiningOrderServiceImpl.STAFF_CANCEL_REASON : event.reason()));
    }

    private static void accept(DiningTransactionRecoveryServiceImpl local, String entity, String storeOrder,
            String cancelReason) {
        local.recoverPaid(entity, storeOrder);
        // 先付堂食待付批次：零售已付（当面收、扫店员的码，没有结帐单）就受理；没付就被关单就作废，不等下一轮轮询
        local.reconcileStoreOrder(entity, storeOrder, cancelReason);
    }
}
