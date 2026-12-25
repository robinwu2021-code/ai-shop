package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 断网时收了钱的单带着会员补传。店员按手机号新录的会员，本人没注册过就是「线索」，换不到顾客账号。
 * 钱已经收了，单要记得进来；会员挂不挂得上是另一回事。
 */
class FoodOfflineOrderMemberNativeIT extends FoodBenefitNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    /** 柜台离线单 */
    @Test
    void aCounterSaleForAMemberWithoutAnAccountIsStillRecorded() throws Exception {
        String member = enroll(phone());
        String clientNo = host.key();

        var answer = send(sale(clientNo, member));

        assertThat(answer.path("code").asInt()).as(answer.toString()).isZero();
        assertThat(orders(clientNo)).isEqualTo(1);
        assertThat(answer.path("data").path("memberNo").asString(null)).as("没挂上的会员不能回说挂上了").isNull();
    }

    /** 离线收了整桌：单进不来时，这桌也不能停在结帐中 */
    @Test
    void aTableForAMemberWithoutAnAccountIsStillRecorded() throws Exception {
        var table = eaten();
        String member = enroll(phone());

        var answer = send(tableSale(host.key(), table, member));

        var softly = new SoftAssertions();
        softly.assertThat(answer.path("code").asInt()).as(answer.toString()).isZero();
        softly.assertThat(unpaidBills(table.check())).as("结帐单记成离线收的那张").containsExactly(SCENE);
        softly.assertAll();
        // 收款随后记在这张单上，这桌就清了
        String order = answer.path("data").path("orderNo").asString();
        host.post("/biz/payment/offline-records", Map.of("amountMinor", table.due(), "currency", "TWD",
                "method", "CASH", "orderNo", order, "receivedAt", Instant.now().toString()), staff, host.key());
        assertThat(tradeSql().queryForObject("SELECT pay_state FROM ord_store_order WHERE store_order_no=?",
                String.class, order)).isEqualTo("PAID");
    }

    /** 找不到的、别家店的、已拉黑的：钱一样收了，单一样记，会员号留在备注里 */
    @Test
    void whicheverWayTheMemberCannotBeAttachedTheSaleIsKept() throws Exception {
        String unknown = "MB-NOBODY", elsewhere = enroll(phone()), blocked = enroll(phone());
        members().update("UPDATE mbr_member SET status='ACTIVE',entity_no='M-ELSEWHERE',scope_no='M-ELSEWHERE'"
                + " WHERE member_no=?", elsewhere);
        members().update("UPDATE mbr_member SET status='BLOCKED' WHERE member_no=?", blocked);
        for (String member : List.of(unknown, elsewhere, blocked)) {
            String clientNo = host.key();
            var answer = send(sale(clientNo, member));
            assertThat(answer.path("code").asInt()).as(member + answer).isZero();
            assertThat(answer.path("data").path("memberNo").asString(null)).as(member).isNull();
            assertThat(saved(clientNo)).as(member).containsExactly(null, "離線單 L-1（機台 DEV-1）；會員 " + member + " 未掛上");
        }
    }

    /** 收过之后本人才注册，再重送：还是那一张，不补挂 */
    @Test
    void registeringLaterDoesNotAttachTheMember() throws Exception {
        String phone = phone(), member = enroll(phone), clientNo = host.key();
        var first = send(sale(clientNo, member));
        assertThat(first.path("code").asInt()).as(first.toString()).isZero();
        var before = saved(clientNo);

        login(phone);

        var again = send(sale(clientNo, member)).path("data");
        assertThat(again.path("duplicate").asBoolean()).isTrue();
        assertThat(again.path("orderNo")).isEqualTo(first.path("data").path("orderNo"));
        assertThat(again.path("memberNo").asString(null)).isNull();
        assertThat(orders(clientNo)).isEqualTo(1);
        assertThat(saved(clientNo)).isEqualTo(before);
        assertThat(before.getFirst()).isNull();
    }

    /** 有账号的会员照旧挂上，备注里不提 */
    @Test
    void aRegisteredMemberIsStillAttached() throws Exception {
        String phone = phone(), member = enroll(phone), clientNo = host.key();
        String user = host.ok("GET", "/mp/user/profile", null, login(phone)).path("userNo").asString();

        var answer = send(sale(clientNo, member)).path("data");

        assertThat(answer.path("memberNo").asString()).isEqualTo(member);
        assertThat(saved(clientNo)).containsExactly(user, "離線單 L-1（機台 DEV-1）");
    }

    private static final String SCENE = "POS_OFFLINE";

    private record Eaten(String check, String tableNo, long due) { }

    /** 开台、点了两道、已经送厨房的一桌 */
    private Eaten eaten() throws Exception {
        allowWalkInOrders();
        var table = host.table(staff);
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(table), staff, host.key())
                .path("check").path("checkNo").asString();
        toKitchen(staffPlace(Map.of("checkNo", check), Map.of()).path("batchNo").asString());
        return new Eaten(check, table.path("tableNo").asString(), 2 * dishPrice());
    }

    /** 这桌结帐建的门店订单，按付款场景列出来 */
    private List<String> unpaidBills(String check) {
        return sql.queryForList("SELECT COALESCE(o.pay_scene,'-') FROM fnb_settlement s JOIN ord_store_order o"
                + " ON o.store_order_no=s.core_cashier_ref WHERE s.quote_ref=?", String.class, "CHECK:" + check);
    }

    private static String phone() {
        return "09" + String.format("%08d", System.nanoTime() % 100_000_000);
    }

    /** 店员在会员页录一位没注册过的顾客 */
    private String enroll(String phone) throws Exception {
        String no = host.post("/biz/members", Map.of("phone", phone, "storeNo", STORE), staff, host.key())
                .path("memberNo").asString();
        assertThat(members().queryForObject("SELECT status FROM mbr_member WHERE member_no=?",
                String.class, no)).isEqualTo("LEAD");
        return no;
    }

    private JdbcTemplate members() {
        return new JdbcTemplate(memberData);
    }

    /** 买家与备注 */
    private List<String> saved(String clientNo) {
        return tradeSql().queryForObject("SELECT user_no,remark FROM ord_store_order WHERE client_order_no=?",
                (row, n) -> Arrays.asList(row.getString(1), row.getString(2)), clientNo);
    }

    private JsonNode send(Map<String, Object> order) throws Exception {
        return host.request("POST", "/biz/store-orders/offline-import", order, staff, order.get("clientOrderNo") + ":order");
    }

    private Map<String, Object> sale(String clientNo, String member) {
        return order(clientNo, "RETAIL", null, 10_000, member);
    }

    private Map<String, Object> tableSale(String clientNo, Eaten table, String member) {
        return order(clientNo, "DINE", "T-" + table.tableNo(), table.due(), member);
    }

    private static Map<String, Object> order(String clientNo, String trade, String ref, long total, String member) {
        var body = new HashMap<String, Object>(Map.of("clientOrderNo", clientNo, "localNo", "L-1", "deviceId", "DEV-1",
                "staffId", "S-1", "orderedAt", Instant.now().toString(), "trade", trade, "currency", "TWD",
                "totalMinor", total, "source", "OFFLINE",
                "lines", List.of(Map.of("name", "離線品項", "qty", 1, "unitPriceMinor", total, "discountMinor", 0,
                        "gift", false))));
        if (ref != null) body.put("sourceRef", ref);
        if (member != null) body.put("memberNo", member);
        return body;
    }

    private long orders(String clientNo) {
        return tradeSql().queryForObject("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no=?", Long.class,
                clientNo);
    }
}
