package ai.neargo.shop.trade.port;

import static ai.neargo.shop.trade.delivery.DeliveryTables.line;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.trade.SoldServicePort;
import ai.neargo.shop.spi.trade.SoldServicePort.ClaimCommand;
import ai.neargo.shop.spi.trade.SoldServicePort.Claimed;
import ai.neargo.shop.spi.trade.SoldServicePort.SoldLine;
import ai.neargo.shop.spi.trade.SoldServicePort.SoldOrder;
import ai.neargo.shop.trade.delivery.DeliveryTables;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** 行业认领零售卖出的服务（TDD-付清后按商品种类交接 §3.4，AC4 的认领一侧）。真映射器、内存库，不起 Spring。 */
class SoldServicePortImplTest {

    private static final String SERVICE = GoodsTypes.SERVICE;

    private final DeliveryTables db = new DeliveryTables();
    private final SoldServicePort port = new SoldServicePortImpl(db.orders, db.units, db.locks, db.deliveries);

    @Test
    void listsServicesSoldHereThatNobodyHasTouched() {
        db.counter("OS1", line(SERVICE, "CUT", 3), line(GoodsTypes.NORMAL, "WAX", 2), line(GoodsTypes.CARD, "CARD", 1));
        db.counter("OS2", line(GoodsTypes.NORMAL, "WAX", 1));
        db.online("OS3", line(SERVICE, "SPA", 1));

        assertThat(port.list("E1", "S1", null, 20).orders()).extracting(SoldOrder::storeOrderNo).containsExactly("OS3", "OS1");
        assertThat(port.list("E1", "S1", null, 20).nextCursor()).isNull();
        var order = port.list("E1", "S1", null, 20).orders().getLast();
        assertThat(order.buyerUserNo()).isEqualTo("U1");
        assertThat(order.lines()).containsExactly(new SoldLine(lineNo("OS1", "CUT"), "G-CUT", "CUT", "品-CUT", null, 3, 3));
        assertThat(port.list("E1", "S2", null, 20).orders()).as("别的门店").isEmpty();
        assertThat(port.list("E2", "S1", null, 20).orders()).as("别的主体").isEmpty();

        claim("OS1", "CUT", "T1");
        assertThat(port.list("E1", "S1", null, 20).orders().getLast().lines()).singleElement()
                .satisfies(l -> assertThat(List.of(l.dueQty(), l.openQty())).containsExactly(3, 2));
    }

    @Test
    void pagesByOrderWithoutSkippingOrRepeating() {
        for (int i = 1; i <= 5; i++) {
            db.counter("OS" + i, line(SERVICE, "CUT", 2));
        }
        var seen = new ArrayList<String>();
        String cursor = null;
        do {
            var page = port.list("E1", "S1", cursor, 2);
            page.orders().forEach(o -> seen.add(o.storeOrderNo()));
            cursor = page.nextCursor();
        } while (cursor != null);
        assertThat(seen).containsExactly("OS5", "OS4", "OS3", "OS2", "OS1");
    }

    /** 退款与整单核销现在还不回写单元（步骤 3、5），认领要按订单现状看，不能把退掉的、用过的再给出去 */
    @Test
    void refundedOrAlreadyVerifiedServicesCannotBeClaimed() {
        db.counter("PART", line(SERVICE, "CUT", 2));
        db.sql.update("UPDATE ord_item SET refunded_qty=1 WHERE store_order_no='PART'");
        db.counter("GONE", line(SERVICE, "CUT", 1));
        db.sql.update("UPDATE ord_store_order SET status='REFUNDED' WHERE store_order_no='GONE'");
        db.online("USED", line(SERVICE, "CUT", 1));
        db.sql.update("UPDATE ord_store_order SET status='COMPLETED' WHERE store_order_no='USED'");

        assertThat(port.list("E1", "S1", null, 20).orders()).singleElement().satisfies(o -> {
            assertThat(o.storeOrderNo()).isEqualTo("PART");
            assertThat(o.lines()).singleElement().satisfies(l ->
                    assertThat(List.of(l.dueQty(), l.openQty())).containsExactly(1, 1));
        });
        assertThat(port.find("E1", "S1", "123456")).isEmpty();
        claim("PART", "CUT", "T1");
        refused(() -> claim("PART", "CUT", "T2"), ErrorCode.ORDER_STATE_ILLEGAL);
        refused(() -> claim("GONE", "CUT", "T3"), ErrorCode.ORDER_STATE_ILLEGAL);
        refused(() -> claim("USED", "CUT", "T4"), ErrorCode.ORDER_STATE_ILLEGAL);
        assertThat(db.units("PART")).containsExactly("CUT|1|DOING|T1", "CUT|2|PENDING|-");
    }

    @Test
    void findsAnOrderByCodeOnlyInItsOwnStore() {
        db.online("OS1", line(SERVICE, "SPA", 2));
        assertThat(port.find("E1", "S1", "123456")).get().satisfies(o -> {
            assertThat(o.storeOrderNo()).isEqualTo("OS1");
            assertThat(o.lines()).extracting(SoldLine::openQty).containsExactly(2);
        });
        assertThat(port.find("E1", "S2", "123456")).isEmpty();
        assertThat(port.find("E1", "S1", "654321")).isEmpty();
        assertThat(port.find("E1", "S1", null)).isEmpty();
        claim("OS1", "SPA", "T1");
        claim("OS1", "SPA", "T2");
        assertThat(port.find("E1", "S1", "123456")).as("都被认领了").isEmpty();
    }

    @Test
    void oneShareGoesToOneTaskAndTheOrderItselfIsUntouched() {
        db.counter("OS1", line(SERVICE, "CUT", 2));
        String before = orderRow("OS1");

        Claimed first = claim("OS1", "CUT", "T1");
        assertThat(first).isEqualTo(new Claimed(first.unitNo(), "OS1", lineNo("OS1", "CUT"), 1, "CUT", "品-CUT"));
        assertThat(claim("OS1", "CUT", "T1")).as("同一个任务重复认领是同一份").isEqualTo(first);
        assertThat(claim("OS1", "CUT", "T2").ordinal()).isEqualTo(2);
        refused(() -> claim("OS1", "CUT", "T3"), ErrorCode.ORDER_STATE_ILLEGAL);

        assertThat(db.units("OS1")).containsExactly("CUT|1|DOING|T1", "CUT|2|DOING|T2");
        assertThat(db.sql.queryForList("SELECT DISTINCT work_order_no FROM ord_fulfillment_unit", String.class))
                .containsExactly("WO1");
        assertThat(orderRow("OS1")).isEqualTo(before);
    }

    @Test
    void aTaskCannotMoveToAnotherLineOrStore() {
        db.counter("OS1", line(SERVICE, "CUT", 1), line(SERVICE, "SPA", 1));
        db.counter("OS2", line(SERVICE, "CUT", 1));
        claim("OS1", "CUT", "T1");
        refused(() -> claim("OS1", "SPA", "T1"), ErrorCode.CONFLICT);
        refused(() -> claim("OS2", "CUT", "T1"), ErrorCode.CONFLICT);
        String line = lineNo("OS2", "CUT");
        refused(() -> port.claim(new ClaimCommand("E1", "S2", "OS2", line, "T2", "WO1")), ErrorCode.NOT_FOUND);
        refused(() -> port.claim(new ClaimCommand("E2", "S1", "OS2", line, "T2", "WO1")), ErrorCode.NOT_FOUND);
        refused(() -> port.claim(new ClaimCommand("E1", "S1", "NONE", line, "T2", "WO1")), ErrorCode.NOT_FOUND);
        assertThat(db.units("OS2")).containsExactly("CUT|1|PENDING|-");
    }

    @Test
    void nothingIsClaimedWhileAnAfterSaleIsOpen() {
        db.online("OS1", line(SERVICE, "SPA", 1));
        db.sql.update("UPDATE ord_store_order SET open_after_sale_no='AS1' WHERE store_order_no='OS1'");
        refused(() -> claim("OS1", "SPA", "T1"), ErrorCode.ORDER_STATE_ILLEGAL);
        assertThat(db.units("OS1")).containsExactly("SPA|1|PENDING|-");
    }

    @Test
    void startAndCompleteAreRecordedOnce() {
        db.counter("OS1", line(SERVICE, "CUT", 2));
        String before = orderRow("OS1");
        claim("OS1", "CUT", "T1");
        assertThat(times("T1")).isEqualTo("-|-|0");

        port.start("E1", "T1");
        db.sql.update("UPDATE ord_fulfillment_unit SET started_at='2026-12-23 11:00:00' WHERE task_no='T1'");
        port.start("E1", "T1");
        port.complete("E1", "T1");
        db.sql.update("UPDATE ord_fulfillment_unit SET finished_at='2026-12-23 12:00:00' WHERE task_no='T1'");
        port.complete("E1", "T1");
        port.start("E1", "T1");
        assertThat(times("T1")).isEqualTo("2026-12-23 11:00:00|2026-12-23 12:00:00|1");
        assertThat(db.units("OS1")).containsExactly("CUT|1|DONE|T1", "CUT|2|PENDING|-");
        assertThat(claim("OS1", "CUT", "T1").ordinal()).as("做完以后才到的重复认领").isEqualTo(1);
        assertThat(orderRow("OS1")).as("只改单元，不改订单").isEqualTo(before);

        claim("OS1", "CUT", "T2");
        port.complete("E1", "T2");
        assertThat(db.units("OS1")).as("没报开始也能报完成").containsExactly("CUT|1|DONE|T1", "CUT|2|DONE|T2");
        refused(() -> port.start("E1", "T9"), ErrorCode.NOT_FOUND);
        refused(() -> port.complete("E1", "T9"), ErrorCode.NOT_FOUND);
        refused(() -> port.complete("E2", "T1"), ErrorCode.NOT_FOUND);
    }

    @Test
    void releasedShareCanBeClaimedAgainButAFinishedOneCannotBeReleased() {
        db.counter("OS1", line(SERVICE, "CUT", 1));
        claim("OS1", "CUT", "T1");
        port.start("E1", "T1");
        port.release("E1", "T1");
        port.release("E1", "T1");
        assertThat(db.units("OS1")).containsExactly("CUT|1|PENDING|-");
        assertThat(db.sql.queryForObject("SELECT COUNT(*) FROM ord_fulfillment_unit WHERE work_order_no IS NULL"
                + " AND started_at IS NULL", Integer.class)).isEqualTo(1);

        claim("OS1", "CUT", "T2");
        port.release("E1", "T1");
        assertThat(db.units("OS1")).as("迟到的放回不影响后来的任务").containsExactly("CUT|1|DOING|T2");
        port.complete("E1", "T2");
        refused(() -> port.release("E1", "T2"), ErrorCode.ORDER_STATE_ILLEGAL);
        assertThat(db.units("OS1")).containsExactly("CUT|1|DONE|T2");
    }

    /** 行业自己卖的不登记，行业端口也就看不到、认领不了 */
    @Test
    void ordersSoldByAnIndustryAreInvisible() {
        db.order("OS1", Caller.BEAUTY, Admission.STORE_SALE, OrdSubOrder.COMPLETED, line(SERVICE, "CUT", 1));
        assertThat(port.list("E1", "S1", null, 20).orders()).isEmpty();
        refused(() -> port.claim(new ClaimCommand("E1", "S1", "OS1", "LN1", "T1", "WO1")), ErrorCode.ORDER_STATE_ILLEGAL);
    }

    @Test
    void twoTasksRacingForTheLastShareGetOneWinner() throws Exception {
        for (int round = 0; round < 10; round++) {
            String no = "RACE" + round;
            db.counter(no, line(SERVICE, "CUT", 1));
            String[] tasks = {"A" + round, "B" + round};
            assertThat(race(() -> claim(no, "CUT", tasks[0]), () -> claim(no, "CUT", tasks[1])))
                    .containsExactlyInAnyOrder("won", ErrorCode.ORDER_STATE_ILLEGAL.name());
        }
    }

    /** 锁的是两张不同的订单，靠唯一键 uk_seu_task 只让一边成功 */
    @Test
    void oneTaskRacingForTwoOrdersGetsOnlyOne() throws Exception {
        for (int round = 0; round < 10; round++) {
            String task = "T" + round;
            String[] nos = {"LEFT" + round, "RIGHT" + round};
            db.counter(nos[0], line(SERVICE, "CUT", 1));
            db.counter(nos[1], line(SERVICE, "CUT", 1));
            assertThat(race(() -> claim(nos[0], "CUT", task), () -> claim(nos[1], "CUT", task)))
                    .containsExactlyInAnyOrder("won", ErrorCode.CONFLICT.name());
        }
    }

    private static List<String> race(Runnable left, Runnable right) throws Exception {
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = new ArrayList<Future<String>>();
            for (Runnable attempt : List.of(left, right)) {
                results.add(pool.submit(() -> {
                    go.await();
                    try {
                        attempt.run();
                        return "won";
                    } catch (BizException e) {
                        return e.errorCode().name();
                    }
                }));
            }
            go.countDown();
            return List.of(results.get(0).get(), results.get(1).get());
        }
    }

    // ------------------------------------------------------------------

    /** 线上由代理开事务，这里手工开，锁订单那一步才锁得住 */
    private Claimed claim(String orderNo, String sku, String taskNo) {
        var command = new ClaimCommand("E1", "S1", orderNo, lineNo(orderNo, sku), taskNo, "WO1");
        return db.tx.execute(s -> port.claim(command));
    }

    private String lineNo(String orderNo, String sku) {
        return db.sql.queryForObject("SELECT line_no FROM ord_item WHERE store_order_no=? AND sku_no=?", String.class,
                orderNo, sku);
    }

    private String orderRow(String orderNo) {
        return db.sql.queryForMap("SELECT * FROM ord_store_order WHERE store_order_no=?", orderNo).toString();
    }

    private String times(String taskNo) {
        return db.sql.queryForObject("SELECT CONCAT(COALESCE(FORMATDATETIME(started_at,'yyyy-MM-dd HH:mm:ss'),'-'),'|',"
                + "COALESCE(FORMATDATETIME(finished_at,'yyyy-MM-dd HH:mm:ss'),'-'),'|',CAST(COALESCE(done_qty,0) AS INT))"
                + " FROM ord_fulfillment_unit WHERE task_no=?", String.class, taskNo);
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
