package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.trade.service.OrderService;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 先付单用活动、券、人工折扣：报价 → 确认 → 下单 → 收款 → 退一道；没付就取消，名额和券都放回 */
@TestPropertySource(properties = "shop.promotion.activity.enabled=true")
class FoodPrepayBenefitNativeIT extends FoodBenefitNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    /** 一位有会员号、手里有一张八五折券的顾客 */
    private record Guest(String userNo, String token, String memberNo, String coupon) {}

    /** 自动带出活动：两道各 50.00 减 5.00，收 95.00；退一道只退它实付的 */
    @Test
    void theActivityIsTakenAutomaticallyThenPaidAndOneDishRefunded() throws Exception {
        String activity = cut500();
        try {
            var quoted = quote(buyer().userNo(), Map.of("activities", Map.of("mode", "AUTO")));
            var placed = place(quoted);
            String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
            assertThat(placed.path("amountMinor").asLong()).isEqualTo(9500);
            assertThat(recorded(order)).containsExactly("ACTIVITY:500:TWD");

            collect(order, 9500);
            acceptPaid(batch, order);
            cookFirstLine(batch);
            long share = sql.queryForObject("SELECT paid_share_minor FROM ord_item WHERE store_order_no=?"
                    + " ORDER BY id DESC LIMIT 1", Long.class, order);
            assertThat(share).as("减额摊到了行上").isLessThan(5000).isPositive();
            var refund = returnOneDish(batch).path("refund");
            assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
            assertThat(refund.path("amountMinor").asLong()).isEqualTo(share);
        } finally {
            end(activity);
        }
    }

    /** 券、人工折扣单独用，以及和活动一起用，都下得了单，每一项记着币种 */
    @Test
    void everyKindAndTheirCombinationsCanBePlaced() throws Exception {
        String activity = cut500(9);
        try {
            var named = Map.<String, Object>of("activities",
                    Map.of("mode", "EXPLICIT", "activityNos", List.of(activity)));
            var manual = Map.<String, Object>of("manual",
                    Map.of("kind", "AMOUNT", "amountMinor", 300, "reason", "等太久"));

            assertPlaced(guest(), true, Map.of(), 8500, "COUPON:1500:TWD");
            assertPlaced(guest(), false, manual, 9700, "MANUAL:300:TWD");
            assertPlaced(guest(), true, named, 8100, "ACTIVITY:500:TWD", "COUPON:1400:TWD");
            assertPlaced(guest(), false, both(named, manual), 9200, "ACTIVITY:500:TWD", "MANUAL:300:TWD");
            var guest = guest();
            var refused = ask(staffCart(Map.of()), chosen(guest, true, manual));
            assertThat(refused.path("code").asInt()).as("券与人工折扣不同用").isEqualTo(ErrorCode.BAD_REQUEST.code());
        } finally {
            end(activity);
        }
    }

    /** 会员带等级折扣：餐饮自己定的菜价不是标价，先付单不给会员价，照样能下单，活动照算 */
    @Test
    void aMemberWithAGradeDiscountStillPlaces() throws Exception {
        String activity = cut500();
        var rule = host.post("/biz/member-grade/publish", Map.of("basis", "ORDER_COUNT", "tiers", List.of(Map.of(
                "code", "GOLD", "name", "金卡", "minOrders", 0, "payableRateBp", 9000))), staff, host.key());
        try {
            var guest = guest();
            assertThat(new JdbcTemplate(memberData).update(
                    "UPDATE mbr_member SET grade_code='GOLD' WHERE member_no=?", guest.memberNo())).isOne();
            assertPlaced(guest, false, Map.of("activities", Map.of("mode", "AUTO")), 9500, "ACTIVITY:500:TWD");
        } finally {
            host.post("/biz/member-grade/stop", Map.of("expectedVersionNo", rule.path("versionNo").asString()), staff,
                    host.key());
            end(activity);
        }
    }

    /** 没付就取消：名额和券都放回，下一单接着用 */
    @Test
    void cancellingBeforePaymentGivesTheQuotaAndTheCouponBack() throws Exception {
        String activity = cut500(2);
        try {
            var named = Map.<String, Object>of("activities",
                    Map.of("mode", "EXPLICIT", "activityNos", List.of(activity)));
            var guest = guest();
            var placed = place(quote(guest.userNo(), chosen(guest, true, named)));
            String order = placed.path("subOrderNo").asString(), batch = placed.path("batchNo").asString();
            assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("USED");
            assertThat(used(activity)).isOne();

            host.post("/biz/x/food/batch/cancel", Map.of("batchNo", batch, "version", batchVersion(batch),
                    "reason", "native cancel"), staff, host.key());
            assertThat(storeOrderStatus(order)).isEqualTo("CANCELLED");
            host.deliver(event(order, "STORE_ORDER_CANCELLED"), "store-order-cancel-benefit-return");
            assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("UNUSED");
            assertThat(used(activity)).isZero();

            assertThat(place(quote(guest.userNo(), chosen(guest, true, named))).path("amountMinor").asLong())
                    .isEqualTo(8100);
        } finally {
            end(activity);
        }
    }

    /** 到点没付自动关单，与店员取消一样放回 */
    @Test
    void closingAtTheDeadlineGivesTheQuotaAndTheCouponBack() throws Exception {
        String activity = cut500(2);
        try {
            var guest = guest();
            var placed = place(quote(guest.userNo(), chosen(guest, true, Map.of("activities",
                    Map.of("mode", "EXPLICIT", "activityNos", List.of(activity))))));
            String order = placed.path("subOrderNo").asString();
            assertThat(tradeSql().update("UPDATE ord_pay_group SET pay_deadline_at=1 WHERE pay_group_no="
                    + "(SELECT pay_group_no FROM ord_store_order WHERE store_order_no=?)", order)).isOne();
            context.getBean(OrderService.class).closeExpiredOrders(System.currentTimeMillis());
            assertThat(storeOrderStatus(order)).isEqualTo("CANCELLED");
            host.deliver(event(order, "STORE_ORDER_CANCELLED"), "store-order-cancel-benefit-return");
            assertThat(used(activity)).isZero();
            assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("UNUSED");
        } finally {
            end(activity);
        }
    }

    /** 没收到应答，用同一个键再下一次：还是那张单，名额和券只占一次 */
    @Test
    void placingAgainWithTheSameKeyOccupiesOnlyOnce() throws Exception {
        String activity = cut500(2);
        try {
            var guest = guest();
            var quoted = quote(guest.userNo(), chosen(guest, true, Map.of("activities",
                    Map.of("mode", "EXPLICIT", "activityNos", List.of(activity)))));
            String key = host.key();
            var first = host.post("/biz/x/food/batch/place", quoted, staff, key);
            var again = host.post("/biz/x/food/batch/place", quoted, staff, key);
            assertThat(again.path("subOrderNo").asString()).isEqualTo(first.path("subOrderNo").asString());
            assertThat(again.path("amountMinor").asLong()).isEqualTo(8100);
            assertThat(used(activity)).isOne();
            assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("USED");
            assertThat(recorded(first.path("subOrderNo").asString()))
                    .containsExactly("ACTIVITY:500:TWD", "COUPON:1400:TWD");
        } finally {
            end(activity);
        }
    }

    /**
     * 占到名额和券之后，交易库没写成：几个库各自提交，占用也要退回。
     * 批次停在结果不明，恢复任务到点把它了结成作废、放开购物车，同一车重新报价就能下单。
     */
    @Test
    void anOrderThatFailsAfterOccupyingLeavesNothingOccupied() throws Exception {
        String activity = cut500(2);
        try {
            var named = Map.<String, Object>of("activities",
                    Map.of("mode", "EXPLICIT", "activityNos", List.of(activity)));
            var guest = guest();
            var quoted = quote(guest.userNo(), chosen(guest, true, named));
            tradeSql().execute("CREATE TRIGGER trg_refuse_allocation BEFORE INSERT ON ord_price_quote_allocation"
                    + " FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='refused by test'");
            try {
                var failed = host.request("POST", "/biz/x/food/batch/place", quoted, staff, host.key());
                assertThat(failed.path("code").asInt()).as(failed.toString()).isNotZero();
            } finally {
                tradeSql().execute("DROP TRIGGER trg_refuse_allocation");
            }
            assertThat(used(activity)).isZero();
            assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("UNUSED");

            String cart = quoted.get("cartNo").toString();
            assertThat(batchStatus(cart)).containsExactly("UNKNOWN");
            sql.update("UPDATE " + ind("fnb_order_batch") + " SET next_recovery_at=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND"
                    + " WHERE cart_no=?", cart);
            tradeSql().update("UPDATE ord_create_intent SET next_attempt_at=1 WHERE status='PREPARED'");
            context.getBean(DiningTransactionRecoveryService.class).recoverDue(100);
            assertThat(batchStatus(cart)).containsExactly("CANCELLED");
            assertThat(used(activity)).isZero();

            var placed = place(quoted(cart, Map.of("buyerNo", guest.userNo(), "tableNo",
                    quoted.get("tableNo")), Map.of("selection", chosen(guest, true, named))));
            assertThat(recorded(placed.path("subOrderNo").asString()))
                    .containsExactly("ACTIVITY:500:TWD", "COUPON:1400:TWD");
            assertThat(used(activity)).isOne();
        } finally {
            end(activity);
        }
    }

    private List<String> batchStatus(String cart) {
        return sql.queryForList("SELECT status FROM " + ind("fnb_order_batch") + " WHERE cart_no=? ORDER BY id",
                String.class, cart);
    }

    private int used(String activity) {
        return activities.detail("M0001", activity).quotaUsed();
    }

    private void assertPlaced(Guest guest, boolean coupon, Map<String, Object> pick, long due, String... items)
            throws Exception {
        var placed = place(quote(guest.userNo(), chosen(guest, coupon, pick)));
        assertThat(placed.path("amountMinor").asLong()).as(List.of(items).toString()).isEqualTo(due);
        String order = placed.path("subOrderNo").asString();
        assertThat(recorded(order)).containsExactly(items);
        collect(order, due);
        acceptPaid(placed.path("batchNo").asString(), order);
    }

    private static Map<String, Object> both(Map<String, Object> one, Map<String, Object> other) {
        var all = new HashMap<>(one);
        all.putAll(other);
        return all;
    }

    private static Map<String, Object> chosen(Guest guest, boolean coupon, Map<String, Object> pick) {
        var all = new HashMap<>(pick);
        all.put("memberNo", guest.memberNo());
        if (coupon) all.put("couponNos", List.of(guest.coupon()));
        return all;
    }

    private Guest guest() throws Exception {
        String phone = "136" + String.format("%08d", System.nanoTime() % 100_000_000);
        String token = login(phone);
        String coupon = host.post("/mp/coupon/" + new CouponFixture(coupons).percent("M0001", "八五折", 8500, 99_900L)
                + "/receive", Map.of(), token, host.key()).path("userCouponNo").asString();
        return new Guest(host.ok("GET", "/mp/user/profile", null, token).path("userNo").asString(), token,
                memberOf(phone), coupon);
    }

    /** 点两份、带着选的优惠报价 */
    private Map<String, Object> quote(String userNo, Map<String, Object> selection) throws Exception {
        return quoted(staffCart(Map.of()), Map.of("buyerNo", userNo, "tableNo",
                host.table(staff).path("tableNo").asString()), Map.of("selection", selection));
    }

    /** 只报价，返回整个应答 */
    private JsonNode ask(String cartNo, Map<String, Object> selection) throws Exception {
        return host.request("POST", "/biz/x/food/stores/" + STORE + "/quotes", Map.of("cartNo", cartNo, "version",
                sql.queryForObject("SELECT version FROM " + ind("fnb_check_cart") + " WHERE cart_no=?",
                        Long.class, cartNo),
                "selection", selection), staff, host.key());
    }

    private JsonNode place(Map<String, Object> quoted) throws Exception {
        var placed = host.post("/biz/x/food/batch/place", quoted, staff, host.key());
        assertThat(sql.queryForObject("SELECT currency FROM ord_store_order WHERE store_order_no=?", String.class,
                placed.path("subOrderNo").asString())).isEqualTo("TWD");
        return placed;
    }

    /** 记在报价下面的每一项：种类、金额、币种 */
    private List<String> recorded(String order) {
        return tradeSql().queryForList("SELECT CONCAT(allocation_kind,':',CAST(SUM(amount_minor) AS SIGNED),':',"
                + "COALESCE(currency,'空')) FROM ord_price_quote_allocation WHERE store_order_no=? AND deleted=0"
                + " GROUP BY step_order,allocation_kind,currency ORDER BY step_order", String.class, order);
    }
}
