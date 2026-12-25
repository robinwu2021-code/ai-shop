package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.OpenCollectionPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * 先吃后付场景里别的整链没走到的步骤：顾客自己点并加菜、换台、加桌、并桌、换菜、驳回与撤回退菜、
 * 取消结帐再结、按人数、金额、菜分开付现金、请求结帐、没点菜就取消开台。
 */
class FoodPostpaySceneNativeIT extends FoodPayFlowNativeSupport {
    /** 取消结帐前要去支付服务作废没收完的款；这里没有支付服务，也没有这样的款 */
    @MockitoBean OpenCollectionPort collections;

    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() { dropLegacyPartyChecks(); }

    /** SF-02、SF-03、SF-05、SF-07、SF-08 */
    @Test
    void guestsOrderTwiceChangeTablesAndPayTheirOwnShares() throws Exception {
        when(collections.voidOpen(any(), any(), any())).thenReturn(true);
        var seated = seat();
        var session = json.valueToTree(Map.of("checkNo", seated.check(), "sessionNo", seated.sessionNo(),
                "accessToken", seated.access()));
        String first = customerPlace(session, seated.buyer()).placed().path("batchNo").asString();
        String second = customerPlace(session, seated.buyer()).placed().path("batchNo").asString();
        assertThat(second).isNotEqualTo(first);
        for (String batch : List.of(first, second)) {
            toKitchen(batch);
            for (String dish : foodLines(batch)) cook(dish, batch);
        }

        var to = host.table(staff);
        changeTables("transfer", seated.check(), Map.of("targetTableNos", List.of(to.path("tableNo").asString())),
                tables(seated.check()).getFirst(), to.path("tableNo").asString());
        assertThat(tables(seated.check())).containsExactly(to.path("tableNo").asString());
        String extra = host.table(staff).path("tableNo").asString();
        changeTables("combine-tables", seated.check(), Map.of(), extra);
        assertThat(tables(seated.check())).containsExactlyInAnyOrder(to.path("tableNo").asString(), extra);
        for (String batch : List.of(first, second)) serve(batch, foodLines(batch).toArray(String[]::new));

        String cancelled = checkout(seated.check());
        host.post("/biz/store-orders/" + cancelled + "/cancel", Map.of("reason", "native add"), staff, host.key());
        assertThat(await("OPEN", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .as("取消结帐后又能点菜").isEqualTo("OPEN");

        String order = checkout(seated.check());
        var plan = host.post("/biz/store-orders/split-plans/create", Map.of("storeOrderNo", order, "mode", "BY_PERSON",
                "persons", 2, "reason", "native split"), staff, host.key());
        long total = 0;
        for (var share : plan.path("shares")) {
            assertThat(checkStatus(seated.check())).as("还没收齐").isEqualTo("SETTLING");
            long due = share.path("dueMinor").asLong();
            total += due;
            payCash(order, due, share.path("shareNo").asString());
        }
        assertThat(total).isEqualTo(4 * dishPrice());
        assertClosed(seated.check());
    }

    /** SF-04：驳回、顾客撤回都不动帐也不停做；换菜两种走法，帐单只算换上的那道 */
    @Test
    void dishIsSwappedAndRefusedReturnsChangeNothing() throws Exception {
        var seated = seat();
        var session = json.valueToTree(Map.of("checkNo", seated.check(), "sessionNo", seated.sessionNo(),
                "accessToken", seated.access()));
        String batch = customerPlace(session, seated.buyer()).placed().path("batchNo").asString();
        toKitchen(batch);
        long full = bill(seated).path("payableMinor").asLong();
        assertThat(full).isEqualTo(2 * dishPrice());

        var refused = guestAsksToReturn(seated, batch);
        assertThat(host.post("/biz/x/food/return/reject", Map.of("returnNo", refused.path("returnNo").asString(),
                "version", returnVersion(refused), "reason", "native reject"), staff, host.key())
                .path("status").asString()).isEqualTo("REJECTED");
        var withdrawn = guestAsksToReturn(seated, batch);
        assertThat(mp("/mp/x/food/return/cancel", Map.of("sessionNo", seated.sessionNo(), "returnNo",
                withdrawn.path("returnNo").asString()), seated.buyer(), seated.access()).path("status").asString())
                .isEqualTo("CANCELLED");
        assertThat(bill(seated).path("payableMinor").asLong()).isEqualTo(full);
        assertThat(dishesInKitchen(batch)).isEqualTo(2);

        // 6a：批准时就带上换的那辆车
        String cart = staffCart(Map.of("checkNo", seated.check()));
        var approved = approveWith(askToReturn(batch, foodLines(batch).getFirst()), Map.of("replacementCartNo", cart));
        assertThat(bill(seated).path("payableMinor").asLong()).isEqualTo(dishPrice());
        String swapped = submit(cart, Map.of("buyerNo", seated.buyer().userNo())).path("batchNo").asString();
        assertThat(link(approved, swapped).path("replacementBatchNo").asString()).isEqualTo(swapped);
        assertThat(bill(seated).path("payableMinor").asLong()).isEqualTo(3 * dishPrice());

        // 6b：先退，之后点的那批再连回来
        var returned = approveWith(askToReturn(batch, foodLines(batch).getLast()), Map.of());
        String later = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        assertThat(link(returned, later).path("replacementBatchNo").asString()).isEqualTo(later);
        assertThat(bill(seated).path("payableMinor").asLong()).isEqualTo(4 * dishPrice());

        for (String placed : List.of(swapped, later)) serveAll(placed);
        payCash(checkout(seated.check()), 4 * dishPrice(), null);
        assertClosed(seated.check());
    }

    /** SF-05：两桌合成一张帐，原来那桌放出来，一次收清 */
    @Test
    void twoTablesBecomeOneBill() throws Exception {
        var from = seat();
        var into = seat();
        String moved = staffPlace(Map.of("checkNo", from.check()), Map.of("buyerNo", from.buyer().userNo()))
                .path("batchNo").asString();
        String own = staffPlace(Map.of("checkNo", into.check()), Map.of("buyerNo", into.buyer().userNo()))
                .path("batchNo").asString();
        for (String batch : List.of(moved, own)) toKitchen(batch);

        var merged = host.post("/biz/x/food/check/merge", Map.of("source", Map.of("checkNo", from.check(), "version",
                host.checkVersion(from.check())), "target", Map.of("checkNo", into.check(), "version",
                host.checkVersion(into.check())), "reason", "native merge"), staff, host.key());
        assertThat(merged.path("targetCheckNo").asString()).isEqualTo(into.check());
        assertThat(tables(from.check())).as("原来那桌放出来").isEmpty();
        assertThat(bill(into).path("payableMinor").asLong()).isEqualTo(4 * dishPrice());

        for (String batch : List.of(moved, own)) serveAll(batch);
        for (String batch : List.of(moved, own)) refusedBeforeCheckout(batch);
        String order = checkout(into.check());
        payCash(order, 4 * dishPrice(), null);
        assertThat(tradeSql().queryForObject("SELECT SUM(amount_minor) FROM ord_payment WHERE store_order_no=?",
                Long.class, order)).as("结帐单照常收现金").isEqualTo(4 * dishPrice());
        assertClosed(into.check());
    }

    /** 结帐前的点菜单不能单独收：记现金、「＋收款」都拒，一笔钱也没记上 */
    private void refusedBeforeCheckout(String batch) throws Exception {
        String order = sql.queryForObject("SELECT store_order_no FROM " + ind("fnb_core_order_binding")
                + " WHERE batch_no=?", String.class, batch);
        for (var ask : Map.of("/biz/payment/offline-records", Map.of("amountMinor", 10000, "currency", "TWD", "method",
                "CASH", "orderNo", order), "/biz/payment/collection", Map.of("amountMinor", 10000, "subject", "native",
                "bizNo", order, "presentAs", "QR", "requestKey", host.key())).entrySet()) {
            var refused = host.request("POST", ask.getKey(), ask.getValue(), staff, host.key());
            assertThat(refused.path("code").asInt()).as(refused.toString()).isEqualTo(20052);
        }
        assertThat(tradeSql().queryForObject("SELECT COUNT(*) FROM ord_payment WHERE store_order_no=?", Long.class, order))
                .isZero();
    }

    /** SF-08：按金额分好又取消，改成各付各的菜 */
    @Test
    void billIsSplitByAmountThenByDish() throws Exception {
        var seated = seat();
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        serveAll(batch);
        String order = checkout(seated.check());
        long total = 2 * dishPrice();

        var byAmount = split(order, Map.of("mode", "BY_AMOUNT", "amounts", List.of(100, total - 100)));
        assertThat(byAmount.path("shares").valueStream().map(share -> share.path("dueMinor").asLong()).toList())
                .containsExactly(100L, total - 100);
        assertThat(host.post("/biz/store-orders/split-plans/cancel", Map.of("planNo",
                byAmount.path("planNo").asString(), "reason", "native again"), staff, host.key())
                .path("status").asString()).isEqualTo("CANCELLED");

        var dishes = new ArrayList<Map<String, Object>>();
        var quantities = tradeSql().queryForList("SELECT qty FROM ord_item WHERE store_order_no=? ORDER BY id",
                Integer.class, order);
        for (int line = 0; line < quantities.size(); line++)
            for (int one = 0; one < quantities.get(line); one++)
                dishes.add(Map.of("lines", List.of(Map.of("lineNo", line + 1, "quantity", 1))));
        var byDish = split(order, Map.of("mode", "BY_LINE", "shares", dishes, "proratedLineNos", List.of()));
        assertThat(byDish.path("shares").valueStream().map(share -> share.path("dueMinor").asLong()).toList())
                .containsExactly(dishPrice(), dishPrice());
        for (var share : byDish.path("shares")) {
            assertThat(checkStatus(seated.check())).as("还没收齐").isEqualTo("SETTLING");
            payCash(order, share.path("dueMinor").asLong(), share.path("shareNo").asString());
        }
        assertClosed(seated.check());
    }

    /** SF-10：顾客请求结帐，重复按算一次，店里收到 */
    @Test
    void guestAsksForTheBill() throws Exception {
        var seated = seat();
        var body = Map.of("sessionNo", seated.sessionNo(), "kind", "BILL");
        var call = mp("/mp/x/food/service-call/create", body, seated.buyer(), seated.access());
        assertThat(mp("/mp/x/food/service-call/create", body, seated.buyer(), seated.access())).isEqualTo(call);
        String event = event(call.path("callNo").asString(), "CUSTOMER_CALL");
        host.deliver(event, "food-notice-v1");
        assertThat(notice("CUSTOMER_CALL:" + event).text()).contains("結");
    }

    /** SF-11：开错台，一道菜没点就取消，桌子放回，没有留下单 */
    @Test
    void tableOpenedByMistakeIsReleased() throws Exception {
        var seated = seat();
        host.post("/biz/x/food/check/clear", Map.of("checkNo", seated.check(), "version",
                host.checkVersion(seated.check()), "reason", "native mistake", "occupancyNos",
                sql.queryForList("SELECT occupancy_no FROM " + ind("fnb_table_occupancy")
                        + " WHERE check_no=? AND ended_at IS NULL", String.class, seated.check())), staff, host.key());
        assertThat(checkStatus(seated.check())).isEqualTo("VOIDED");
        assertThat(tables(seated.check())).isEmpty();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_settlement WHERE quote_ref LIKE ?",
                Long.class, "%" + seated.check())).isZero();
    }

    /** 菜行编号是顾客自己点菜时给的那个 */
    private JsonNode guestAsksToReturn(Seated seated, String batch) throws Exception {
        return mp("/mp/x/food/return/apply", Map.of("sessionNo", seated.sessionNo(), "batchNo", batch, "lines",
                List.of(Map.of("sourceLineRef", "A", "quantity", 1)), "reason", "native return"),
                seated.buyer(), seated.access());
    }

    private long returnVersion(JsonNode asked) {
        return sql.queryForObject("SELECT version FROM fnb_return WHERE return_no=?", Long.class,
                asked.path("returnNo").asString());
    }

    private JsonNode askToReturn(String batch, String dish) throws Exception {
        return host.post("/biz/x/food/batches/" + batch + "/business-returns", Map.of("batchVersion",
                batchVersion(batch), "lines", List.of(Map.of("foodLineNo", dish, "qty", 1)), "reason",
                "native swap"), staff, host.key());
    }

    private JsonNode link(JsonNode approved, String batch) throws Exception {
        return host.post("/biz/x/food/business-returns/" + approved.path("returnNo").asString()
                + ":link-replacement", Map.of("version", approved.path("version").asLong(), "replacementBatchNo", batch,
                "reason", "native swap"), staff, host.key());
    }

    private JsonNode split(String order, Map<String, Object> how) throws Exception {
        var body = new HashMap<>(how);
        body.put("storeOrderNo", order);
        body.put("reason", "native split");
        return host.post("/biz/store-orders/split-plans/create", body, staff, host.key());
    }

    private void payCash(String order, long amount, String share) throws Exception {
        var body = new HashMap<String, Object>(Map.of("amountMinor", amount, "currency", "TWD", "method", "CASH",
                "orderNo", order));
        if (share != null) body.put("splitShareNo", share);
        host.post("/biz/payment/offline-records", body, staff, host.key());
    }

    private String checkout(String check) throws Exception {
        return host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), staff, host.key())
                .path("storeOrderNo").asString();
    }

    private void changeTables(String action, String check, Map<String, Object> what, String... touched)
            throws Exception {
        var body = new HashMap<>(what);
        body.put("checkNo", check);
        body.put("version", host.checkVersion(check));
        body.put("reason", "native " + action);
        body.put("tableVersions", Arrays.stream(touched).map(table -> Map.of("tableNo", table, "version",
                sql.queryForObject("SELECT version FROM " + ind("fnb_table") + " WHERE table_no=?", Long.class, table)))
                .toList());
        host.post("/biz/x/food/check/" + action, body, staff, host.key());
    }

    private List<String> tables(String check) {
        return sql.queryForList("SELECT table_no FROM " + ind("fnb_table_occupancy")
                + " WHERE check_no=? AND ended_at IS NULL", String.class, check);
    }

    private String checkStatus(String check) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", String.class, check);
    }
}
