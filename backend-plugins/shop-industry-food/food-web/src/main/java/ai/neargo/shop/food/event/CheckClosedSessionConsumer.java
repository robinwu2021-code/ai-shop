package ai.neargo.shop.food.event;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.svc.client.ServiceCallException;

import tools.jackson.databind.ObjectMapper;

import java.util.Set;

/**
 * 入桌一侧收「预点单变更」：预点单不在桌上了（已关、作废、合并）就撤它名下的顾客会话。
 *
 * <p>预点单服务清台、关单时不再自己撤会话（开发方案 §3.3：一个事务只写一个模块的表），只发事件。
 * 撤会话是带条件的更新，同一个事件投几次结果都一样。事件丢了也不要紧：会话每次使用时还会再看预点单的状态。
 */
public class CheckClosedSessionConsumer implements OutboxHandler {
    /** 客人还在桌上的状态：开着、结帐中。其余都算离桌。 */
    private static final Set<String> SEATED = Set.of("OPEN", "SETTLING");

    private final DiningSessionService sessions;
    private final ObjectMapper json;

    public CheckClosedSessionConsumer(DiningSessionService sessions, ObjectMapper json) {
        this.sessions = sessions;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return FoodOutboxRouting.CHECK_SESSIONS_HANDLER;
    }

    @Override
    public boolean externalWorkflow() {
        return true;
    }

    @Override
    public boolean supports(String type) {
        return "FOOD_CHECK_CHANGED".equals(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope event) {
        if (!supports(event.eventType())) throw new IllegalArgumentException("Unexpected check event");
        var changed = json.readValue(event.payload(), CheckChanged.class);
        if (!"FOOD_CHECK".equals(event.aggregateType()) || !changed.checkNo().equals(event.aggregateId()))
            throw new IllegalStateException("Invalid original check event");
        // 换台、并桌、改座位、部分清台之后预点单还在桌上：不动会话。
        if (changed.after() == null || SEATED.contains(changed.after().status())) return DeliveryResult.sent();
        try {
            sessions.revokeCheckSessions(changed.entityNo(), changed.storeNo(), changed.checkNo(), "SYSTEM");
            return DeliveryResult.sent();
        } catch (ServiceCallException failure) {
            var retry = new RetryableOutboxException("Dining session service unavailable");
            retry.initCause(failure);
            throw retry;
        }
    }
}
