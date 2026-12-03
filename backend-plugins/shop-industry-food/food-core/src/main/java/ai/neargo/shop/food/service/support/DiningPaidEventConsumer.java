package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.food.service.impl.DiningTransactionRecoveryServiceImpl;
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
public class DiningPaidEventConsumer implements OutboxConsumer {
    static final String SUB_ORDER_PAID = "SUB_ORDER_PAID";

    private final ObjectProvider<DiningTransactionRecoveryService> recovery;
    private final ObjectMapper json;

    public DiningPaidEventConsumer(ObjectProvider<DiningTransactionRecoveryService> recovery, ObjectMapper json) {
        this.recovery = recovery;
        this.json = json;
    }

    @Override public String handlerId() { return "food-dining-paid"; }
    @Override public boolean afterCommitOnly() { return true; }
    @Override public Set<String> eventTypes() { return Set.of(SUB_ORDER_PAID); }
    @Override public boolean supports(String eventType) { return SUB_ORDER_PAID.equals(eventType); }

    @Override
    public void consume(SysOutbox event) {
        if (!(recovery.getIfAvailable() instanceof DiningTransactionRecoveryServiceImpl local)) return;
        var payload = json.readTree(event.getPayload());
        var entity = payload.path("entityNo").asString(null);
        var storeOrder = payload.path("subOrderNo").asString(null);
        local.recoverPaid(entity, storeOrder);
    }
}
