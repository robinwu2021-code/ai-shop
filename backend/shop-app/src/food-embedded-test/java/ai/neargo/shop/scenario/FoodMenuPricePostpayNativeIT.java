package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.auth.Realm;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.spi.pay.OpenCollectionPort;
import ai.neargo.shop.spi.user.PersonPort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import javax.sql.DataSource;

/** 后付整桌结帐用会员、活动、券：以餐牌价为底，与零售柜台对同样的菜算出来的逐项相同；取消收款就放回。 */
@TestPropertySource(properties = "shop.promotion.activity.enabled=true")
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
        for (String table : List.of("ord_price_quote", "ord_price_quote_line", "ord_price_quote_allocation")) {
            for (String check : sql.queryForList("SELECT constraint_name FROM information_schema.table_constraints"
                    + " WHERE table_schema=DATABASE() AND table_name=? AND constraint_type='CHECK'", String.class, table))
                sql.execute("ALTER TABLE " + table + " DROP CHECK " + check);
            for (var column : sql.queryForList("SELECT column_name AS name, column_type AS type"
                    + " FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=?"
                    + " AND is_nullable='NO' AND column_default IS NULL AND extra=''", table))
                sql.execute("ALTER TABLE " + table + " MODIFY " + column.get("name") + " " + column.get("type"));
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

        String account = host.post("/biz/staff", Map.of("loginPhone", "138" + String.format("%08d",
                System.nanoTime() % 100_000_000), "displayName", "native clerk"), staff, host.key())
                .path("mchAccountNo").asString();
        String role = host.post("/biz/roles", Map.of("name", "NC_" + host.key().substring(0, 6),
                "perms", List.of("biz:order:create", "biz:order:view")), staff, host.key()).path("roleCode").asString();
        host.post("/biz/staff/store", Map.of("mchAccountNo", account, "storeNo", STORE, "role", role, "granted", true),
                staff, host.key());
        String clerk = tokens.issue(TokenStore.SessionData.of(new LoginUser(Realm.MERCHANT, SubjectKind.MCH, account,
                "native clerk", List.of(), List.of(), null, null)));
        String grant = "MGA" + System.nanoTime();
        platform.update("INSERT INTO mch_manager_grant(tenant_no,grant_no,entity_no,store_no,perm,requester_no,"
                + "approver_no,method,approved_at_ms,expires_at_ms) VALUES('MAIN',?,'M0001',?,'biz:order:reprice',?,"
                + "'BOSS','PASSWORD',?,?)", grant, STORE, account, System.currentTimeMillis(),
                System.currentTimeMillis() + 300_000);

        var choice = new java.util.HashMap<String, Object>(Map.of("checkNo", check, "activityMode", "AUTO",
                "manual", manual));
        var trial = host.post("/biz/x/food/check/quote", choice, clerk, host.key());
        assertThat(trial.path("dueMinor").asLong()).isEqualTo(6400)
                .isEqualTo(counter.path("totals").path("receivableMinor").asLong());
        assertThat(items(trial)).isEqualTo(items(counter));
        assertThat(host.request("POST", "/biz/x/food/checks/checkout", choice, clerk, host.key()).path("code").asInt())
                .as("没有授权单").isEqualTo(70006);

        choice.put("grantNo", grant);
        choice.put("expectedDueMinor", 6400);
        var settlement = host.post("/biz/x/food/checks/checkout", choice, clerk, host.key());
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
