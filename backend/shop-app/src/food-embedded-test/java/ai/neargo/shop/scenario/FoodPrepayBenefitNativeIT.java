package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.trade.service.OrderService;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 先付单用活动、券、人工折扣：报价 → 确认 → 下单 → 收款 → 退一道；没付就取消，名额和券都放回 */
@TestPropertySource(properties = "shop.promotion.activity.enabled=true")
class FoodPrepayBenefitNativeIT extends FoodBenefitNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Autowired MybatisPlusInterceptor plugins;

    /** 一位有会员号、手里有一张八五折券的顾客 */
    private record Guest(String userNo, String token, String memberNo, String coupon) {}

    /** 十几张单共用一份备料，每条先补足，免得后跑的下不了单 */
    @BeforeEach
    void restock() {
        FoodInventoryService.get().sql().update("UPDATE inv_stock_balance SET on_hand=reserved+30");
    }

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

    /**
     * 商家端拿不到顾客的用户号，下单只带会员号报的价：照样下得了，占用、订单的买家都是这位会员，
     * 收款、接单、退一道、退完整单也都走得完，券在整单退完时还给他。
     */
    @Test
    void aMemberKnownOnlyByMemberNumberPlacesPaysAndRefunds() throws Exception {
        String activity = cut500(2);
        try {
            var guest = guest();
            var quoted = quoteForParty(chosen(guest, true, Map.of("activities",
                    Map.of("mode", "EXPLICIT", "activityNos", List.of(activity)))));
            String key = host.key();
            var answer = host.request("POST", "/biz/x/food/batch/place", quoted, staff, key);
            assertThat(answer.path("code").asInt()).as(answer.toString()).isZero();
            var placed = answer.path("data");
            String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
            assertThat(placed.path("amountMinor").asLong()).isEqualTo(8100);
            assertThat(recorded(order)).containsExactly("ACTIVITY:500:TWD", "COUPON:1400:TWD");
            assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("USED");
            assertThat(orderBuyer(order)).isEqualTo(guest.userNo());
            assertThat(host.post("/biz/x/food/batch/place", quoted, staff, key).path("subOrderNo").asString())
                    .as("没收到应答再下一次，还是那张单").isEqualTo(order);

            collect(order, 8100);
            host.deliver(event(order, "STORE_ORDER_PAID"), "member-order-spend");
            assertThat(new JdbcTemplate(memberData).queryForObject("SELECT total_spent_amount FROM mbr_member"
                    + " WHERE member_no=?", Long.class, guest.memberNo())).as("消费记在会员名下").isEqualTo(8100);
            acceptPaid(batch, order);
            cookFirstLine(batch);
            for (String line : foodLines(batch).reversed()) {
                var refund = returnDish(batch, line).path("refund");
                assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
            }
            var refunds = sql.queryForList("SELECT event_no FROM sys_outbox WHERE aggregate_id=?"
                    + " AND event_type='STORE_ORDER_REFUNDED' ORDER BY id", String.class, order);
            assertThat(refunds).hasSize(2);
            host.deliver(refunds.getFirst(), "store-order-benefit-return");
            assertThat(couponStatus(guest.coupon(), guest.token())).as("没退完不还券").isEqualTo("USED");
            host.deliver(refunds.getLast(), "store-order-benefit-return");
            assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("UNUSED");
        } finally {
            end(activity);
        }
    }

    /** 只带会员号下的单，没付就取消也一样放回 */
    @Test
    void cancellingAnOrderPlacedByMemberNumberGivesTheCouponBack() throws Exception {
        var guest = guest();
        var answer = host.request("POST", "/biz/x/food/batch/place", quoteWithoutBuyer(chosen(guest, true, Map.of())),
                staff, host.key());
        assertThat(answer.path("code").asInt()).as(answer.toString()).isZero();
        String batch = answer.path("data").path("batchNo").asString();
        String order = answer.path("data").path("subOrderNo").asString();
        host.post("/biz/x/food/batch/cancel", Map.of("batchNo", batch, "version", batchVersion(batch),
                "reason", "native cancel"), staff, host.key());
        assertThat(storeOrderStatus(order)).isEqualTo("CANCELLED");
        host.deliver(event(order, "STORE_ORDER_CANCELLED"), "store-order-cancel-benefit-return");
        assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("UNUSED");
    }

    /** 店员代下的单，会员在小程序看得到、没付时自己取消：餐饮批次跟着作废，券放回，菜不进厨房 */
    @Test
    void theMemberSeesTheOrderAndCancelsItThemselves() throws Exception {
        var guest = guest();
        var reserved = reserved();
        var placed = place(quoteForParty(chosen(guest, true, Map.of())));
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        String root = placed.path("orderNo").asString();
        assertThat(reserved()).as("下单占了备料").isGreaterThan(reserved);
        assertThat(host.ok("GET", "/mp/order", null, guest.token()).path("records").valueStream()
                .map(o -> o.path("orderNo").asString())).as("我的订单").contains(order);
        assertThat(host.request("GET", "/mp/order/" + root, null, buyer().token(), null).path("code").asInt())
                .as("别的顾客看不到").isNotZero();

        host.post("/mp/order/" + root + "/cancel", Map.of("reason", "不想要了"), guest.token(), host.key());

        assertThat(storeOrderStatus(order)).isEqualTo("CANCELLED");
        host.deliver(event(order, "STORE_ORDER_CANCELLED"), "store-order-cancel-benefit-return");
        assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("UNUSED");
        assertThat(await("CANCELLED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                .isEqualTo("CANCELLED");
        assertThat(dishesInKitchen(batch)).isZero();
        host.deliver(event(root, "INV_MIRROR_RELEASE"), "inventory-lifecycle-svc");
        assertThat(reserved()).as("占的备料放回").isEqualByComparingTo(reserved);
        assertThat(settlements.attachCollection(new PaidCollection("PO" + host.key().substring(0, 8), STORE, order,
                "TWD", 8500, "LINEPAY"))).as("取消后店员才收到的钱记异常").isTrue();
        assertThat(storeOrderStatus(order)).isEqualTo("CANCELLED");
    }

    /** 占完库存才发现改了价：不落单、备料放回，券和只剩一次的活动都没被占；价改回来，同一张券、同一个活动照样下得了 */
    @Test
    void aPriceChangeAfterStockIsHeldLeavesTheCouponAndTheActivity() throws Exception {
        String activity = cut500(1);
        var tap = new FoodStatementTap(plugins);
        String change = "UPDATE prd_sku SET price=price+? WHERE sku_no=? AND market='TW'";
        try {
            var guest = guest();
            var pick = Map.<String, Object>of("activities",
                    Map.of("mode", "EXPLICIT", "activityNos", List.of(activity)));
            var quoted = quote(guest.userNo(), chosen(guest, true, pick));
            var held = reserved();
            tap.afterPlanned(() -> sql.update(change, 500, menu.skuNo()));
            try {
                var refused = host.request("POST", "/biz/x/food/batch/place", quoted, staff, host.key());
                assertThat(tap.waiting()).as("改动确实插在了占库存那一步").isFalse();
                assertThat(refused.path("code").asInt()).as(refused.toString()).isNotZero();
            } finally {
                if (!tap.waiting()) sql.update(change, -500, menu.skuNo());
            }
            assertThat(reserved()).as("占的备料放回").isEqualByComparingTo(held);
            assertThat(couponStatus(guest.coupon(), guest.token())).isEqualTo("UNUSED");

            assertPlaced(guest, true, pick, 8100, "ACTIVITY:500:TWD", "COUPON:1400:TWD");
        } finally {
            tap.remove();
            end(activity);
        }
    }

    /** 店员代下的单，会员目前只能到柜台付：付款页说明原因，直接调付款接口也拒绝，不留下支付单，店员照收 */
    @Test
    void theMemberCannotYetPayThisOrderOnline() throws Exception {
        var guest = guest();
        var quoted = quoteForParty(chosen(guest, true, Map.of()));
        var placed = place(quoted);
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        String root = placed.path("orderNo").asString();

        var generic = host.request("POST", "/mp/order/" + root + "/pay?payChannel=LINEPAY", null, guest.token(),
                host.key());
        assertThat(generic.path("code").asInt()).as(generic.toString())
                .isEqualTo(ErrorCode.ORDER_PAY_AT_COUNTER.code());
        var methods = host.ok("GET", "/mp/order/" + root + "/pay-method", null, guest.token());
        assertThat(methods.path("configured").asBoolean()).isTrue();
        assertThat(methods.path("methods").valueStream().map(m -> m.path("available").asBoolean()).toList())
                .as("付款页按钮置灰").containsExactly(false);
        var food = host.request("POST", "/mp/x/food/batches/" + batch + "/settlements",
                Map.of("confirmationDigest", quoted.get("confirmationDigest")), guest.token(), host.key());
        assertThat(food.path("code").asInt()).as(food.toString()).isNotZero();

        verify(nearPay, never()).open(any());
        verify(nearPay, never()).createPayment(any());

        collect(order, 8500);
        acceptPaid(batch, order);
    }

    /** 店员代下的外带，也只带会员号：会员是买家，收款、备餐、取走都走得完 */
    @Test
    void aTakeawayForAMemberIsPaidAndHandedOver() throws Exception {
        var guest = guest();
        String party = party("王小姐");
        var placed = place(quoted(staffCart(Map.of("sessionNo", party, "fulfillment", "PICKUP")),
                Map.of("partyNo", party), Map.of("selection", chosen(guest, true, Map.of()))));
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        assertThat(orderBuyer(order)).isEqualTo(guest.userNo());
        collect(order, 8500);
        acceptPaid(batch, order);
        packAndHandOver(batch);
    }

    /** 会员还没有顾客帐号：柜台报价照算；先付单报价说清原因，不带会员同一车照样下单 */
    @Test
    void aMemberWithoutAnAccountIsExplainedAndTheOrderGoesOnWithoutThem() throws Exception {
        allowWalkInOrders();
        String member = host.post("/biz/members", Map.of("phone", "09" + String.format("%08d",
                System.nanoTime() % 100_000_000), "storeNo", STORE), staff, host.key()).path("memberNo").asString();
        var counter = host.request("POST", "/biz/store-order/quote/create", Map.of(
                "clientOrderNo", "POS-" + System.nanoTime(), "currency", "TWD",
                "lines", List.of(Map.of("kind", "SKU", "skuNo", menu.skuNo(), "quantity", 1, "unitPriceMinor", 5000)),
                "member", Map.of("memberNo", member)), staff, host.key());
        assertThat(counter.path("code").asInt()).as(counter.toString()).isZero();

        String cart = staffCart(Map.of());
        var refused = ask(cart, Map.of("memberNo", member));
        assertThat(refused.path("code").asInt()).as(refused.toString()).isEqualTo(40050);
        var placed = place(quoted(cart, Map.of("tableNo", host.table(staff).path("tableNo").asString()), Map.of()));
        assertThat(placed.path("amountMinor").asLong()).isEqualTo(10_000);
    }

    /** 带了会员号、没选优惠：买家也要是这位会员，消费才记得到他名下 */
    @Test
    void aMemberWithoutAnyBenefitIsStillTheBuyer() throws Exception {
        allowWalkInOrders();
        var guest = guest();
        var placed = place(quoteWithoutBuyer(chosen(guest, false, Map.of())));
        assertThat(placed.path("amountMinor").asLong()).isEqualTo(10_000);
        assertThat(orderBuyer(placed.path("subOrderNo").asString())).isEqualTo(guest.userNo());
    }

    /** 报价算的是一位会员，下单却指名另一位顾客：仍然拒绝 */
    @Test
    void aQuoteForOneMemberCannotBePlacedForAnother() throws Exception {
        var quoted = quote(buyer().userNo(), chosen(guest(), true, Map.of()));
        var refused = host.request("POST", "/biz/x/food/batch/place", quoted, staff, host.key());
        assertThat(refused.path("code").asInt()).as(refused.toString())
                .isEqualTo(ErrorCode.FOOD_ORDER_NOT_PLACED.code());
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

    /** 同上，下单带的是代客方：Pocket 先建代客方，购物车与下单都挂在它下面 */
    private Map<String, Object> quoteForParty(Map<String, Object> selection) throws Exception {
        String party = party("A1 桌");
        return quoted(staffCart(Map.of("sessionNo", party)), Map.of("partyNo", party, "tableNo",
                host.table(staff).path("tableNo").asString()), Map.of("selection", selection));
    }

    private String party(String name) throws Exception {
        return host.post("/biz/x/food/party/create", Map.of("displayName", name, "lifetimeSeconds", 3600),
                staff, host.key()).path("party").path("sessionNo").asString();
    }

    /** 同上，顾客与代客方都不带：由服务端建代客方 */
    private Map<String, Object> quoteWithoutBuyer(Map<String, Object> selection) throws Exception {
        return quoted(staffCart(Map.of()), Map.of("tableNo", host.table(staff).path("tableNo").asString()),
                Map.of("selection", selection));
    }

    private String orderBuyer(String order) {
        return tradeSql().queryForObject("SELECT user_no FROM ord_store_order WHERE store_order_no=?", String.class,
                order);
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
