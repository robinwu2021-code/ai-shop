package ai.neargo.shop.trade.order.service.receipt.impl;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.logistics.LogisticsPort;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.service.ship.OrderDispatch;
import ai.neargo.shop.trade.order.service.ship.WaybillNormalizer;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.service.receipt.MybatisReceiptReadStore;
import ai.neargo.shop.trade.order.service.receipt.OrderReceiptCompleter;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.AfterSaleService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Each child's completion and local reminder commit independently of the scanner. */
@Service
public class OrderReceiptCompleterImpl implements OrderReceiptCompleter {
    private static final long DAY = 86_400_000L;
    /** 渠道时间只到秒 */
    private static final long PRECISION = 1_000L;
    private final MybatisReceiptReadStore read;
    private final LogisticsPort traces;
    private final TradeStatusWriter writer;
    private final AfterSaleService afterSales;

    public OrderReceiptCompleterImpl(MybatisReceiptReadStore read, LogisticsPort traces, TradeStatusWriter writer,
                                     AfterSaleService afterSales) {
        this.read = read;
        this.traces = traces;
        this.writer = writer;
        this.afterSales = afterSales;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public boolean completeAuto(String subOrderNo, long now, int shippedDays, int signedDays) {
        if (shippedDays <= 0) {
            return false;
        }
        OrdSubOrder order = read.findOrder(subOrderNo);
        if (order == null || !OrdSubOrder.FULFILLING.equals(order.getStatus())
                || !read.parentPaid(order) || Fulfillments.isPickup(order.getFulfillment())
                || read.openAfterSale(order)) {
            return false;
        }
        boolean completed = completeDue(order, now, shippedDays, signedDays, read.shippedAt(subOrderNo));
        if (completed) {
            afterSales.settleOnReceipt(subOrderNo);
        }
        return completed;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.MANDATORY, isolation = Isolation.READ_COMMITTED)
    public boolean completeSigned(String subOrderNo, String shipmentNo, String waybillNo, long signedAt,
                                  long firstTraceAt, String source) {
        OrdSubOrder order = read.findOrder(subOrderNo);
        if (order == null || !OrdSubOrder.FULFILLING.equals(order.getStatus())
                || !OrdSubOrder.EXPRESS.equals(order.getFulfillment()) || !read.parentPaid(order)
                || read.openAfterSale(order)) {
            return false;
        }
        OrderDispatch current = OrderDispatch.of(order, read.itemsOf(subOrderNo));
        Long shipped = read.shippedAt(subOrderNo);
        // 旧单号、复用单号留下的签收不能证明这一单收到了
        if (current == null || !current.shipmentNo().equals(shipmentNo)
                || !current.waybillNo().equals(WaybillNormalizer.normalize(waybillNo)) || shipped == null
                || signedAt < shipped - PRECISION || firstTraceAt < shipped - PRECISION) {
            return false;
        }
        String channel = switch (source == null ? "" : source) {
            case "wx", "wx-follow" -> "微信";
            case "kuaidi100" -> "快递100";
            case "yto" -> "圆通";
            default -> "来源未标明";
        };
        boolean completed = complete(order, OrderLogAction.RECEIPT_AUTO_ON_SIGNED.note(channel, source));
        if (completed) {
            afterSales.settleOnReceipt(subOrderNo);
        }
        return completed;
    }

    private boolean completeDue(OrdSubOrder order, long now, int shippedDays, int signedDays, Long shipped) {
        if (!read.dispatched(order)) {
            return false;
        }
        Long signed = signedDays > 0
                ? traces.signedAtOf(List.of(order.getStoreOrderNo())).get(order.getStoreOrderNo()) : null;
        if (signed != null) {
            Long firstTrace = traces.firstTraceAtOf(List.of(order.getStoreOrderNo())).get(order.getStoreOrderNo());
            if (firstTrace == null || shipped == null || firstTrace < shipped - PRECISION) {
                signed = null;
            }
        }
        StatusNote note = dueNote(now, shippedDays, signedDays, shipped, signed);
        return note != null && complete(order, note);
    }

    private boolean complete(OrdSubOrder order, StatusNote note) {
        return writer.order(order, OrderEvent.RECEIPT_AUTO_CONFIRMED, Actor.SYSTEM, null, note,
                OrderContext.authorizedOnly().withAutoReceiptDue(true)).changed();
    }

    private static StatusNote dueNote(long now, int shippedDays, int signedDays, Long shipped, Long signed) {
        if (signedDays > 0 && signed != null && shipped != null && signed >= shipped
                && signed <= now - (long) signedDays * DAY) {
            return OrderLogAction.RECEIPT_AUTO_AFTER_SIGNED.note(signedDays);
        }
        return shipped != null && shipped <= now - (long) shippedDays * DAY
                ? OrderLogAction.RECEIPT_AUTO_AFTER_SHIPPED.note(shippedDays) : null;
    }
}
