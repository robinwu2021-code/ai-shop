package ai.neargo.shop.trade.order.service.ship;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.transition.Operator;
import ai.neargo.shop.trade.order.transition.OrderTransitions;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Whole-order shipping binds physical row IDs, with exact replay and audited package replacement. */
public class ShipHandler {
    private final ShipmentReadStore read;
    private final ShipmentWriteStore write;
    private final OrderTransitions transitions;
    private final Supplier<String> shipmentNoGen;

    public ShipHandler(ShipmentReadStore read, ShipmentWriteStore write,
                       OrderTransitions transitions, Supplier<String> shipmentNoGen) {
        this.read = read;
        this.write = write;
        this.transitions = transitions;
        this.shipmentNoGen = shipmentNoGen;
    }

    /** Caller must hold the child lock and validate paid/authorized/after-sale facts in the same transaction. */
    public String ship(String subOrderNo, String carrier, String rawWaybillNo, List<Long> itemIds, Operator op) {
        OrdSubOrder order = read.findOrder(subOrderNo);
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        String waybill = WaybillNormalizer.normalize(rawWaybillNo);
        if (!WaybillFormat.isValid(waybill)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<OrdItem> items = read.itemsOf(subOrderNo);
        OrderDispatch current = OrderDispatch.of(order, items);
        if (same(current, carrier, waybill)) {
            return replay(current, items, itemIds);
        }
        // 没发过的行，退完了的不用再发；已经发出去的不管后来退没退，都跟着这次发货
        List<OrdItem> rows = items.stream().filter(i -> i.getShipmentNo() == null ? i.remainingQty() > 0
                : current != null && current.shipmentNo().equals(i.getShipmentNo())).toList();
        requireWholeContent(rows, itemIds);
        return create(order, carrier, waybill, rows, current, op, "商家更正运单");
    }

    /** Ops correction reuses whole-order binding and uniqueness without impersonating a merchant. */
    public String correct(String subOrderNo, String carrier, String waybillNo, Operator operator, String reason) {
        OrdSubOrder order = read.findOrder(subOrderNo);
        List<OrdItem> items = read.itemsOf(subOrderNo);
        OrderDispatch current = order == null ? null : OrderDispatch.of(order, items);
        if (current == null) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        String normalized = WaybillNormalizer.normalize(waybillNo);
        if (!WaybillFormat.isValid(normalized)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (same(current, carrier, normalized)) {
            return replay(current, items, List.of());
        }
        List<OrdItem> rows = items.stream().filter(i -> current.shipmentNo().equals(i.getShipmentNo())).toList();
        return create(order, carrier, normalized, rows, current, operator, reason);
    }

    private static boolean same(OrderDispatch current, String carrier, String waybill) {
        return current != null && carrier.equals(current.carrier()) && waybill.equals(current.waybillNo());
    }

    private static String replay(OrderDispatch current, List<OrdItem> items, List<Long> ids) {
        // A whole-order retry cannot silently ignore new unbound content.
        if (items.stream().anyMatch(i -> i.getShipmentNo() == null && i.remainingQty() > 0)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        requireWholeContent(items.stream().filter(i -> i.getShipmentNo() != null).toList(), ids);
        return current.shipmentNo();
    }

    private String create(OrdSubOrder order, String carrier, String waybill, List<OrdItem> rows,
                          OrderDispatch old, Operator operator, String reason) {
        if (read.waybillTaken(carrier, waybill, order.getStoreOrderNo())) {
            throw BizException.of(ErrorCode.WAYBILL_DUPLICATED);
        }
        String no = shipmentNoGen.get();
        if (old != null) {
            write.corrected(old, operator, reason);
        }
        rows.forEach(item -> {
            // 更正运单换的只是发货归属，发了几件不变
            if (item.getShipmentNo() == null || item.getShippedQty() == null || item.getShippedQty() == 0) {
                item.setShippedQty(item.remainingQty());
            }
            item.setShipmentNo(no);
        });
        write.bindItems(rows);
        if (!OrdSubOrder.FULFILLING.equals(order.getStatus())) {
            transitions.applyMerchantSub(order, OrdSubOrder.FULFILLING, operator, OrderLogAction.SHIPPED.note(waybill));
        }
        write.saveExpress(order, carrier, waybill);
        return no;
    }

    private static void requireWholeContent(List<OrdItem> rows, List<Long> ids) {
        if (rows.isEmpty()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (ids == null || ids.isEmpty()) {
            return;
        }
        Set<Long> expected = rows.stream().map(OrdItem::getId).collect(Collectors.toSet());
        if (ids.size() != expected.size() || !expected.equals(Set.copyOf(ids))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
}
