package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.service.impl.FoodPrintServiceImpl;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import tools.jackson.databind.ObjectMapper;

/**
 * 打印一侧收事件（TDD-餐饮点餐事件与旁路 P2a）：受理一批 → 按工位冻结出品单；后付结帐付清 → 冻结结帐单。
 *
 * <p>与出品同时收到受理事件：出品单还没建好就交回发件箱稍后重试。冻结按来源去重，重复投递不会多出一张。
 * 只在嵌入部署且开了打印中心时装配；独立部署不注册这个消费者，事件照旧只归档。
 */
public class FoodPrintConsumer implements OutboxHandler {
    public static final String HANDLER = "food-print-v1";
    private static final String ACCEPTED = "DINING_ORDER_ACCEPTED";

    private final FoodPrintServiceImpl prints;
    private final ObjectMapper json;

    public FoodPrintConsumer(FoodPrintServiceImpl prints, ObjectMapper json) {
        this.prints = prints;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return HANDLER;
    }

    /** 写的是行业库的打印事实，不在发件箱的事务里，靠来源去重保证重放安全。 */
    @Override
    public boolean externalWorkflow() {
        return true;
    }

    @Override
    public boolean supports(String type) {
        return ACCEPTED.equals(type) || DiningSettlementChanged.TYPE.equals(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope event) {
        if (ACCEPTED.equals(event.eventType())) {
            var accepted = json.readValue(event.payload(), DiningOrderAccepted.class);
            try {
                prints.kitchen(accepted.entityNo(), accepted.storeNo(), accepted.batchNo());
            } catch (FoodPrintServiceImpl.NotReady notReady) {
                var retry = new RetryableOutboxException("Kitchen ticket not ready for printing");
                retry.initCause(notReady);
                throw retry;
            }
        } else if (DiningSettlementChanged.TYPE.equals(event.eventType())) {
            var changed = json.readValue(event.payload(), DiningSettlementChanged.class);
            if ("SETTLED".equals(changed.action()))
                prints.checkout(changed.entityNo(), changed.storeNo(), changed.settlementNo());
        }
        return DeliveryResult.sent();
    }
}
