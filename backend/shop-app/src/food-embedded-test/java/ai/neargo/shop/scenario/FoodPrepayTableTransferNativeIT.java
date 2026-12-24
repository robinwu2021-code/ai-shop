package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.food.service.FoodMaintenanceService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

/** 先付、已付款的桌换到空桌：整链、拒绝、并发、每一步中断后补做、换桌当口提交的新单。 */
@TestPropertySource(properties = "shop.print.enabled=true")
class FoodPrepayTableTransferNativeIT extends FoodPayFlowNativeSupport {
    @Autowired FoodMaintenanceService maintenance;

    @Override String payPolicy() { return "PREPAY"; }

    /** 这里下的单多，原来那点原料不够 */
    @BeforeEach
    void moreMaterial() {
        var stock = FoodInventoryService.get();
        for (String item : stock.sql().queryForList("SELECT DISTINCT item_id FROM inv_stock_balance", String.class))
            stock.receive("M0001", STORE, item, 100);
    }

    /** 一桌先付客人：已付一单，车里还有一道没下单 */
    record Party(String table, String batch, JsonNode session, Buyer buyer, String cart) { }

    @Test
    void paidTableMovesAndIsServedAndClearedAtTheNewTable() throws Exception {
        var party = party();
        String to = freeTable();
        var before = occupancies(party.table()).getFirst();
        // 新桌上先有人扫了码、还没点
        var passer = buyer();
        var passing = scan(at(to), passer);
        cart(passing, passer);

        String key = host.key();
        var body = body(party.table(), to);
        var done = host.post(PATH, body, staff, key).path("operation");
        assertThat(done.path("status").asString()).isEqualTo("SUCCEEDED");
        String operation = done.path("operationNo").asString();
        assertThat(host.post(PATH, body, staff, key).path("operation")).as("重放是同一次").isEqualTo(done);
        assertThat(host.post("/biz/x/food/table-operation/get", Map.of("operationNo", operation), staff, host.key())
                .path("operation").path("status").asString()).isEqualTo("SUCCEEDED");

        assertMoved(party, to);
        assertThatThrownBy(() -> cart(passing, passer)).as("新桌原来扫码的人已撤").isInstanceOf(AssertionError.class);
        var mine = mp("/mp/x/food/batch/get", Map.of("batchNo", party.batch(), "sessionNo",
                party.session().path("sessionNo").asString()), party.buyer(),
                party.session().path("accessToken").asString());
        assertThat(mine.path("tableNo").asString()).as("顾客不用重新扫码").isEqualTo(to);

        var old = occupancies(party.table()).getFirst();
        var now = occupancies(to).getFirst();
        assertThat(old.path("endReason").asString()).isEqualTo("MOVED");
        assertThat(old.path("movedTo").path("tableNo").asString()).isEqualTo(to);
        assertThat(now.path("movedFrom").path("tableNo").asString()).isEqualTo(party.table());
        for (var move : List.of(old.path("movedTo"), now.path("movedFrom"))) {
            assertThat(move.path("operationNo").asString()).isEqualTo(operation);
            assertThat(move.path("operatorNo").asString()).isNotBlank();
            assertThat(move.path("movedAt")).isEqualTo(old.path("endedAt"));
        }
        for (String same : List.of("startedAt", "partySize", "sourceNo"))
            assertThat(now.path(same)).as("计时与人数不重算：" + same).isEqualTo(before.path(same));
        assertThat(sql.queryForList("SELECT DISTINCT created_by FROM " + ind("fnb_table_occupancy")
                + " WHERE table_no IN (?,?)", String.class, party.table(), to)).as("开台人照旧").hasSize(1);

        host.deliver(movedEvents(party.table()).getFirst(), "food-print-v1");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_print_fact")
                + " WHERE source_type='FOOD_TABLE_TRANSFER' AND source_no=?", Long.class, operation))
                .as("后厨收到换台单").isPositive();

        for (String dish : foodLines(party.batch())) cook(dish, party.batch());
        serve(party.batch(), foodLines(party.batch()).toArray(String[]::new));
        assertThat(clean(party.table())).isEqualTo("IDLE");
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(party.table())).as("原桌清台后不会又被占上").isEqualTo("IDLE");
        var records = host.post("/biz/x/food/table/record/list", Map.of("batchNo", party.batch(), "size", 100), staff,
                host.key()).path("records").valueStream().toList();
        assertThat(records).extracting(row -> row.path("action").asString())
                .contains("PLACE_ORDER", "PAID", "SEATED", "SERVE").containsOnlyOnce("TRANSFER");
        assertThat(records).allSatisfy(row -> assertThat(Instant.parse(row.path("occurredAt").asString()))
                .as(row.toString()).isBetween(Instant.now().minusSeconds(1800), Instant.now().plusSeconds(60)));
        assertThat(turnover(to)).isEqualTo("IN_USE");
        assertThat(clean(to)).isEqualTo("IDLE");
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(to)).isEqualTo("IDLE");
        assertThat(host.post("/biz/x/food/table/record/list", Map.of("batchNo", party.batch(), "size", 100), staff,
                host.key()).path("records").valueStream().map(row -> row.path("action").asString()).toList())
                .as("原桌、新桌各清一次").filteredOn("CLEAN_TABLE"::equals).hasSize(2);
    }

    /** 换到刚走了一桌客人的桌：上一桌的离开不算在换过来的单头上；还能再换回去 */
    @Test
    void movesToATableWhosePreviousGuestsLeftAndBack() throws Exception {
        var party = party();
        var earlier = party();
        assertThat(clean(earlier.table())).isEqualTo("IDLE");
        assertThat(transfer(party.table(), earlier.table()).path("status").asString()).isEqualTo("SUCCEEDED");
        assertMoved(party, earlier.table());
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(earlier.table())).isEqualTo("IN_USE");
        assertThat(tableOf(earlier.batch())).as("上一桌的单不跟着走").isEqualTo(earlier.table());

        clean(party.table());
        assertThat(transfer(earlier.table(), party.table()).path("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(tableOf(party.batch())).isEqualTo(party.table());
        assertThat(turnover(party.table())).isEqualTo("IN_USE");
    }

    @Test
    void refusesWithTheReason() throws Exception {
        var party = party();
        String free = freeTable();
        assertThat(code(freeTable(), free)).as("原桌没有先付客人").isEqualTo(80115);
        var other = party();
        assertThat(code(party.table(), other.table())).as("目标桌有人").isEqualTo(80116);
        var busy = scan(at(free), other.buyer());
        fill(busy, other.buyer());
        assertThat(code(party.table(), free)).as("目标桌正在点餐").isEqualTo(80118);
        assertThat(code(party.table(), party.table())).isEqualTo(10400);
        var stale = new java.util.HashMap<>(body(party.table(), freeTable()));
        stale.put("fromVersion", 9999);
        assertThat(host.request("POST", PATH, stale, staff, host.key()).path("code").asInt()).isEqualTo(10409);

        // 同桌又下了一单还没付
        customerPlace(party.session(), party.buyer());
        assertThat(code(party.table(), freeTable())).as("还有没付的单").isEqualTo(80117);
        assertThat(turnover(party.table())).isEqualTo("IN_USE");
        assertThat(movedEvents(party.table())).isEmpty();
    }

    /** 离预约不到 2 小时的桌：先付的客人换不过去，也不能直接在那桌下单；已经坐着的可以再点 */
    @Test
    void aTableReservedSoonTakesNoWalkInsButKeepsServingItsGuests() throws Exception {
        var party = paidParty();
        String soon = freeTable();
        reserve(soon, 90);
        String later = freeTable();
        reserve(later, 180);
        assertThat(code(party.table(), soon)).isEqualTo(80139);
        assertThat(turnover(party.table())).as("原桌不动").isEqualTo("IN_USE");
        String cart = staffCart(Map.of());
        assertThat(host.request("POST", "/biz/x/food/batch/place", quoted(cart, Map.of("buyerNo", buyer().userNo(),
                "tableNo", soon)), staff, host.key()).path("code").asInt()).isEqualTo(80139);

        var guest = buyer();
        var session = scan(at(soon), guest);
        assertThatThrownBy(() -> customerPlace(session, guest)).as("顾客自己扫码下单也一样").hasMessageContaining("80139");

        assertThat(transfer(party.table(), later).path("status").asString()).isEqualTo("SUCCEEDED");
        sql.update("UPDATE " + ind("fnb_reservation") + " r JOIN " + ind("fnb_reservation_table")
                + " t ON t.reservation_no=r.reservation_no SET r.start_at=TIMESTAMPADD(MINUTE,30,UTC_TIMESTAMP(3))"
                + " WHERE t.table_no=?", later);
        assertThat(customerPlace(party.session(), party.buyer()).placed().path("tableNo").asString())
                .as("坐着的客人加点").isEqualTo(later);
    }

    private void reserve(String table, int minutes) throws Exception {
        var start = Instant.now().plus(minutes, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        host.post("/biz/x/food/stores/" + STORE + "/reservations", Map.of("partySize", 2, "startAt", start.toString(),
                "endAt", start.plus(1, ChronoUnit.HOURS).toString(), "contactRef", "guest", "tables",
                List.of(Map.of("tableNo", table, "version", version(table)))), staff, host.key());
    }

    @Test
    void onlyOneOfTwoSimultaneousTransfersWins() throws Exception {
        var party = party();
        assertThat(race(body(party.table(), freeTable()), body(party.table(), freeTable())))
                .as("同一桌同时换去两张桌").containsOnlyOnce(0);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_table_occupancy")
                + " WHERE source_no=? AND ended_at IS NULL", Long.class, party.batch())).isOne();

        var one = party();
        var two = party();
        String to = freeTable();
        assertThat(race(body(one.table(), to), body(two.table(), to))).as("两桌同时换到一张桌").containsOnlyOnce(0);
        assertThat(List.of(tableOf(one.batch()), tableOf(two.batch()))).containsOnlyOnce(to);
    }

    /** 每一步各中断一次：桌已经换了，后面的由后台做完；做完之前两张桌不能清、不能再换 */
    @Test
    void anInterruptedStepIsFinishedInTheBackground() throws Exception {
        for (var step : List.of(new String[] {"fnb_guest_session", ""}, new String[] {"fnb_check_cart", ""},
                new String[] {"fnb_table_operation", ""}, new String[] {"fnb_order_batch", ""},
                new String[] {"fnb_table_operation", "NEW.status='APPLIED'"})) {
            var party = party();
            String to = freeTable();
            String broken = "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='interrupted'";
            trigger(step[0], step[1].isEmpty() ? broken : "IF " + step[1] + " THEN " + broken + "; END IF");
            JsonNode result;
            try {
                result = transfer(party.table(), to);
            } finally {
                dropTrigger();
            }
            assertThat(result.path("status").asString()).as(step[0] + step[1]).isEqualTo("RECOVERING");
            assertThat(turnover(to)).isEqualTo("IN_USE");
            for (String table : List.of(party.table(), to))
                assertThat(host.request("POST", "/biz/x/food/table/clean", Map.of("tableNo", table, "version",
                        version(table)), staff, host.key()).path("code").asInt()).isEqualTo(80119);
            assertThat(code(to, freeTable())).isEqualTo(80119);

            sql.update("UPDATE " + ind("fnb_table_operation") + " SET updated_at=DATE_SUB(updated_at,INTERVAL 2 MINUTE)"
                    + " WHERE operation_no=?", result.path("operationNo").asString());
            maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
            assertThat(operationStatus(result)).as(step[0] + step[1]).isEqualTo("APPLIED");
            assertMoved(party, to);
            assertThat(movedEvents(party.table())).as("后厨只收一次").hasSize(1);
        }
    }

    /** 换桌查过没有在途的单之后、做完之前，刚好提交了一张新单：同一次换桌里一起带走 */
    @Test
    void anOrderCommittedDuringTheTransferMovesToo() throws Exception {
        var party = paidParty();
        String late = hiddenOrder(party);
        String to = freeTable();
        // 记下要搬哪几批的那一刻，新单才提交
        trigger("fnb_table_operation", "UPDATE " + ind("fnb_order_batch") + " SET deleted=0 WHERE batch_no='" + late + "'");
        JsonNode result;
        try {
            result = transfer(party.table(), to);
        } finally {
            dropTrigger();
        }
        assertThat(result.path("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(tableOf(party.batch())).isEqualTo(to);
        assertThat(tableOf(late)).isEqualTo(to);
        assertNotifiedTwice(party, late);
    }

    /** 比上面更晚：换桌已经做完才提交。原桌还没清，单跟到新桌，原桌不会又被占上 */
    @Test
    void anOrderCommittedAfterTheTransferFollows() throws Exception {
        var party = paidParty();
        String late = hiddenOrder(party);
        String to = freeTable();
        assertThat(transfer(party.table(), to).path("status").asString()).isEqualTo("SUCCEEDED");
        sql.update("UPDATE " + ind("fnb_order_batch") + " SET deleted=0 WHERE batch_no=?", late);
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(tableOf(late)).isEqualTo(to);
        assertThat(turnover(party.table())).isEqualTo("TO_CLEAN");
        assertNotifiedTwice(party, late);
    }

    private static final String PATH = "/biz/x/food/table/transfer";

    private Party party() throws Exception {
        var party = paidParty();
        return new Party(party.table(), party.batch(), party.session(), party.buyer(),
                fill(party.session(), party.buyer()));
    }

    /** 只有已付的单，没有车 */
    private Party paidParty() throws Exception {
        var table = host.table(staff);
        var buyer = buyer();
        var session = scan(table, buyer);
        return new Party(table.path("tableNo").asString(), paid(session, buyer), session, buyer, null);
    }

    private String paid(JsonNode session, Buyer buyer) throws Exception {
        var placed = customerPlace(session, buyer).placed();
        collect(placed.path("subOrderNo").asString(), placed.path("amountMinor").asLong());
        acceptPaid(placed.path("batchNo").asString(), placed.path("subOrderNo").asString());
        return placed.path("batchNo").asString();
    }

    /** 同桌再付一单，先当作还没提交（别的事务看不到） */
    private String hiddenOrder(Party party) throws Exception {
        String late = paid(party.session(), party.buyer());
        sql.update("UPDATE " + ind("fnb_order_batch") + " SET deleted=1 WHERE batch_no=?", late);
        return late;
    }

    private JsonNode cart(JsonNode session, Buyer buyer) throws Exception {
        return mp("/mp/x/food/cart/create", Map.of("storeNo", STORE, "sessionNo", session.path("sessionNo").asString(),
                "fulfillment", "DINE_IN"), buyer, session.path("accessToken").asString()).path("cart");
    }

    private String fill(JsonNode session, Buyer buyer) throws Exception {
        var cart = cart(session, buyer);
        mp("/mp/x/food/cart/replace-line", Map.of("cartNo", cart.path("cartNo").asString(), "sessionNo",
                session.path("sessionNo").asString(), "sourceLineRef", "C", "version", cart.path("version").asLong(),
                "line", line("C")), buyer, session.path("accessToken").asString());
        return cart.path("cartNo").asString();
    }

    private String freeTable() throws Exception {
        return host.table(staff).path("tableNo").asString();
    }

    private JsonNode at(String tableNo) {
        return json.valueToTree(Map.of("tableNo", tableNo));
    }

    private Map<String, Object> body(String from, String to) {
        return Map.of("fromTableNo", from, "fromVersion", version(from), "toTableNo", to, "toVersion", version(to),
                "reason", "客人要靠窗");
    }

    private JsonNode transfer(String from, String to) throws Exception {
        return host.post(PATH, body(from, to), staff, host.key()).path("operation");
    }

    private int code(String from, String to) throws Exception {
        return host.request("POST", PATH, body(from, to), staff, host.key()).path("code").asInt();
    }

    private List<Integer> race(Map<String, Object> first, Map<String, Object> second) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CyclicBarrier(2);
            var calls = java.util.stream.Stream.of(first, second).map(body -> (Callable<Integer>) () -> {
                gate.await();
                return host.request("POST", PATH, body, staff, host.key()).path("code").asInt();
            }).toList();
            var codes = new java.util.ArrayList<Integer>();
            for (var each : pool.invokeAll(calls)) codes.add(each.get());
            return codes;
        }
    }

    /** 单、车、会话都在新桌，原桌待清 */
    private void assertMoved(Party party, String to) throws Exception {
        assertThat(turnover(party.table())).isEqualTo("TO_CLEAN");
        assertThat(turnover(to)).isEqualTo("IN_USE");
        assertThat(host.post("/biz/x/food/batch/get", Map.of("batchNo", party.batch()), staff, host.key())
                .path("tableNo").asString()).isEqualTo(to);
        var listed = host.post("/biz/x/food/batch/list", Map.of("storeNo", STORE, "query", Map.of("page", 1, "size", 100)), staff, host.key())
                .path("records").valueStream()
                .filter(row -> party.batch().equals(row.path("batchNo").asString())).toList();
        assertThat(listed).hasSize(1);
        assertThat(listed.getFirst().path("tableNo").asString()).isEqualTo(to);
        assertThat(sql.queryForObject("SELECT table_no FROM " + ind("fnb_guest_session") + " WHERE session_no=?"
                + " AND revoked_at IS NULL", String.class, party.session().path("sessionNo").asString())).isEqualTo(to);
        var cart = cart(party.session(), party.buyer());
        assertThat(cart.path("cartNo").asString()).as("没下单的车跟着换").isEqualTo(party.cart());
        assertThat(cart.path("lines")).hasSize(1);
    }

    private void assertNotifiedTwice(Party party, String late) throws Exception {
        var events = movedEvents(party.table());
        assertThat(events).hasSize(2);
        for (String event : events) host.deliver(event, "food-print-v1");
        assertThat(sql.queryForObject("SELECT COUNT(DISTINCT source_no) FROM " + ind("fnb_print_fact")
                + " WHERE source_type='FOOD_TABLE_TRANSFER' AND source_no IN (SELECT JSON_UNQUOTE(JSON_EXTRACT("
                + "payload,'$.transferNo')) FROM sys_outbox WHERE event_no IN (?,?))", Long.class,
                events.get(0), events.get(1))).as("迟到的 " + late + " 也有换台单").isEqualTo(2);
    }

    private List<String> movedEvents(String from) {
        return sql.queryForList("SELECT event_no FROM sys_outbox WHERE aggregate_id=?"
                + " AND event_type='FOOD_PREPAY_TABLE_MOVED' ORDER BY id", String.class, from);
    }

    private List<JsonNode> occupancies(String tableNo) throws Exception {
        return host.post("/biz/x/food/table/occupancy/list", Map.of("tableNo", tableNo, "from",
                Instant.now().minus(1, ChronoUnit.DAYS).toString(), "page", 1, "size", 20), staff, host.key())
                .path("records").valueStream().toList();
    }

    private void trigger(String table, String action) {
        sql.execute("CREATE TRIGGER " + ind("food_transfer_probe") + " BEFORE UPDATE ON " + ind(table) + " FOR EACH ROW " + action);
    }

    private void dropTrigger() {
        sql.execute("DROP TRIGGER IF EXISTS " + ind("food_transfer_probe"));
    }

    private String operationStatus(JsonNode operation) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_table_operation") + " WHERE operation_no=?",
                String.class, operation.path("operationNo").asString());
    }

    private String tableOf(String batch) {
        return sql.queryForObject("SELECT table_no FROM " + ind("fnb_order_batch") + " WHERE batch_no=?",
                String.class, batch);
    }

    private long version(String tableNo) {
        return sql.queryForObject("SELECT version FROM " + ind("fnb_table") + " WHERE table_no=?", Long.class, tableNo);
    }

    private String turnover(String tableNo) {
        return sql.queryForObject("SELECT turnover_state FROM " + ind("fnb_table") + " WHERE table_no=?",
                String.class, tableNo);
    }

    private String clean(String tableNo) throws Exception {
        return host.post("/biz/x/food/table/clean", Map.of("tableNo", tableNo, "version", version(tableNo)), staff,
                host.key()).path("table").path("turnoverState").asString();
    }
}
