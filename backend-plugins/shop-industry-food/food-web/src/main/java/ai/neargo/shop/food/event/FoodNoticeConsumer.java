package ai.neargo.shop.food.event;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.food.dto.NoticeContracts;
import ai.neargo.shop.food.service.FoodNoticeService;
import ai.neargo.shop.spi.food.FoodOutboxRouting;

/**
 * 门店通知一侧收事件（TDD-餐饮点餐事件与旁路 P4）：按本店规则生成待播，设备自己来领。
 *
 * <p>写的是行业库的待播，不在发件箱的事务里，靠（事件, 目标）唯一键保证重投安全；生成失败（库或餐饮服务不可用）抛出去由发件箱重试。
 * 两种部署都在接请求的进程；独立部署时经内部接口在餐饮服务里生成。
 */
public class FoodNoticeConsumer implements OutboxHandler {
    private final FoodNoticeService notices;

    public FoodNoticeConsumer(FoodNoticeService notices) {
        this.notices = notices;
    }

    @Override
    public String handlerId() {
        return FoodOutboxRouting.NOTICE_HANDLER;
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
