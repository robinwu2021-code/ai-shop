package ai.neargo.shop.trade.order.aftersale;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.trade.OrderEvents.AfterSaleRefunded;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleContext;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleEvent;
import ai.neargo.shop.trade.order.machine.aftersale.RefundTerminalProof;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import org.springframework.stereotype.Component;

/**
 * 售后退款成功的唯一收尾（TDD-售后退款走统一退款单 §2.4）：售后转已退款、放开占位、全退完的把订单转已退款、发到账事件。
 *
 * <p>普通单与积分单、一次收尾与权益结清后再收尾，都走到这里。执行怎么做（谁去退、退几次、记在哪）不归它管，
 * 所以执行改走门店退款单时这里不用动；「退款成功」时要多做的事也只接这一处。
 *
 * <p>调用方持有交易库事务、已锁订单，并且已经把退掉的份数与金额记到订单上。
 */
@Component
public class AfterSaleRefundCompletion {

    private final TradeStatusWriter statuses;
    private final AfterSaleSlots slots;
    private final AfterSaleMapper afterSales;
    private final OutboxEventBus events;
    private final PosActivitySaleMapper facts;

    public AfterSaleRefundCompletion(TradeStatusWriter statuses, AfterSaleSlots slots, AfterSaleMapper afterSales,
            OutboxEventBus events, PosActivitySaleMapper facts) {
        this.statuses = statuses;
        this.slots = slots;
        this.afterSales = afterSales;
        this.events = events;
        this.facts = facts;
    }

    /**
     * @param cashMinor     实际退回的现金（分）；0 表示这次没有现金可退，只是权益结清
     * @param refundedAt    到账时间
     * @param fullyRefunded 这张门店订单是否已全部退完，随事件带出
     * @param closeOrder    是否把订单转成已退款；订单已不在能转的状态、又不该挡住售后收尾时由调用方置否
     * @param afterSaleNote 售后流水的说明
     * @param orderNote     订单流水的说明
     */
    public record Refunded(long cashMinor, long refundedAt, boolean fullyRefunded, boolean closeOrder,
            StatusNote afterSaleNote, StatusNote orderNote) {
    }

    /** @param order 读不到时为 {@code null}：售后照样收尾，事件里不带订单信息 */
    public void complete(OrdAfterSale afterSale, OrdSubOrder order, Refunded refunded) {
        long cash = refunded.cashMinor();
        afterSale.setRefundedAt(refunded.refundedAt());
        statuses.afterSale(afterSale, cash == 0 ? AfterSaleEvent.BENEFITS_SETTLED : AfterSaleEvent.REFUND_SUCCEEDED,
                Actor.SYSTEM, null, refunded.afterSaleNote(), AfterSaleContext.builder()
                        .refundProof(new RefundTerminalProof(true, cash, cash > 0, true, false)).build());
        slots.releaseIfDone(afterSale);
        // 状态已经写过；这里写同一次动作改的其余字段。版本对不上写 0 行不报错，必须看返回值
        if (DataScopeContext.executeWithoutScope(() -> afterSales.updateById(afterSale)) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        // 部分退款不改订单状态：只有全部退完才转
        if (refunded.closeOrder()) {
            statuses.order(order, OrderEvent.FULLY_REFUNDED, Actor.SYSTEM, null, refunded.orderNote(),
                    OrderContext.authorizedOnly().withFullyRefunded(true));
        }
        events.publish(order == null
                ? new AfterSaleRefunded(afterSale.getAfterSaleNo(), afterSale.getStoreOrderNo(), afterSale.getUserNo(),
                        cash, null, null, refunded.fullyRefunded(), null, null, null)
                : new AfterSaleRefunded(afterSale.getAfterSaleNo(), afterSale.getStoreOrderNo(), afterSale.getUserNo(),
                        cash, order.getEntityNo(), order.getStoreNo(), refunded.fullyRefunded(), order.getCurrency(),
                        order.getPayAmount(), order.getPaidAt(), order.getUserNo() != null ? null
                                : DataScopeContext.executeWithoutScope(() ->
                                        facts.memberWithoutAccount(order.getTenantNo(), order.getStoreOrderNo()))));
    }
}
