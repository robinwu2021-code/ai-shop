package ai.neargo.shop.spi.food;

import ai.neargo.shop.event.DomainEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Immutable kitchen service evidence; does not assert inventory consumption or monetary settlement.
 *
 * <p>{@code fired} 只有叫起（{@code FIRE}）才有：一次叫起几道菜时每道菜各发一条，第一条带上全部要做的菜，
 * 其余是空列表，叫起单只照第一条打。别的动作、改动前发出的事件是 {@code null}。
 */
public record DiningServiceEvent(String eventNo,String entityNo,String storeNo,String batchNo,String ticketNo,
        String taskNo,String foodLineNo,String componentNo,String stationNo,String taskRole,long routeVersion,
        String action,BigDecimal qty,String reason,String actorNo,Instant occurredAt,
        List<Fired> fired) implements DomainEvent {
    /** 叫起的一条制作任务和这次要做几份（已扣掉先退的）。 */
    public record Fired(String taskNo,BigDecimal qty) { }

    public DiningServiceEvent(String eventNo,String entityNo,String storeNo,String batchNo,String ticketNo,
            String taskNo,String foodLineNo,String componentNo,String stationNo,String taskRole,long routeVersion,
            String action,BigDecimal qty,String reason,String actorNo,Instant occurredAt) {
        this(eventNo,entityNo,storeNo,batchNo,ticketNo,taskNo,foodLineNo,componentNo,stationNo,taskRole,routeVersion,
                action,qty,reason,actorNo,occurredAt,null);
    }


    @Override public String aggregateType() { return "FOOD_KITCHEN_TASK"; }
    @Override public String aggregateId() { return taskNo; }
    @Override public String eventType() {
        return "CUSTODY_HANDOVER".equals(action) ? "DINING_CUSTODY_HANDOVER" : "DINING_SERVICE_EVENT";
    }
}
