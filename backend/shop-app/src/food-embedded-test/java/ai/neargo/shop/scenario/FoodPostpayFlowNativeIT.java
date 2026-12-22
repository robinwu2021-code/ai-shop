package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.food.FoodOutboxRouting;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.util.Map;

/** 先吃后付整条链：开台 → 顾客入桌 → 下单进厨房 → 开工扣料 → 退一道菜 → 结帐 → 收款 → 关单 → 收回顾客会话。 */
class FoodPostpayFlowNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    /** 本机库由旧迁移链建，多两条正式交易库没有的顾客约束，会拒绝桌单的门店订单；去掉，与正式库一致 */
    @BeforeEach
    void matchTheRealTradeSchema() {
        for (var extra : Map.of("ord_pay_group", "ck_counter_order_party",
                "ord_store_order", "ck_counter_sub_party").entrySet())
            if (sql.queryForObject("SELECT COUNT(*) FROM information_schema.check_constraints"
                    + " WHERE constraint_schema=DATABASE() AND constraint_name=?", Long.class, extra.getValue()) == 1)
                sql.execute("ALTER TABLE " + extra.getKey() + " DROP CHECK " + extra.getValue());
    }

    @Test
    void memberTableEatsFirstThenPaysAndTheGuestSessionEnds() throws Exception {
        var buyer = buyer();
        eatThenPay(buyer, Map.of("buyerNo", buyer.userNo()));
    }

    /** 没有会员号的桌：交易库的约束要先放行，用的就是上线要执行的那份脚本 */
    @Test
    void walkInTableEatsFirstThenPaysOnceTheTradeConstraintAllowsIt() throws Exception {
        var script = new FileSystemResource("../../deploy/ume/v2-166-release/53-trade-food-party-intent.sql");
        assertThat(script.exists()).isTrue();
        sql.execute((ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection, script);
            return null;
        });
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
                "version", sql.queryForObject("SELECT version FROM fnb_guest_session WHERE session_no=?", Long.class,
                        sessionNo)), staff, host.key());
        assertThat(guestMenus(sessionNo, access, buyer)).containsExactly(menu.number());

        String batch = staffPlace(Map.of("checkNo", check), place).path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch, 1);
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
        assertThat(await("CLOSED", "SELECT status FROM fnb_check WHERE check_no=?", check)).isEqualTo("CLOSED");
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

    private boolean revoked(String sessionNo) {
        return sql.queryForObject("SELECT COUNT(*) FROM fnb_guest_session WHERE session_no=? AND revoked_at IS NOT NULL",
                Long.class, sessionNo) == 1;
    }

    private String checkStatus(String check) {
        return sql.queryForObject("SELECT status FROM fnb_check WHERE check_no=?", String.class, check);
    }
}
