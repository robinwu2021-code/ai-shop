package ai.neargo.shop.trade.order.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.command.OrderActor;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.service.OrderReceiptService;
import ai.neargo.shop.trade.order.service.receipt.MybatisReceiptReadStore;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.AfterSaleService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;


/** Lock before current reads so manual, auto and logistics commands share the same child serialization point. */
@Service
public class OrderReceiptServiceImpl implements OrderReceiptService {
    private final MybatisReceiptReadStore read;
    private final TradeStatusWriter writer;
    private final AfterSaleService afterSales;

    public OrderReceiptServiceImpl(MybatisReceiptReadStore read, TradeStatusWriter writer, AfterSaleService afterSales) {
        this.read = read;
        this.writer = writer;
        this.afterSales = afterSales;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, isolation = Isolation.READ_COMMITTED)
    public void confirmCurrent(String subOrderNo, OrderActor actor) {
        OrdSubOrder order = ownedOrder(subOrderNo, actor);
        if (OrdSubOrder.COMPLETED.equals(order.getStatus())) {
            return;
        }
        if (!read.dispatched(order)) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        if (writer.order(order, OrderEvent.RECEIPT_CONFIRMED, Actor.BUYER, actor.buyerNo(),
                OrderLogAction.RECEIPT_CONFIRMED.note(),
                OrderContext.authorizedOnly()).changed()) {
            afterSales.settleOnReceipt(subOrderNo);
        }
    }

    private OrdSubOrder ownedOrder(String subOrderNo, OrderActor actor) {
        OrdSubOrder order = read.findOrder(subOrderNo);
        if (order == null || actor == null || !read.ownedBy(order, actor.buyerNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (!read.parentPaid(order)) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        return order;
    }
}
