package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.food.dto.NoticeContracts;
import ai.neargo.shop.food.service.impl.FoodNoticeServiceImpl;

/**
 * 门店通知一侧收事件（TDD-餐饮点餐事件与旁路 P4）：按本店规则生成待播，设备自己来领。
 *
 * <p>写的是行业库的待播，不在发件箱的事务里，靠（事件, 目标）唯一键保证重投安全；生成失败（库不可用）抛出去由发件箱重试。
 * 只在嵌入部署装配，独立部署不注册这个消费者。
 */
public class FoodNoticeConsumer implements OutboxHandler {
    public static final String HANDLER = "food-notice-v1";

    private final FoodNoticeServiceImpl notices;

    public FoodNoticeConsumer(FoodNoticeServiceImpl notices) {
        this.notices = notices;
    }

    @Override
    public String handlerId() {
        return HANDLER;
    }

    @Override
    public boolean externalWorkflow() {
        return true;
    }

    @Override
    public boolean supports(String type) {
        return NoticeContracts.EVENT_TYPES.contains(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope event) {
        notices.ingest(event);
        return DeliveryResult.sent();
    }
}
