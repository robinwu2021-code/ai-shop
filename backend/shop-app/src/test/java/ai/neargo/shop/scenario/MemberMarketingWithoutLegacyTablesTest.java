package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.dto.ActivityVOs.AudienceItem;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.dto.UnifiedActivityViews.SaveDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityCapabilityEvidence;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.promotion.service.ActivityVersionService;
import ai.neargo.shop.event.OutboxDispatcher;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.promotion.service.EntitlementScopeValidationService;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.OpenCollectionPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.promotion.ActivityCapability;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.spi.settle.RefundRequest;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.settle.RefundDispatchResult;
import ai.neargo.shop.spi.settle.RefundDispatchResult.DispatchStatus;
import ai.neargo.shop.support.CashReceiptFixture;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService.OrderRefund;
import ai.neargo.shop.trade.service.impl.AfterSaleActivityReturnConsumer;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitReturnConsumer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 线上的新库没有旧券表、旧的优惠使用记录表和活动效果表。这里把它们全删掉再走一遍真实接口：
 * 领券、下单抵扣、取消退券；线上和柜台带活动的单能下、能取消；没用优惠的单也一样。
 * 还有哪一句查旧表，在这里就会报表不存在。
 */
@Import(MemberMarketingWithoutLegacyTablesTest.Readiness.class)
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true", "shop.promotion.presets.enabled=true", "shop.promotion.presets.enabled-codes=AP009",
        "spring.datasource.url=jdbc:h2:mem:no-legacy-coupon;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class MemberMarketingWithoutLegacyTablesTest {

    private static final String MERCHANT = "M0001";
    private static final String[] LEGACY = {"mkt_coupon", "mkt_coupon_issue", "mkt_user_coupon", "pmt_coupon",
            "pmt_coupon_version", "pmt_coupon_scope", "pmt_coupon_issue", "pmt_user_coupon", "pmt_migration_source",
            "pmt_migration_decision", "pmt_migration_return", "pmt_pay_coupon_projection", "ord_legacy_coupon_checkout",
            "pmt_apply", "pmt_effect_projection", "pmt_enrollment_goods", "pmt_recharge_tier", "pmt_preset_template"};
    private static final List<String> COUNTER_TABLES = List.of("ord_store_order", "ord_price_quote",
            "ord_price_quote_line", "ord_price_quote_allocation");
    private static final long DAY = 86_400_000L;

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otp;
    @Autowired private CouponTemplateService coupons;
    @Autowired protected JdbcTemplate db;
    @Autowired private ActivityService activities;
    @Autowired private ActivityVersionService versions;
    @Autowired private CounterQuoteService quotes;
    @Autowired private StoreOrderService storeOrders;
    @Autowired private StoreOrderBenefitReturnConsumer returns;
    @Autowired private AfterSaleActivityReturnConsumer activityReturns;
    @Autowired private OrderBenefitPort benefits;
    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private OutboxDispatcher dispatcher;
    @Autowired private PersonPort people;
    @Autowired private MemberService members;
    @Autowired private MarketPort markets;
    @Autowired private MerchantQueryPort merchants;
    @MockitoBean private EntitlementScopeValidationService admission;
    @MockitoSpyBean private SettlePort settle;
    /** 柜台单取消前会去收款服务作废没收完的款；这里没有收款 */
    @MockitoBean private OpenCollectionPort collections;
    /** 收退款计划的语句是 MySQL 的 UPDATE … JOIN，H2 跑不了；这里没有计划 */
    @MockitoBean private StoreOrderRefundMapper refundPlans;
    protected JdbcTemplate member;
    protected JdbcTemplate trade;
    private final List<String> running = new ArrayList<>();
    private MockMvc mvc;

    @Autowired
    void moduleData(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData,
            @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource tradeData) {
        member = new JdbcTemplate(memberData);
        trade = new JdbcTemplate(tradeData);
    }

    @BeforeEach
    void dropLegacyTables() {
        for (String table : LEGACY) {
            db.execute("DROP TABLE IF EXISTS " + table);
            member.execute("DROP TABLE IF EXISTS " + table);
        }
        likeTheLiveDatabase();
        when(collections.voidOpen(any(), any(), any())).thenReturn(true);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    /** 测试建表脚本与现场不一样的地方；用正式迁移建库的子类没有这些差别 */
    void likeTheLiveDatabase() {
        db.execute("CREATE ALIAS IF NOT EXISTS JSON_VALUE FOR \"ai.neargo.shop.support.H2JsonFunctions.value\"");
        db.execute("CREATE ALIAS IF NOT EXISTS JSON_SET FOR \"ai.neargo.shop.support.H2JsonFunctions.set\"");
        COUNTER_TABLES.forEach(this::likeTheLiveSchema);
    }

    /** 柜台报价和柜台单按现场交易库的结构写：那边这些列可空、没有检查约束，测试建表脚本里还是主库迁移的旧结构 */
    private void likeTheLiveSchema(String table) {
        db.queryForList("SELECT constraint_name FROM information_schema.table_constraints WHERE table_name=? "
                + "AND constraint_type='CHECK'", String.class, table)
                .forEach(c -> db.execute("ALTER TABLE " + table + " DROP CONSTRAINT \"" + c + "\""));
        db.queryForList("SELECT column_name FROM information_schema.columns WHERE table_name=? AND is_nullable='NO' "
                + "AND column_default IS NULL AND is_identity='NO'", String.class, table)
                .forEach(c -> db.execute("ALTER TABLE " + table + " ALTER COLUMN \"" + c + "\" DROP NOT NULL"));
    }

    @Test
    @DisplayName("领券 → 下单抵扣 → 取消 → 券回到券包，再下一单还能用")
    void couponSurvivesOrderAndCancel() throws Exception {
        String token = TestLogin.consumer(mvc, json, otp, "13000320001");
        String couponNo = new CouponFixture(coupons).cash(MERCHANT, "没有旧表", 500L, 1_000L, 10, 1);
        String held = ok(send(post("/mp/coupon/" + couponNo + "/receive"), token, "{}")).get("userCouponNo").asString();

        JsonNode order = order(token, held);
        String subNo = order.get("subOrders").get(0).get("orderNo").asString();
        assertThat(status(token, held)).isEqualTo("USED");
        assertThat(detail(token, subNo).get("discountLines")).singleElement().satisfies(line -> {
            assertThat(line.get("kind").asString()).isEqualTo("COUPON");
            assertThat(line.get("name").asString()).isEqualTo("没有旧表");
            assertThat(line.get("amountMinor").asLong()).isEqualTo(500L);
            assertThat(line.get("funder").asString()).isEqualTo("MERCHANT");
        });

        cancel(token, order);
        assertThat(status(token, held)).isEqualTo("UNUSED");
        assertThat(detail(token, subNo).get("returned").get("couponTitle").asString()).isEqualTo("没有旧表");

        order(token, held);
        assertThat(status(token, held)).isEqualTo("USED");
    }

    /** 进行中的活动会减到别的用例的单上 */
    @AfterEach
    void stopActivities() {
        running.forEach(no -> member.update("UPDATE pmt_activity SET status='ENDED' WHERE activity_no=?", no));
    }

    @Test
    @DisplayName("线上带活动：名额占一份、详情看得到活动名；取消退一份，另记一笔退回，再取消不多退")
    void onlineActivityOrder() throws Exception {
        String token = TestLogin.consumer(mvc, json, otp, "13000320003");
        String activity = merchantActivity("没有旧表的立减", 300L);

        JsonNode order = order(token, null);
        String subNo = order.get("subOrders").get(0).get("orderNo").asString();
        assertThat(used(activity)).containsExactly(1L, 300L);
        assertThat(detail(token, subNo).get("discountLines")).singleElement().satisfies(line -> {
            assertThat(line.get("kind").asString()).isEqualTo("ACTIVITY");
            assertThat(line.get("name").asString()).isEqualTo("没有旧表的立减");
            assertThat(line.get("amountMinor").asLong()).isEqualTo(300L);
            assertThat(line.get("funder").asString()).isEqualTo("MERCHANT");
        });

        cancel(token, order);
        assertThat(used(activity)).containsExactly(0L, 0L);
        assertThat(records(activity)).containsExactly("USE REVERTED 300", "REVERSAL COMMITTED 300");
    }

    @Test
    @DisplayName("柜台带旧模型活动：报价减多少就占多少，取消退回")
    void counterOrderWithMerchantActivity() {
        String activity = merchantActivity("柜台立减", 200L);
        var order = counterOrder(null, 1);
        assertThat(used(activity)).containsExactly(1L, 200L);
        assertThat(records(activity)).containsExactly("USE COMMITTED 200");

        storeOrders.cancel(counter(), order, "客人不要了");
        assertThat(used(activity)).containsExactly(0L, 0L);
        assertThat(records(activity)).containsExactly("USE REVERTED 200", "REVERSAL COMMITTED 200");
    }

    @Test
    @DisplayName("柜台带新模型活动：会员单能下，额度占一份，取消退回")
    void counterOrderWithPublishedActivity() throws Exception {
        String activity = publishedActivity(200L);
        var order = counterOrder(memberOf("13000320004"), 1);
        assertThat(quota(activity)).containsExactly(1L, 200L);
        assertThat(records(activity)).containsExactly("USE COMMITTED 200");

        storeOrders.cancel(counter(), order, "客人不要了");
        assertThat(quota(activity)).containsExactly(0L, 0L);
        assertThat(records(activity)).containsExactly("USE REVERTED 200", "REVERSAL COMMITTED 200");
    }

    @Test
    @DisplayName("柜台单整单退完：活动名额和券都退；部分退不退，重复通知只退一次")
    void fullCounterRefundReturnsBenefits() throws Exception {
        String activity = merchantActivity("退款也退名额", 200L);
        String token = TestLogin.consumer(mvc, json, otp, "13000320005");
        String couponNo = new CouponFixture(coupons).cash(MERCHANT, "退款也退券", 500L, 1_000L, 10, 1);
        String held = ok(send(post("/mp/coupon/" + couponNo + "/receive"), token, "{}")).get("userCouponNo").asString();
        String order = counterOrder(memberOf("13000320005"), 1, held);
        assertThat(status(token, held)).isEqualTo("USED");

        refunded(order, 100L, false);
        assertThat(used(activity)).containsExactly(1L, 200L);
        assertThat(status(token, held)).isEqualTo("USED");

        trade.update("UPDATE ord_store_order SET status='REFUNDED' WHERE store_order_no=?", order);
        refunded(order, 5_000L, true);
        refunded(order, 5_000L, true);
        assertThat(used(activity)).containsExactly(0L, 0L);
        assertThat(records(activity)).containsExactly("USE REVERTED 200", "REVERSAL COMMITTED 200");
        assertThat(status(token, held)).isEqualTo("UNUSED");
    }

    @Test
    @DisplayName("没用券的单照样能下、能取消")
    void ordersWithoutCoupon() throws Exception {
        String token = TestLogin.consumer(mvc, json, otp, "13000320002");
        JsonNode order = order(token, null);
        cancel(token, order);
        assertThat(detail(token, order.get("payOrderNo").asString()).get("status").asString()).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("柜台真实开单：收齐后会员单数和消费加上，退一部分只减金额，退完单数也减")
    void counterSaleCountsForTheMember() throws Exception {
        String memberNo = memberOf("13000320006");
        String order = counterOrder(memberNo, 1);
        long total = trade.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class, order);
        String payment = "PYO" + key();
        assertThat(settlements.attachCollection(new PaidCollection(payment, store(), order, currency(), total, "WX_NATIVE",
                null, null))).isTrue();
        drain();
        assertThat(spend(memberNo)).isEqualTo(List.of(1L, total));

        refund(order, payment, 100);
        assertThat(spend(memberNo)).isEqualTo(List.of(1L, total - 100));
        refund(order, payment, total - 100);
        assertThat(spend(memberNo)).isEqualTo(List.of(0L, 0L));
    }

    @Test
    @DisplayName("柜台加的、没有顾客账号的会员：能开单，付清计入单数和消费，退款减回；不替他建账号")
    void memberWithoutAccountCanCheckOut() {
        String memberNo = members.enroll(MERCHANT, "13000320008", null, List.of(), store(), "CLERK").getMemberNo();
        String order = counterOrder(memberNo, 1);
        assertThat(trade.queryForObject("SELECT user_no FROM ord_store_order WHERE store_order_no=?", String.class,
                order)).isNull();
        long total = trade.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class, order);
        String payment = "PYO" + key();
        assertThat(settlements.attachCollection(new PaidCollection(payment, store(), order, currency(), total, "WX_NATIVE",
                null, null))).isTrue();
        drain();
        assertThat(spend(memberNo)).isEqualTo(List.of(1L, total));

        refund(order, payment, 100);
        assertThat(spend(memberNo)).isEqualTo(List.of(1L, total - 100));
        refund(order, payment, total - 100);
        assertThat(spend(memberNo)).isEqualTo(List.of(0L, 0L));
        assertThat(people.findByPhone("13000320008").orElseThrow().userNo()).isNull();

        member.update("UPDATE mbr_member SET status='BLOCKED' WHERE member_no=?", memberNo);
        assertThatThrownBy(() -> counterOrder(memberNo, 1)).as("拉黑的仍不能选").isInstanceOfSatisfying(
                BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("没有顾客账号的会员点了券和要认账号的活动：这两样写明原因，不限人的活动照减，报价照出")
    void accountOnlyBenefitsAreExplained() {
        String memberNo = members.enroll(MERCHANT, "13000320009", null, List.of(), store(), "CLERK").getMemberNo();
        String open = merchantActivity("谁都能用", 200L);
        String perPerson = publishedActivity(300L);
        String newcomers = merchantActivity("新客专享", 400L, List.of(new AudienceItem("NON_MEMBER", "ALL")));

        var quote = quotes.create(counter(), new CounterQuoteService.QuoteCmd(key(), currency(),
                List.of(new CounterQuoteService.LineCmd("SKU", "SK0003", 1, null, null, null, null)), memberNo,
                CounterQuoteService.ACTIVITY_EXPLICIT, List.of(open, perPerson, newcomers), "UC-ANY", null));

        assertThat(quote.discounts()).filteredOn(d -> CounterQuoteService.DISCOUNT_ACTIVITY.equals(d.kind()))
                .extracting(CounterQuoteService.DiscountView::refNo).containsExactly(open);
        assertThat(quote.unavailable()).allSatisfy(u -> assertThat(u.reason())
                        .isEqualTo(CounterQuoteService.REASON_MEMBER_ACCOUNT_REQUIRED))
                .extracting(CounterQuoteService.UnavailableView::refNo)
                .containsExactlyInAnyOrder(perPerson, newcomers, "UC-ANY");

        var auto = quotes.create(counter(), new CounterQuoteService.QuoteCmd(key(), currency(),
                List.of(new CounterQuoteService.LineCmd("SKU", "SK0003", 1, null, null, null, null)), memberNo,
                null, null, null, null));
        assertThat(auto.discounts()).as("自动带出也不给新客价").extracting(CounterQuoteService.DiscountView::refNo)
                .doesNotContain(newcomers, perPerson);
    }

    @Test
    @DisplayName("线上带活动和券的单付款后售后退完：券回到券包，活动名额退一份，会员单数和消费跟着减")
    void onlineRefundReturnsTheCoupon() throws Exception {
        String activity = merchantActivity("线上退款", 300L);
        String token = TestLogin.consumer(mvc, json, otp, "13000320007");
        String couponNo = new CouponFixture(coupons).cash(MERCHANT, "线上退款退券", 500L, 1_000L, 10, 1);
        String held = ok(send(post("/mp/coupon/" + couponNo + "/receive"), token, "{}")).get("userCouponNo").asString();
        JsonNode order = order(token, held);
        String orderNo = order.get("subOrders").get(0).get("orderNo").asString();
        assertThat(used(activity)).containsExactly(1L, 300L);
        benefits.releaseActivities(order.get("payOrderNo").asString(), "SO-OTHER");
        assertThat(used(activity)).as("别家的单退完，不动这一家占的").containsExactly(1L, 300L);

        new CashReceiptFixture(context).pay(token, order.get("payOrderNo").asString());
        drain();
        String person = people.findByPhone("13000320007").orElseThrow().personNo();
        String memberNo = member.queryForObject("SELECT member_no FROM mbr_member WHERE person_no=? AND entity_no=?",
                String.class, person, MERCHANT);
        long paid = trade.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class, orderNo);
        assertThat(spend(memberNo)).isEqualTo(List.of(1L, paid));

        // 收款方在测试里没有接：原支付、分账撤回、退款到账直接给成功；没备货的单申请即退
        doAnswer(call -> receipt(call.getArgument(0))).when(settle).refundOrigin(anyString(), any(), any());
        doReturn(true).when(settle).prepareRefundReversal(any(), anyBoolean());
        doAnswer(call -> arrived(call.getArgument(0))).when(settle).requestRefund(any());
        doAnswer(call -> arrived(call.getArgument(0))).when(settle).queryRefundExecution(any(RefundRequest.class));
        ok(send(post("/mp/order/" + orderNo + "/after-sale"), token, "{\"type\":\"REFUND_ONLY\",\"reason\":\"QUALITY\"}"));
        drain();
        assertThat(trade.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class, orderNo))
                .isEqualTo("REFUNDED");
        assertThat(status(token, held)).isEqualTo("UNUSED");
        assertThat(spend(memberNo)).isEqualTo(List.of(0L, 0L));
        assertThat(used(activity)).containsExactly(0L, 0L);
        assertThat(records(activity)).containsExactly("USE REVERTED 300", "REVERSAL COMMITTED 300");
        String event = trade.queryForObject("SELECT after_sale_no FROM ord_after_sale WHERE store_order_no=?",
                String.class, orderNo);
        activityReturns.consumePayload("EV-" + key(), event, json.writeValueAsString(new OrderEvents.AfterSaleRefunded(
                event, orderNo, null, paid, MERCHANT, store(), true, currency(), paid, null)));
        assertThat(used(activity)).as("重复投递不多退").containsExactly(0L, 0L);
        assertThat(detail(token, orderNo).get("discountLines")).as("退回之后仍看得到当时用的活动")
                .anySatisfy(line -> assertThat(line.get("name").asString()).isEqualTo("线上退款"));
    }

    private SettlePort.PaymentReceipt receipt(String payGroup) {
        return trade.queryForObject("SELECT * FROM ord_pay_group WHERE pay_group_no=?", (row, i) ->
                new SettlePort.PaymentReceipt("P-" + payGroup, payGroup, row.getString("user_no"),
                        row.getString("pay_channel"), row.getString("pay_trade_no"), row.getLong("pay_amount"),
                        row.getString("currency"), "SUCCESS", null), payGroup);
    }

    private static RefundDispatchResult arrived(RefundRequest request) {
        return new RefundDispatchResult(request.executionNo(), "PR-" + request.executionNo(), DispatchStatus.SUCCEEDED,
                null, false, System.currentTimeMillis());
    }

    private void refund(String order, String payment, long amount) {
        settlements.recordOrderRefund(new OrderRefund(order, "STORE_COLLECT", null, payment, "WX_NATIVE", "RF-" + key(),
                trade.queryForObject("SELECT record_no FROM ord_payment WHERE pay_order_no=?", String.class, payment), amount, "REFUND", LocalDateTime.now(java.time.ZoneOffset.UTC), "CLERK"));
        drain();
    }

    private void drain() {
        for (int i = 0; i < 50 && dispatcher.pendingCount() > 0; i++) {
            dispatcher.dispatchPending();
        }
    }

    private List<Long> spend(String memberNo) {
        return member.queryForObject("SELECT order_count, total_spent_amount FROM mbr_member WHERE member_no=?",
                (rs, n) -> List.of(rs.getLong(1), rs.getLong(2)), memberNo);
    }

    /** 不限条件的立减，限 5 份 */
    private String merchantActivity(String name, long off) {
        return merchantActivity(name, off, List.of());
    }

    private String merchantActivity(String name, long off, List<AudienceItem> audience) {
        long now = System.currentTimeMillis();
        String no = activities.save(MERCHANT, new ActivityDraft(null, name, "BASKET", null, PmtActivity.TRIGGER_NONE,
                null, null, PmtActivity.BENEFIT_CUT, off, null, null, PmtActivity.ONE_OFF, now - 1000, now + DAY, null,
                5, null, audience, List.of()), "OP").activityNo();
        running.add(no);
        return no;
    }

    private String publishedActivity(long off) {
        var actor = new ActivityActor("MAIN", MERCHANT, "OP", null);
        var definition = new UnifiedActivityDefinition("新模型满减", "ORDER", "AP009", 1,
                new RedemptionScope("STORES", List.of(store())), null,
                new UnifiedActivityDefinition.Schedule("ONE_OFF", Instant.now().minusSeconds(30),
                        Instant.now().plusSeconds(3600), "UTC", List.of(), null, null),
                new UnifiedActivityDefinition.Rule(1, new UnifiedActivityDefinition.Trigger("AMOUNT", 1_000L, null),
                        List.of(new UnifiedActivityDefinition.Benefit("CUT", off, null, null, null)), List.of()),
                10L, 10_000L, 5, currency());
        var draft = versions.saveDraft(actor, new SaveDraft(null, null, definition), key());
        versions.publish(actor, draft.activityNo(), draft.revision(), key());
        running.add(draft.activityNo());
        return draft.activityNo();
    }

    private String counterOrder(String memberNo, int qty) {
        return counterOrder(memberNo, qty, null);
    }

    private String counterOrder(String memberNo, int qty, String couponNo) {
        String client = key();
        var quote = quotes.create(counter(), new CounterQuoteService.QuoteCmd(client, currency(),
                List.of(new CounterQuoteService.LineCmd("SKU", "SK0003", qty, null, null, null, null)),
                memberNo, null, null, couponNo, null));
        var line = quote.lines().getFirst();
        return quotes.createOrder(counter(), new CounterQuoteService.OrderCmd(key(), quote.quoteNo(),
                quote.confirmationDigest(), client,
                List.of(new CounterQuoteService.OrderLine("SKU", "SK0003", qty, line.unitPriceMinor())),
                null, null, null, null)).storeOrderNo();
    }

    private void refunded(String order, long total, boolean full) {
        var event = new OrderEvents.StoreOrderRefunded(order, null, "RETAIL", MERCHANT, store(), "RF-" + key(),
                total, total, full, null, "CNY", 0L, null);
        returns.consumePayload("EV-" + key(), event.aggregateId(), json.writeValueAsString(event));
    }

    private StoreOrderService.Scope counter() {
        return new StoreOrderService.Scope(MERCHANT, store(), "CLERK", false, false);
    }

    /** 用这个手机号登录过的人，建成本店会员 */
    private String memberOf(String phone) throws Exception {
        TestLogin.consumer(mvc, json, otp, phone);
        String person = people.findByPhone(phone).orElseThrow().personNo();
        String no = "MB" + key();
        member.update("INSERT INTO mbr_member(tenant_no,member_no,scope_type,scope_no,entity_no,person_no,status,source,"
                + "first_store_no,joined_at,created_at,updated_at) VALUES('MAIN',?,'ENTITY',?,?,?,'ACTIVE','MANUAL',?,"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", no, MERCHANT, MERCHANT, person, store());
        return no;
    }

    private String store() {
        return db.queryForObject("SELECT MIN(store_no) FROM mch_store WHERE entity_no=? AND deleted=0", String.class, MERCHANT);
    }

    private String currency() {
        return markets.find(merchants.marketOf(MERCHANT)).orElseThrow().currency();
    }

    private List<Long> used(String activity) {
        return member.queryForObject("SELECT quota_used, budget_used_amount FROM pmt_activity WHERE activity_no=?",
                (rs, n) -> List.of(rs.getLong(1), rs.getLong(2)), activity);
    }

    private List<Long> quota(String activity) {
        return member.queryForObject("SELECT quota_used, budget_used_amount FROM pmt_quota WHERE target_no=? "
                + "AND quota_dimension='TOTAL'", (rs, n) -> List.of(rs.getLong(1), rs.getLong(2)), activity);
    }

    private List<String> records(String activity) {
        return member.query("SELECT usage_type, status, amount FROM ent_usage WHERE activity_no=? ORDER BY id",
                (rs, n) -> rs.getString(1) + " " + rs.getString(2) + " " + rs.getLong(3), activity);
    }

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    }

    private JsonNode order(String token, String held) throws Exception {
        send(post("/mp/cart/add"), token, "{\"goodsNo\":\"G0002\",\"skuNo\":\"SK0003\",\"qty\":1}");
        String coupon = held == null ? "" : ",\"couponNo\":\"" + held + "\"";
        String body = "{\"fulfillment\":\"STORE_PICKUP\",\"pickupNo\":\"PP0001\"" + coupon + "}";
        ok(send(post("/mp/order/preview"), token, body));
        return ok(send(post("/mp/order"), token, body));
    }

    private void cancel(String token, JsonNode order) throws Exception {
        ok(send(post("/mp/order/" + order.get("payOrderNo").asString() + "/cancel"), token, "{}"));
    }

    private JsonNode detail(String token, String no) throws Exception {
        return ok(send(get("/mp/order/" + no), token, null));
    }

    private String status(String token, String held) throws Exception {
        for (JsonNode n : ok(send(get("/mp/coupon/mine"), token, null))) {
            if (held.equals(n.get("userCouponNo").asString())) {
                return n.get("status").asString();
            }
        }
        return null;
    }

    private JsonNode send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        request.header("Authorization", "Bearer " + token).header("Idempotency-Key", UUID.randomUUID().toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return json.readTree(mvc.perform(request).andReturn().getResponse().getContentAsString());
    }

    private static JsonNode ok(JsonNode response) {
        assertThat(response.get("code").asInt()).as(response.toString()).isZero();
        return response.get("data");
    }

    @TestConfiguration
    static class Readiness {
        @Bean
        ActivityCapabilityEvidence allReady() {
            return actor -> EnumSet.allOf(ActivityCapability.class);
        }
    }
}
