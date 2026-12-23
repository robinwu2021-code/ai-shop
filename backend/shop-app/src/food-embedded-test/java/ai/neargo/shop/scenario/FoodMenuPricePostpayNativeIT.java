package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.auth.Realm;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.spi.pay.OpenCollectionPort;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.trade.service.PricingFeeRuleService;

import org.assertj.core.api.Condition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import javax.sql.DataSource;

/** 后付整桌结帐用会员、活动、券：以餐牌价为底，与零售柜台对同样的菜算出来的逐项相同；取消收款就放回。 */
@TestPropertySource(properties = {"shop.promotion.activity.enabled=true", "shop.food.fees.enabled=true",
        // 测试用的 PIN 密钥（32 个零字节），不是任何环境的值
        "shop.pos-pin.pepper=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
class FoodMenuPricePostpayNativeIT extends FoodPayFlowNativeSupport {
    @Autowired ActivityService activities;
    @Autowired CouponTemplateService coupons;
    @Autowired OtpStore otp;
    @Autowired PersonPort people;
    /** 取消前要去支付服务作废没收完的款；这里没有支付服务，也没有这样的款 */
    @MockitoBean OpenCollectionPort collections;
    @Autowired @Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate platform;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;

    @Override String payPolicy() { return "POSTPAY"; }

    @Override Long menuPriceMinor() { return 4000L; }

    /** 启动与旧迁移链的核对由别的整链用例做；这里要改库结构，不再核对 */
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        // 不标 @Test，本类不跑
    }

    /** 本机库由旧迁移链建，把活动与报价改成正式库的样子 */
    @BeforeEach
    void matchTheRealTradeSchema() {
        dropLegacyPartyChecks();
        // 活动表在会员营销库，没有要求主库另有一份活动父行的触发器
        for (String trigger : sql.queryForList("SELECT trigger_name FROM information_schema.triggers"
                + " WHERE trigger_schema=DATABASE() AND trigger_name LIKE 'trg_ccf_pmt_%'", String.class))
            sql.execute("DROP TRIGGER " + trigger);
        // 报价表的这些列可空、没有检查约束
        var trade = tradeSql();
        for (String table : List.of("ord_price_quote", "ord_price_quote_line", "ord_price_quote_allocation")) {
            for (String check : trade.queryForList("SELECT constraint_name FROM information_schema.table_constraints"
                    + " WHERE table_schema=DATABASE() AND table_name=? AND constraint_type='CHECK'", String.class, table))
                trade.execute("ALTER TABLE " + table + " DROP CHECK " + check);
            for (var column : trade.queryForList("SELECT column_name AS name, column_type AS type"
                    + " FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=?"
                    + " AND is_nullable='NO' AND column_default IS NULL AND extra=''", table))
                trade.execute("ALTER TABLE " + table + " MODIFY " + column.get("name") + " " + column.get("type"));
        }
    }

    @Test
    void checkoutTrialAndOrderBothStartFromTheMenuPrice() throws Exception {
        String activity = cut500();
        var buyer = buyer();
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(host.table(staff)), staff,
                host.key()).path("check").path("checkNo").asString();
        toKitchen(staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer.userNo())).path("batchNo").asString());

        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check,
                "activityNos", List.of(activity)), staff, host.key());

        assertThat(settlement.path("dueMinor").asLong()).as("两道菜各 40.00，减 5.00").isEqualTo(7500);
        String storeOrder = settlement.path("storeOrderNo").asString();
        assertThat(sql.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class,
                storeOrder)).isEqualTo(7500);
        collect(storeOrder, 7500);
        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?",
                settlement.path("settlementNo").asString())).isEqualTo("SETTLED");
    }

    /** 立减 5.00、再用 85 折券：80.00 → 75.00 → 减 11.25 取整成 11.00 → 64.00 */
    @Test
    void memberActivityAndCouponMatchTheRetailCounterItemByItem() throws Exception {
        when(collections.voidOpen(any(), any(), any())).thenReturn(true);
        String activity = cut500();
        String phone = "139" + String.format("%08d", System.nanoTime() % 100_000_000);
        String customer = login(phone);
        String coupon = host.post("/mp/coupon/" + new CouponFixture(coupons).percent("M0001", "八五折", 8500, 99_900L)
                + "/receive", Map.of(), customer, host.key()).path("userCouponNo").asString();
        String member = memberOf(phone);
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(host.table(staff)), staff,
                host.key()).path("check").path("checkNo").asString();
        String batch = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);

        var counter = host.post("/biz/store-order/quote/create", Map.of(
                "clientOrderNo", "POS-" + System.nanoTime(), "currency", "TWD",
                "lines", List.of(Map.of("kind", "SKU", "skuNo", menu.skuNo(), "quantity", 2, "unitPriceMinor", 4000)),
                "member", Map.of("memberNo", member),
                "activity", Map.of("mode", "EXPLICIT", "activityNos", List.of(activity)),
                "couponNos", List.of(coupon)), staff, host.key());
        var choice = Map.of("checkNo", check, "memberNo", member, "activityNos", List.of(activity),
                "couponNo", coupon);
        var trial = host.post("/biz/x/food/check/quote", choice, staff, host.key());
        assertThat(couponStatus(coupon, customer)).as("试算不占券").isEqualTo("UNUSED");
        assertThat(trial.path("goodsMinor").asLong()).isEqualTo(8000);
        assertThat(trial.path("discountMinor").asLong()).isEqualTo(1600);
        var confirmed = new java.util.HashMap<String, Object>(choice);
        confirmed.put("expectedDueMinor", trial.path("dueMinor").asLong());
        var first = host.post("/biz/x/food/checks/checkout", confirmed, staff, host.key());
        assertThat(items(trial)).isEqualTo(items(first));

        assertThat(items(first)).as("每一项优惠的种类、单号、金额").isEqualTo(items(counter))
                .containsExactly("ACTIVITY:" + activity + ":500", "COUPON:" + coupon + ":1100");
        assertThat(first.path("dueMinor").asLong()).isEqualTo(6400)
                .isEqualTo(counter.path("totals").path("receivableMinor").asLong());
        assertThat(couponStatus(coupon, customer)).isEqualTo("USED");

        host.post("/biz/store-orders/" + first.path("storeOrderNo").asString() + "/cancel",
                Map.of("reason", "加菜重结"), staff, host.key());
        assertThat(couponStatus(coupon, customer)).as("取消收款，券放回").isEqualTo("UNUSED");

        var second = host.post("/biz/x/food/checks/checkout", choice, staff, host.key());
        String order = second.path("storeOrderNo").asString();
        assertThat(order).isNotEqualTo(first.path("storeOrderNo").asString());
        assertThat(sql.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class,
                order)).isEqualTo(6400);
        collect(order, 6400);
        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?",
                second.path("settlementNo").asString())).isEqualTo("SETTLED");

        var dishes = foodLines(batch);
        var refund = returnLine(batch, dishes.getLast(), "CANCEL").path("refund");
        assertThat(refund.path("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(refund.path("amountMinor").asLong()).as("退一道只退它实付的").isEqualTo(3200);
        assertThat(couponStatus(coupon, customer)).as("没退完，券不退").isEqualTo("USED");
    }

    /** 用券付清后两道分两次退完：第一次不退券，退完那次整单成了已退款，券回到顾客手上，可以再用 */
    @Test
    void theCouponComesBackOnceEveryDishIsRefunded() throws Exception {
        String phone = "137" + String.format("%08d", System.nanoTime() % 100_000_000);
        String customer = login(phone);
        String coupon = host.post("/mp/coupon/" + new CouponFixture(coupons).percent("M0001", "八五折", 8500, 99_900L)
                + "/receive", Map.of(), customer, host.key()).path("userCouponNo").asString();
        String check = openCheck();
        String batch = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check, "memberNo", memberOf(phone),
                "couponNo", coupon), staff, host.key());
        String order = settlement.path("storeOrderNo").asString();
        long due = settlement.path("dueMinor").asLong();
        assertThat(due).isEqualTo(6800);
        collect(order, due);
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check))
                .isEqualTo("CLOSED");

        long refunded = 0;
        for (String dish : foodLines(batch)) {
            assertThat(couponStatus(coupon, customer)).as("没退完").isEqualTo("USED");
            var refund = returnLine(batch, dish, "CANCEL").path("refund");
            assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
            refunded += refund.path("amountMinor").asLong();
            for (String event : sql.queryForList("SELECT e.event_no FROM sys_outbox e JOIN sys_outbox_delivery d"
                    + " ON d.event_no=e.event_no WHERE e.aggregate_id=? AND e.event_type='STORE_ORDER_REFUNDED'"
                    + " AND d.handler_id='store-order-benefit-return' AND d.status<>'SENT' ORDER BY e.id",
                    String.class, order))
                host.deliver(event, "store-order-benefit-return");
        }
        assertThat(refunded).as("两次合计退的就是实付").isEqualTo(due);
        assertThat(couponStatus(coupon, customer)).as("退完，券回来").isEqualTo("UNUSED");
    }

    /**
     * 服务员发起的结帐：他自己取消不了，收银员取消后桌台回到用餐中，能加菜再结。操作记录从开台到收款都在，
     * 发起结帐的人有姓名；取消、收款的人在零售，拿到之前留空（清单 X19）。
     */
    @Test
    void aWaitersCheckoutIsHandedToTheCashierAndTheRecordRunsFromOpenToPaid() throws Exception {
        when(collections.voidOpen(any(), any(), any())).thenReturn(true);
        String check = openCheck();
        toKitchen(staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo())).path("batchNo").asString());
        String waiterRole = role("biz:order:view", "biz:verify", "biz:receive", "mch:pay:collect"); // 同 FNB_WAITER 模板
        var waiter = colleague(waiterRole, STORE);
        var cashier = colleague(clerkRole(), STORE);

        var first = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), waiter.token(), host.key());
        String cancel = "/biz/store-orders/" + first.path("storeOrderNo").asString() + "/cancel";
        assertThat(host.request("POST", cancel, Map.of("reason", "加菜"), waiter.token(), host.key()).path("code")
                .asInt()).as("取消不放开给服务员").isEqualTo(ErrorCode.BIZ_ROLE_FORBIDDEN.code());
        assertThat(checkStatus(check)).isEqualTo("SETTLING");
        host.post(cancel, Map.of("reason", "加菜"), cashier.token(), host.key());
        assertThat(await("OPEN", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check))
                .isEqualTo("OPEN");

        toKitchen(staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo())).path("batchNo").asString());
        var second = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), waiter.token(), host.key());
        assertThat(second.path("dueMinor").asLong()).as("两轮菜一起结").isEqualTo(16000);
        collect(second.path("storeOrderNo").asString(), 16000);
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check))
                .isEqualTo("CLOSED");

        var page = host.post("/biz/x/food/table/record/list", Map.of("checkNo", check, "size", 100), staff, host.key());
        var records = page.path("records").valueStream().toList();
        assertThat(records.stream().map(row -> row.path("action").asString()).toList()).as(page.toString())
                .contains("OPEN_CHECK").containsOnlyOnce("CHECKOUT_CANCEL", "PAID")
                .areExactly(2, action("PLACE_ORDER")).areExactly(2, action("CHECKOUT_START"));
        for (var row : records) {
            String action = row.path("action").asString();
            if ("CHECKOUT_START".equals(action)) {
                assertThat(row.path("actorNo").asString()).isEqualTo(waiter.no());
                assertThat(row.path("actorName").asString()).isEqualTo("native " + waiterRole);
            }
            if ("PAID".equals(action)) assertThat(row.path("amountMinor").asLong()).isEqualTo(16000);
        }
    }

    private static Condition<String> action(String name) { return new Condition<>(name::equals, name); }

    private String checkStatus(String check) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", String.class, check);
    }

    /** 活动减 5.00 后打八五折：75.00 → 减 11.25 取整成 11.00 → 64.00，与零售柜台一样；店员凭店长授权单打，单只能用一次 */
    @Test
    void aClerkDiscountWithAGrantMatchesTheRetailCounter() throws Exception {
        cut500(); // 自动带出，不点名：两边挑中同一个
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(host.table(staff)), staff,
                host.key()).path("check").path("checkNo").asString();
        String batch = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        var manual = Map.of("kind", "PERCENT", "payableRateBp", 8500, "reason", "等太久");
        var counter = host.post("/biz/store-order/quote/create", Map.of(
                "clientOrderNo", "POS-" + System.nanoTime(), "currency", "TWD",
                "lines", List.of(Map.of("kind", "SKU", "skuNo", menu.skuNo(), "quantity", 2, "unitPriceMinor", 4000)),
                "activity", Map.of("mode", "AUTO"),
                "manual", manual), staff, host.key());

        var clerk = colleague(clerkRole(), STORE);
        var boss = manager(STORE);
        String grant = grant(STORE, clerk, boss);

        var choice = new java.util.HashMap<String, Object>(Map.of("checkNo", check, "activityMode", "AUTO",
                "manual", manual));
        var trial = host.post("/biz/x/food/check/quote", choice, clerk.token(), host.key());
        assertThat(trial.path("dueMinor").asLong()).isEqualTo(6400)
                .isEqualTo(counter.path("totals").path("receivableMinor").asLong());
        assertThat(items(trial)).isEqualTo(items(counter));
        assertThat(host.request("POST", "/biz/x/food/checks/checkout", choice, clerk.token(), host.key()).path("code").asInt())
                .as("没有授权单").isEqualTo(70006);

        choice.put("grantNo", grant);
        choice.put("expectedDueMinor", 6400);
        var settlement = host.post("/biz/x/food/checks/checkout", choice, clerk.token(), host.key());
        String order = settlement.path("storeOrderNo").asString();
        assertThat(sql.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class,
                order)).isEqualTo(6400);
        assertThat(platform.queryForObject("SELECT consumed_at_ms IS NOT NULL FROM mch_manager_grant WHERE grant_no=?",
                Boolean.class, grant)).isTrue();
        assertThat(sql.queryForObject("SELECT reason FROM " + ind("fnb_operation_receipt")
                + " WHERE object_no=? AND action='CHECKOUT_DISCOUNT'", String.class, check)).isEqualTo("等太久");
        collect(order, 6400);
        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?",
                settlement.path("settlementNo").asString())).isEqualTo("SETTLED");
        var refund = returnLine(batch, foodLines(batch).getLast(), "CANCEL").path("refund");
        assertThat(refund.path("amountMinor").asLong()).as("退一道只退它实付的").isEqualTo(3200);
    }

    private record FeeTable(String check, String batch) { }

    private static final long TABLE_FEE = 3000;

    /**
     * 一桌两道菜各 40.00，另有单列的服务费 30.00，应收 110.00。整桌附加费改成结帐时算以后就是这个样子（等零售的只读接口），
     * 现在没有功能会产生它，所以直接把这批的应收加上去；后面的试算、结帐、建单、收款、退菜都是真的。
     */
    private FeeTable tableWithFee() throws Exception {
        String check = openCheck();
        String batch = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo())).path("batchNo").asString();
        toKitchen(batch);
        assertThat(sql.update("UPDATE ord_pay_group SET pay_amount=pay_amount+? WHERE pay_group_no=(SELECT payment_root_no"
                + " FROM " + ind("fnb_core_order_binding") + " WHERE batch_no=?)", TABLE_FEE, batch)).isOne();
        return new FeeTable(check, batch);
    }

    /**
     * 已知的错：现在的附加费（功能缺省关着）由零售摊进每道菜的金额里，餐饮认不出来，人工折扣会连服务费一起打，
     * 退菜也会把服务费退掉一份。改成整桌结帐时算、单列一行以后（C 方案 §3.5）这里要变成 8000、3000、9400。
     */
    @Test
    void theOldPerBatchFeeIsHiddenInsideTheDishes() throws Exception {
        String check = openCheck();
        String rule = "FEE" + host.key().replace("-", "").substring(0, 16);
        var saved = context.getBean(PricingFeeRuleService.class).save(
                new PricingSourceFactsPort.Scope("MAIN", "M0001", STORE), "NATIVE", rule,
                new PricingFeeRuleService.SaveReq(-1, new PricingFeeFacts.Definition(PricingFeeFacts.Kind.SERVICE,
                        PricingFeeFacts.Method.FIXED, "TABLE", "TWD", TABLE_FEE, null, TaxClass.STANDARD),
                        "ACTIVE", "native fee"), host.key());
        host.post("/biz/x/food/business-operations/foodFeeSource/bind", Map.of("request", Map.of(
                "expectedVersion", -1, "checkNo", check, "ruleNo", rule, "revisionNo", saved.revisionNo(),
                "kind", "SERVICE", "unit", "TABLE", "reason", "native fee", "enabled", true)), staff, host.key());
        staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()));
        var trial = host.post("/biz/x/food/check/quote", Map.of("checkNo", check, "manual",
                Map.of("kind", "PERCENT", "payableRateBp", 8000, "reason", "等太久")), staff, host.key());
        assertThat(List.of(trial.path("goodsMinor").asLong(), trial.path("feeMinor").asLong(),
                trial.path("dueMinor").asLong())).containsExactly(11000L, 0L, 8800L);
    }

    /** 试算、结帐、收款；结帐单快照记着服务费与折后应收，订单行的实付合计等于应收 */
    private String settleWithFee(FeeTable table, Map<String, Object> benefit, long due) throws Exception {
        var choice = new java.util.HashMap<String, Object>(benefit);
        choice.put("checkNo", table.check());
        var trial = host.post("/biz/x/food/check/quote", choice, staff, host.key());
        assertThat(List.of(trial.path("goodsMinor").asLong(), trial.path("feeMinor").asLong(),
                trial.path("discountMinor").asLong(), trial.path("dueMinor").asLong()))
                .containsExactly(8000L, TABLE_FEE, 8000 + TABLE_FEE - due, due);
        choice.put("expectedDueMinor", due);
        var settlement = host.post("/biz/x/food/checks/checkout", choice, staff, host.key());
        String number = settlement.path("settlementNo").asString(), order = settlement.path("storeOrderNo").asString();
        var frozen = snapshot(number);
        assertThat(frozen.path("feeMinor").asLong()).isEqualTo(TABLE_FEE);
        assertThat(frozen.path("dueMinor").asLong()).isEqualTo(due);
        assertThat(paidShares(order).stream().mapToLong(Long::longValue).sum()).isEqualTo(due);
        collect(order, due);
        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?", number)).isEqualTo("SETTLED");
        return number;
    }

    /** 退最后一道，回退了多少；结帐单快照不因退菜改动，订单记下的已退等于这次退的 */
    private long refundLastDish(FeeTable table, String settlement) throws Exception {
        var before = snapshot(settlement);
        var refund = returnLine(table.batch(), foodLines(table.batch()).getLast(), "CANCEL").path("refund");
        assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        String order = refund.path("storeOrderNo").asString();
        assertThat(sql.queryForObject("SELECT SUM(refunded_minor) FROM ord_item WHERE store_order_no=?", Long.class,
                order)).isEqualTo(refund.path("amountMinor").asLong());
        assertThat(sql.queryForObject("SELECT refunded_minor FROM ord_item WHERE store_order_no=? AND title='其他费用'",
                Long.class, order)).as("服务费没退").isZero();
        assertThat(snapshot(settlement)).isEqualTo(before);
        return refund.path("amountMinor").asLong();
    }

    private JsonNode snapshot(String settlement) {
        return json.readTree(sql.queryForObject("SELECT request_snapshot FROM fnb_settlement"
                + " WHERE settlement_no=?", String.class, settlement));
    }

    private String orderOf(String settlement) {
        return sql.queryForObject("SELECT core_cashier_ref FROM fnb_settlement WHERE settlement_no=?",
                String.class, settlement);
    }

    private List<Long> paidShares(String order) {
        return sql.queryForList("SELECT paid_share_minor FROM ord_item WHERE store_order_no=? ORDER BY id", Long.class,
                order);
    }

    /** 活动只减菜钱：服务费 30.00 原样，退一道就是它分到活动后的实付 */
    @Test
    void anActivityLeavesTheTableFeeWholeWhenADishIsReturned() throws Exception {
        String activity = cut500();
        var table = tableWithFee();
        String settlement = settleWithFee(table, Map.of("activityNos", List.of(activity)), 10500);
        var shares = paidShares(orderOf(settlement));
        assertThat(shares).as("两道菜共 75.00，服务费 30.00").hasSize(3).endsWith(TABLE_FEE);
        assertThat(refundLastDish(table, settlement)).isEqualTo(shares.get(1)).isIn(3700L, 3800L);
    }

    /**
     * 人工打八折：应收 (80.00 × 0.8) + 30.00 = 94.00，快照里服务费 30.00 都对。
     * 已知的错：零售把折扣也摊到服务费那行（清单 X20），所以一道菜实付记成 34.00、退 34.00，应该是 32.00。
     * 零售让服务费行不参加摊分以后，这里要改成 3200、3200、3000。
     */
    @Test
    void aManualDiscountRefundsSlightlyTooMuchUntilRetailKeepsTheFeeOut() throws Exception {
        var table = tableWithFee();
        String settlement = settleWithFee(table, Map.of("manual",
                Map.of("kind", "PERCENT", "payableRateBp", 8000, "reason", "等太久")), 9400);
        assertThat(snapshot(settlement).toString()).contains("等太久", "1600");
        assertThat(paidShares(orderOf(settlement))).containsExactly(3400L, 3400L, 2600L);
        assertThat(refundLastDish(table, settlement)).isEqualTo(3400);
    }

    /** 真的签授权单（店长 PIN）再打折：过期的、别家门店签的、用过的都不认；拒绝后这桌还能接着结 */
    @Test
    void onlyAFreshGrantFromThisStoreCanDiscount() throws Exception {
        when(collections.voidOpen(any(), any(), any())).thenReturn(true);
        String other = otherStore();
        var clerk = colleague(clerkRole(), STORE, other);
        var boss = manager(STORE, other);
        String check = openCheck();
        toKitchen(staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo())).path("batchNo").asString());

        String expired = grant(STORE, clerk, boss);
        platform.update("UPDATE mch_manager_grant SET expires_at_ms=1 WHERE grant_no=?", expired);
        refused(discount(check, clerk, expired), "EXPIRED");
        refused(discount(check, clerk, grant(other, clerk, boss)), "MISMATCH");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_settlement WHERE quote_ref=?", Long.class,
                "CHECK:" + check)).as("被拒的不留结帐单").isZero();
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", String.class,
                check)).isEqualTo("OPEN");

        String good = grant(STORE, clerk, boss);
        var settled = discount(check, clerk, good);
        assertThat(settled.path("code").asInt()).as(settled.toString()).isZero();
        assertThat(settled.path("data").path("dueMinor").asLong()).isEqualTo(6400);
        assertThat(snapshot(settled.path("data").path("settlementNo").asString()).toString())
                .contains(good, boss.no());

        host.post("/biz/store-orders/" + settled.path("data").path("storeOrderNo").asString() + "/cancel",
                Map.of("reason", "重结"), staff, host.key());
        refused(discount(check, clerk, good), "USED");
        assertThat(discount(check, clerk, grant(STORE, clerk, boss)).path("code").asInt()).as("重新授权就行").isZero();
    }

    /** 客人走了、放台关帐之后才回来付：与桌边结帐一样自动带出收款当时的活动，补收与零售实收都是活动后的数 */
    @Test
    void aReleasedTablePaysWithTheActivityRunningWhenItPays() throws Exception {
        String check = openCheck();
        String batch = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo())).path("batchNo").asString();
        toKitchen(batch);
        finishKitchen(batch);
        for (var running : activities.list("M0001", false))
            if (PmtActivity.RUNNING.equals(running.status()))
                activities.setStatus("M0001", running.activityNo(), PmtActivity.PAUSED);
        assertThat(quoteAuto(check).path("dueMinor").asLong()).as("放台前没有活动").isEqualTo(8000);
        host.post("/biz/x/food/business-operations/checkCollaboration/releaseService", Map.of("check", check,
                "version", host.checkVersion(check), "reason", "native left"), staff, host.key());
        var day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(13);
        moveToEndedDay(day, List.of(batch), List.of(check));
        assertThat(signDay(previewDay(day), true).path("code").asInt()).isZero();

        String activity = cut500();
        var trial = quoteAuto(check);
        assertThat(trial.path("dueMinor").asLong()).isEqualTo(7500);
        assertThat(items(trial)).containsExactly("ACTIVITY:" + activity + ":500");
        var stale = host.request("POST", "/biz/x/food/checks/checkout", Map.of("checkNo", check, "activityMode", "AUTO",
                "expectedDueMinor", 8000), staff, host.key());
        assertThat(stale.path("code").asInt()).as("还照放台前的数收").isEqualTo(20002);

        var before = retailMoney();
        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check, "activityMode", "AUTO",
                "expectedDueMinor", 7500), staff, host.key());
        collect(settlement.path("storeOrderNo").asString(), 7500);
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check))
                .isEqualTo("CLOSED");
        assertThat(retailMoney().since(before)).isEqualTo(new Retail(7500, 0));
        paidOn(day.plusDays(1), check);
        assertThat(previewDay(day.plusDays(1)).path("report").path("money").path("lateCollectedMinor").asLong())
                .as("补收与零售当天实收相等").isEqualTo(7500);
    }

    private JsonNode quoteAuto(String check) throws Exception {
        return host.post("/biz/x/food/check/quote", Map.of("checkNo", check, "activityMode", "AUTO"), staff, host.key());
    }

    private static void refused(JsonNode result, String reason) {
        assertThat(result.path("code").asInt()).as(result.toString()).isEqualTo(70103);
        assertThat(result.path("data").path("reason").asString()).isEqualTo(reason);
    }

    private JsonNode discount(String check, Colleague clerk, String grant) throws Exception {
        return host.request("POST", "/biz/x/food/checks/checkout", Map.of("checkNo", check, "manual",
                Map.of("kind", "PERCENT", "payableRateBp", 8000, "reason", "等太久"), "grantNo", grant), clerk.token(),
                host.key());
    }

    private String openCheck() throws Exception {
        return host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(host.table(staff)), staff, host.key())
                .path("check").path("checkNo").asString();
    }

    /** @param no 商家员工号 */
    private record Colleague(String no, String token) { }

    private Colleague colleague(String role, String... stores) throws Exception {
        String no = host.post("/biz/staff", Map.of("loginPhone", "138" + String.format("%08d",
                System.nanoTime() % 100_000_000), "displayName", "native " + role), staff, host.key())
                .path("mchAccountNo").asString();
        for (String store : stores)
            host.post("/biz/staff/store", Map.of("mchAccountNo", no, "storeNo", store, "role", role, "granted", true),
                    staff, host.key());
        return new Colleague(no, tokens.issue(TokenStore.SessionData.of(new LoginUser(Realm.MERCHANT, SubjectKind.MCH,
                no, "native colleague", List.of(), List.of(), "MAIN", null))));
    }

    /** 能点单结帐、不能改价 */
    private String clerkRole() throws Exception { return role("biz:order:create", "biz:order:view"); }

    private String role(String... perms) throws Exception {
        return host.post("/biz/roles", Map.of("name", "NC_" + host.key().substring(0, 6), "perms", List.of(perms)),
                staff, host.key()).path("roleCode").asString();
    }

    private static final String PIN = "2580";

    /** 店长：主体开了 PIN，在每家店自己设好 */
    private Colleague manager(String... stores) throws Exception {
        var boss = colleague("MANAGER", stores);
        at(STORE, "PUT", "/biz/auth/pos-pin/policy", Map.of("enabled", true), staff);
        for (String store : stores)
            assertThat(at(store, "PUT", "/biz/auth/pos-pin", Map.of("newPin", PIN), boss.token()).path("outcome")
                    .asString()).isEqualTo("SAVED");
        return boss;
    }

    /** 店员在这家店的机子上请店长输 PIN */
    private String grant(String store, Colleague clerk, Colleague boss) throws Exception {
        var issued = at(store, "POST", "/biz/auth/manager-grants", Map.of("storeNo", store, "perm", "biz:order:reprice",
                "requesterNo", clerk.no(), "method", "PIN", "principal", boss.no(), "credential", PIN), clerk.token());
        assertThat(issued.path("approverNo").asString()).isEqualTo(boss.no());
        return issued.path("grantNo").asString();
    }

    /** 同一主体的另一家店 */
    private String otherStore() throws Exception {
        return at(STORE, "POST", "/biz/store/create", Map.of("name", "NATIVE-" + host.key().substring(0, 6),
                "address", "native", "entityNo", "M0001"), staff).path("storeNo").asString();
    }

    private JsonNode at(String store, String method, String path, Object body, String token) throws Exception {
        var response = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-Store-No", store).header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", host.key()).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        var result = json.readTree(response.body());
        assertThat(result.path("code").asInt()).as("%s %s", path, result).isZero();
        return result.path("data");
    }

    private String cut500() {
        long now = System.currentTimeMillis();
        return activities.save("M0001", new ActivityDraft(null, "结帐立减", "BASKET", null,
                PmtActivity.TRIGGER_NONE, null, null, PmtActivity.BENEFIT_CUT, 500L, null, null, PmtActivity.ONE_OFF,
                now - 1000, now + 86_400_000L, null, 5, null, List.of(), List.of()), "OP").activityNo();
    }

    private static List<String> items(JsonNode priced) {
        return StreamSupport.stream(priced.path("discounts").spliterator(), false).map(d -> d.path("kind").asString()
                + ":" + d.path("refNo").asString() + ":" + d.path("amountMinor").asLong()).toList();
    }

    private String login(String phone) throws Exception {
        host.post("/mp/user/otp/send", Map.of("phone", phone), buyer().token(), host.key());
        return host.post("/mp/user/login", Map.of("grantType", "PHONE_OTP", "principal", phone,
                "credential", otp.peek(phone).orElseThrow(), "agreed", true), null, host.key())
                .path("token").asString();
    }

    private String memberOf(String phone) {
        String no = "MB" + host.key().replace("-", "").substring(0, 20);
        new JdbcTemplate(memberData).update("INSERT INTO mbr_member(tenant_no,member_no,scope_type,scope_no,entity_no,"
                + "person_no,status,source,first_store_no,joined_at,created_at,updated_at)"
                + " VALUES('MAIN',?,'ENTITY','M0001','M0001',?,'ACTIVE','MANUAL',?,1,UTC_TIMESTAMP(),UTC_TIMESTAMP())",
                no, people.findByPhone(phone).orElseThrow().personNo(), STORE);
        return no;
    }

    private String couponStatus(String coupon, String customer) throws Exception {
        for (var each : host.ok("GET", "/mp/coupon/mine", null, customer))
            if (coupon.equals(each.path("userCouponNo").asString())) return each.path("status").asString();
        return null;
    }
}
