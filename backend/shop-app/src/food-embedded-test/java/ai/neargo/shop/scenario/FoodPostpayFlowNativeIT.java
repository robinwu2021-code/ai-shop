package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.food.FoodOutboxRouting;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 先吃后付整条链：开台 → 顾客入桌 → 下单进厨房 → 开工扣料 → 退一道菜 → 结帐 → 收款 → 关单 → 收回顾客会话。 */
class FoodPostpayFlowNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() { dropLegacyPartyChecks(); }

    @Test
    void memberTableEatsFirstThenPaysAndTheGuestSessionEnds() throws Exception {
        var buyer = buyer();
        eatThenPay(buyer, Map.of("buyerNo", buyer.userNo()));
    }

    /** 没有会员号的桌：交易库的约束要先放行，用的就是上线要执行的那份脚本 */
    @Test
    void walkInTableEatsFirstThenPaysOnceTheTradeConstraintAllowsIt() throws Exception {
        allowWalkInOrders();
        eatThenPay(buyer(), Map.of());
    }

    private void eatThenPay(Buyer buyer, Map<String, Object> place) throws Exception {
        var table = host.table(staff);
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(table), staff, host.key())
                .path("check").path("checkNo").asString();
        var session = scan(table, buyer);
        String sessionNo = session.path("sessionNo").asString();
        String access = session.path("accessToken").asString();
        host.post("/biz/x/food/session/authorize", Map.of("checkNo", check, "sessionNo", sessionNo,
                "version", sql.queryForObject("SELECT version FROM " + ind("fnb_guest_session") + " WHERE session_no=?", Long.class,
                        sessionNo)), staff, host.key());
        assertThat(guestMenus(sessionNo, access, buyer)).containsExactly(menu.number());

        String batch = staffPlace(Map.of("checkNo", check), place).path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        assertThat(returnOneDish(batch).path("pending").asBoolean()).isFalse();

        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), staff, host.key());
        String settlementNo = settlement.path("settlementNo").asString();
        long due = settlement.path("dueMinor").asLong();
        assertThat(due).as("只收没退的那一道").isEqualTo(sql.queryForObject(
                "SELECT price FROM prd_sku WHERE sku_no=? AND market='TW'", Long.class, menu.skuNo()));
        assertThat(checkStatus(check)).isEqualTo("SETTLING");

        collect(settlement.path("storeOrderNo").asString(), due);

        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?", settlementNo))
                .isEqualTo("SETTLED");
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check)).isEqualTo("CLOSED");
        // 同一张桌单的事件按发生顺序投：开台、结帐中都不动会话，关单才收回
        var events = sql.queryForList("SELECT event_no FROM sys_outbox WHERE aggregate_id=?"
                + " AND event_type='FOOD_CHECK_CHANGED' ORDER BY id", String.class, check);
        for (String event : events) {
            assertThat(revoked(sessionNo)).isFalse();
            host.deliver(event, FoodOutboxRouting.CHECK_SESSIONS_HANDLER);
        }
        // 结完帐还能退做好的那道，钱从结帐的门店订单退
        var refund = returnDish(batch, foodLines(batch).getFirst()).path("refund");
        assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        assertThat(refund.path("amountMinor").asLong()).isEqualTo(due / 100 * 100);
        assertThat(revoked(sessionNo)).as("关单后顾客手上的桌码会话收回").isTrue();
    }

    /** 分道上菜：排了道次的菜下单后等叫，叫起才能做；没排的照常做 */
    @Test
    void aDishInALaterCourseWaitsUntilItIsFired() throws Exception {
        var table = host.table(staff);
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(table), staff, host.key())
                .path("check").path("checkNo").asString();
        var course = host.post("/biz/x/food/course/create", Map.of("checkNo", check, "name", "主菜", "sequenceNo", 2),
                staff, host.key());
        String courseNo = course.path("courseNo").asString();
        courses.put("B", courseNo);
        String batch = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        assertThat(taskStatus(batch, "A")).containsOnly("QUEUED");
        assertThat(taskStatus(batch, "B")).containsOnly("HELD");

        host.post("/biz/x/food/course/status/update", Map.of("courseNo", courseNo, "version",
                course.path("version").asLong(), "action", "FIRE"), staff, host.key());
        assertThat(taskStatus(batch, "B")).containsOnly("QUEUED");
        assertThat(host.post("/biz/x/food/course/list", Map.of("checkNo", check), staff, host.key())
                .path(0).path("status").asString()).isEqualTo("FIRED");
        // 叫起之后才加的同道菜直接做，不再等
        String later = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(later);
        assertThat(taskStatus(later, "B")).containsOnly("QUEUED");
    }

    private List<String> taskStatus(String batch, String ref) {
        return sql.queryForList("SELECT t.status FROM " + ind("fnb_kitchen_task") + " t JOIN " + ind("fnb_order_line")
                + " l ON l.food_line_no=t.food_line_no WHERE l.batch_no=? AND l.source_line_ref=?", String.class,
                batch, ref);
    }

    private boolean revoked(String sessionNo) {
        return sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_guest_session") + " WHERE session_no=? AND revoked_at IS NOT NULL",
                Long.class, sessionNo) == 1;
    }

    private String checkStatus(String check) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", String.class, check);
    }
}
