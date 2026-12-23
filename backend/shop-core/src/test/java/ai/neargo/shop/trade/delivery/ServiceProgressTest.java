package ai.neargo.shop.trade.delivery;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.trade.dto.ServiceDeliveryVO;
import ai.neargo.shop.trade.dto.ServiceDeliveryVO.Unit;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 订单详情里服务的交付进度：共几份、做了几份、各份到哪一步。 */
class ServiceProgressTest {

    private final DeliveryTables db = new DeliveryTables();

    private static OrdItem service(String sku, int qty) {
        return DeliveryTables.line(GoodsTypes.SERVICE, sku, qty);
    }

    private static List<String> states(ServiceDeliveryVO line) {
        return line.units().stream().map(Unit::state).toList();
    }

    @Test
    void eachServiceLineTellsHowManyAreDone() {
        var began = LocalDateTime.of(2026, 12, 23, 14, 0);
        var ended = LocalDateTime.of(2026, 12, 23, 14, 45);
        OrdItem wash = service("WASH", 3);
        wash.setSpec("大型犬");
        var order = db.counter("OS1", DeliveryTables.line(GoodsTypes.NORMAL, "SOAP", 1), wash, service("TRIM", 1));
        db.sql.update("UPDATE ord_fulfillment_unit SET state='DONE', work_order_no='WO1', started_at=?, finished_at=?"
                + " WHERE sku_no='WASH' AND unit_ordinal=1", began, ended);
        db.sql.update("UPDATE ord_fulfillment_unit SET state='DOING', work_order_no='WO2'"
                + " WHERE sku_no='WASH' AND unit_ordinal=2");

        var progress = db.deliveries.progressOf(order);

        assertEquals(List.of("WASH", "TRIM"), progress.stream().map(ServiceDeliveryVO::skuNo).toList(), "只列服务");
        var line = progress.getFirst();
        assertEquals(db.sql.queryForObject("SELECT line_no FROM ord_item WHERE sku_no='WASH'", String.class),
                line.orderLineNo());
        assertEquals("品-WASH", line.title());
        assertEquals("大型犬", line.spec());
        assertEquals(3, line.dueQty());
        assertEquals(1, line.doneQty());
        assertEquals(List.of("DONE", "DOING", "PENDING"), states(line));
        assertEquals(new Unit(line.units().getFirst().unitNo(), 1, "DONE", "WO1", millis(began), millis(ended)),
                line.units().getFirst());
        assertTrue(line.units().getFirst().unitNo().startsWith("FU"));
        assertEquals("WO2", line.units().get(1).workOrderNo());
        assertNull(line.units().get(1).startedAt(), "认领了还没开始");
    }

    @Test
    void refundedSharesAreNotOwedAnyMore() {
        var order = db.counter("OS1", service("WASH", 3));
        db.sql.update("UPDATE ord_item SET refunded_qty=1");

        var line = db.deliveries.progressOf(order).getFirst();

        assertEquals(2, line.dueQty());
        assertEquals(0, line.doneQty());
        assertEquals(List.of("PENDING", "PENDING", "VOIDED"), states(line));
    }

    @Test
    void onlineOrderVerifiedAsAWholeShowsEveryShareDone() {
        var order = db.online("OS1", service("WASH", 2));
        order.setStatus(OrdSubOrder.COMPLETED);

        var line = db.deliveries.progressOf(order).getFirst();

        assertEquals(2, line.doneQty());
        assertEquals(List.of("DONE", "DONE"), states(line));
        assertNull(line.units().getFirst().finishedAt(), "整单核销没有逐份记时间");
    }

    @Test
    void ordersThatWereNeverRegisteredGiveAnEmptyList() {
        var old = db.counter("OS-OLD", service("WASH", 1));
        db.sql.update("DELETE FROM ord_fulfillment_unit");
        db.sql.update("UPDATE ord_item SET line_no=NULL");
        var industry = db.order("OS-IND", Caller.BEAUTY, Admission.STORE_SALE, OrdSubOrder.COMPLETED, service("WASH", 1));
        var mixed = db.online("OS-MIX", service("WASH", 1), DeliveryTables.line(GoodsTypes.NORMAL, "SOAP", 1));
        var goods = db.counter("OS-GOODS", DeliveryTables.line(GoodsTypes.NORMAL, "SOAP", 1));

        for (var order : List.of(old, industry, mixed, goods)) {
            assertEquals(List.of(), db.deliveries.progressOf(order), order.getStoreOrderNo());
        }
    }

    private static long millis(LocalDateTime at) {
        return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
