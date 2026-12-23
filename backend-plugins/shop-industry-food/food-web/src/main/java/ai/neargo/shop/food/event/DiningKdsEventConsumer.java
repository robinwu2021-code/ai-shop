package ai.neargo.shop.food.event;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxHandler;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.DiningOrderChanged;
import ai.neargo.shop.food.spi.FoodPrepayTableMoved;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import ai.neargo.svc.client.ServiceCallException;

import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 设备出口（TDD-餐饮域迁移新库 §2.8 D-3、D-4）：收原始业务事件（接单、厨房动作、打包交接、改单、账单变化），
 * 让相关的屏刷新。屏只收刷新信号，自己拉当前状态；只读事件里的门店与工位，不再组事件草稿、不写厨显事件表
 * （单据由打印消费者经打印中心出，见 TDD-餐饮点餐事件与旁路 P2）。处理者编号沿用，发件箱里已有的投递记录照旧认领。
 */
public class DiningKdsEventConsumer implements OutboxHandler {
    public static final String HANDLER = "food-kds-business-events-v1";
    private final FoodDeviceRefresh refresh;
    private final ObjectMapper json;

    public DiningKdsEventConsumer(FoodDeviceRefresh refresh, ObjectMapper json) {
        this.refresh = refresh;
        this.json = json;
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
        return Set.of(
                        "DINING_ORDER_ACCEPTED",
                        "DINING_SERVICE_EVENT",
                        "DINING_CUSTODY_HANDOVER",
                        "FOOD_CHECK_CHANGED",
                        "DINING_ORDER_CHANGED",
                        FoodPrepayTableMoved.TYPE)
                .contains(type);
    }

    @Override
    public DeliveryResult handle(OutboxEnvelope envelope) {
        if (!supports(envelope.eventType())
                || envelope.eventNo() == null
                || envelope.occurredAt() == null) {
            throw new IllegalArgumentException("Invalid KDS original event");
        }
        var target = target(envelope);
        try {
            refresh.signal(
                    new FoodDeviceRefresh.Signal(
                            target.entityNo(),
                            target.storeNo(),
                            FoodDeviceRefresh.KITCHEN,
                            target.stationNo() == null ? List.of() : List.of(target.stationNo())));
            return DeliveryResult.sent();
        } catch (ServiceCallException failure) {
            var retry = new RetryableOutboxException("KDS original event transport unavailable");
            retry.initCause(failure);
            throw retry;
        }
    }

    /** 从原始事件取出要刷新的门店与工位，顺带核对信封的聚合与事件本身一致。 */
    private Target target(OutboxEnvelope envelope) {
        return switch (envelope.eventType()) {
            case "DINING_ORDER_ACCEPTED" -> {
                var source = json.readValue(envelope.payload(), DiningOrderAccepted.class);
                match(envelope, "FOOD_BATCH", source.batchNo());
                yield new Target(source.entityNo(), source.storeNo(), null);
            }
            case "DINING_SERVICE_EVENT", "DINING_CUSTODY_HANDOVER" -> {
                var source = json.readValue(envelope.payload(), DiningServiceEvent.class);
                match(envelope, "FOOD_KITCHEN_TASK", source.taskNo());
                yield new Target(source.entityNo(), source.storeNo(), source.stationNo());
            }
            case "DINING_ORDER_CHANGED" -> {
                var source = json.readValue(envelope.payload(), DiningOrderChanged.class);
                match(envelope, "FOOD_BATCH", source.batchNo());
                yield new Target(source.entityNo(), source.storeNo(), null);
            }
            case FoodPrepayTableMoved.TYPE -> {
                var source = json.readValue(envelope.payload(), FoodPrepayTableMoved.class);
                match(envelope, "FOOD_TABLE", source.fromTableNo());
                yield new Target(source.entityNo(), source.storeNo(), null);
            }
            default -> {
                var source = json.readValue(envelope.payload(), CheckChanged.class);
                match(envelope, "FOOD_CHECK", source.checkNo());
                yield new Target(source.entityNo(), source.storeNo(), null);
            }
        };
    }

    private static void match(OutboxEnvelope e, String aggregate, String id) {
        if (!aggregate.equals(e.aggregateType()) || !Objects.equals(id, e.aggregateId())) {
            throw new IllegalArgumentException("KDS source identity mismatch");
        }
    }

    private record Target(String entityNo, String storeNo, String stationNo) {}
}
