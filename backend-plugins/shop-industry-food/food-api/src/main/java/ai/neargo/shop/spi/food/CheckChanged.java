package ai.neargo.shop.spi.food;

import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.SeatReq;
import java.math.BigDecimal;
import java.util.List;

/**
 * Reception/topology change only; no claim about order acceptance or payment settlement.
 *
 * <p>{@code moved} 只有两桌合并、拆菜、挪菜、移批次才有，而且只在菜搬去的那张帐单的事件上；别的动作、改动前发出的事件是 {@code null}。
 */
public record CheckChanged(String entityNo,String storeNo,String checkNo,String action,long version,
        String operationNo,CheckVO before,CheckVO after,String reason,List<SeatReq> beforeSeats,List<SeatReq> afterSeats,
        Moved moved) implements DomainEvent {
    /** 从哪桌搬到哪桌、搬了哪些菜。 */
    public record Moved(List<String> fromTableNos,List<String> toTableNos,List<Dish> dishes) { }

    /** 搬走的一道菜；{@code foodLineNo} 空表示这一批全部，{@code qty} 空表示整道。 */
    public record Dish(String batchNo,String foodLineNo,BigDecimal qty) { }

    public CheckChanged(String entityNo,String storeNo,String checkNo,String action,long version,
            String operationNo,CheckVO before,CheckVO after,String reason,List<SeatReq> beforeSeats,
            List<SeatReq> afterSeats) {
        this(entityNo,storeNo,checkNo,action,version,operationNo,before,after,reason,beforeSeats,afterSeats,null);
    }

    @Override public String aggregateType() { return "FOOD_CHECK"; }
    @Override public String aggregateId() { return checkNo; }
    @Override public String eventType() { return "FOOD_CHECK_CHANGED"; }
}
