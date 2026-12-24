package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.OutboxDispatcher;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.spi.marketing.ActivityRefusal;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.OpenCollectionPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.support.TestLogin;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitReturnConsumer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 餐饮、美业结账用活动和券（TDD-行业结账用活动和券 §5），活动、券、报价、门店订单都是真实服务：占用、并发抢最后一个名额、
 * 取消放回、整单退完退回、改单重算、旧调用方不受影响。
 */
@Import(MemberMarketingWithoutLegacyTablesTest.Readiness.class)
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:industry-benefit;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class IndustryBenefitOrderScenarioTest {

    private static final String MERCHANT = "M0001";
    private static final List<String> COUNTER_TABLES = List.of("ord_store_order", "ord_price_quote",
            "ord_price_quote_line", "ord_price_quote_allocation");
    private static final long DAY = 86_400_000L;

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otp;
    @Autowired private CouponTemplateService coupons;
    @Autowired private JdbcTemplate db;
    @Autowired private ActivityService activities;
    @Autowired private IndustryStoreOrderPort industry;
    @Autowired private StoreOrderBenefitReturnConsumer returns;
    @Autowired private PersonPort people;
    @Autowired private MemberService members;
    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private OutboxDispatcher dispatcher;
    @Autowired private MarketPort markets;
    @Autowired private MerchantQueryPort merchants;
    /** 柜台单取消前会去收款服务作废没收完的款；这里没有收款 */
    @MockitoBean private OpenCollectionPort collections;
    /** 收退款计划的语句是 MySQL 的 UPDATE … JOIN，H2 跑不了；这里没有计划 */
    @MockitoBean private StoreOrderRefundMapper refundPlans;
    private JdbcTemplate member;
    private final List<String> running = new ArrayList<>();
    private MockMvc mvc;

    @Autowired
    void memberMarketingData(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource data) {
        member = new JdbcTemplate(data);
    }

    @BeforeEach
    void prepare() {
        db.execute("CREATE ALIAS IF NOT EXISTS JSON_VALUE FOR \"ai.neargo.shop.support.H2JsonFunctions.value\"");
        db.execute("CREATE ALIAS IF NOT EXISTS JSON_SET FOR \"ai.neargo.shop.support.H2JsonFunctions.set\"");
        COUNTER_TABLES.forEach(this::likeTheLiveSchema);
        when(collections.voidOpen(any(), any(), any())).thenReturn(true);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    /** 进行中的活动会减到别的用例的单上 */
    @AfterEach
    void stopActivities() {
        running.forEach(no -> member.update("UPDATE pmt_activity SET status='ENDED' WHERE activity_no=?", no));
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
    @DisplayName("餐饮一桌用活动和券：占一份名额、核一张券；同单号再送回原单；取消都放回")
    void foodOrderOccupiesAndCancelGivesBack() throws Exception {
        String activity = activity(200L, 5);
        String token = TestLogin.consumer(mvc, json, otp, "13000330001");
        String held = coupon(token);
        String memberNo = memberOf("13000330001");
        var command = food(key(), 6_000, memberNo, new Benefit(null, List.of(activity), held, null));

        assertThat(industry.quote(command).totalMinor()).isEqualTo(5_300);
        assertThat(used(activity)).as("试算不占名额").containsExactly(0L, 0L);
        var order = industry.create(command);
        assertThat(order.totalMinor()).isEqualTo(5_300);
        assertThat(order.discountMinor()).isEqualTo(700);
        assertThat(used(activity)).containsExactly(1L, 200L);
        assertThat(status(token, held)).isEqualTo("USED");
        assertThat(industry.create(command).storeOrderNo()).isEqualTo(order.storeOrderNo());
        assertThat(used(activity)).containsExactly(1L, 200L);

        cancel(order.storeOrderNo());
        assertThat(used(activity)).containsExactly(0L, 0L);
        assertThat(status(token, held)).isEqualTo("UNUSED");
    }

    @Test
    @DisplayName("取消后加了菜重新结：按新金额重算，券和名额占到新单上")
    void changedTableIsPricedAgain() throws Exception {
        String activity = activity(200L, 5);
        String token = TestLogin.consumer(mvc, json, otp, "13000330002");
        String held = coupon(token);
        String memberNo = memberOf("13000330002");
        var benefit = new Benefit(null, List.of(activity), held, null);
        var first = industry.create(food(key(), 6_000, memberNo, benefit));
        cancel(first.storeOrderNo());

        var second = industry.create(food(key(), 8_000, memberNo, benefit));
        assertThat(second.totalMinor()).isEqualTo(7_300);
        assertThat(used(activity)).containsExactly(1L, 200L);
        assertThat(status(token, held)).isEqualTo("USED");
    }

    @Test
    @DisplayName("最后一份名额的单取消：名额退回，但活动已因用完结束，不恢复；再点名这个活动被拒、不留单")
    void cancellingTheLastSlotDoesNotReopenTheActivity() {
        String activity = activity(200L, 1);
        var benefit = new Benefit(null, List.of(activity), null, null);
        cancel(industry.create(food(key(), 6_000, null, benefit)).storeOrderNo());
        assertThat(used(activity)).containsExactly(0L, 0L);
        assertThat(member.queryForMap("SELECT status, ended_reason FROM pmt_activity WHERE activity_no=?", activity))
                .containsEntry("status", PmtActivity.ENDED).containsEntry("ended_reason", PmtActivity.ENDED_QUOTA);

        String again = key();
        assertThatThrownBy(() -> industry.create(food(again, 8_000, null, benefit)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no=?", Long.class, again))
                .isZero();
        assertThat(industry.create(food(key(), 8_000, null, null)).totalMinor()).as("不带活动照常结").isEqualTo(8_000);
    }

    @Test
    @DisplayName("两桌同时抢最后一个名额：只有一桌建成，另一桌整笔拒绝、不留单")
    void onlyOneTableGetsTheLastSlot() throws Exception {
        String activity = activity(200L, 1);
        var benefit = new Benefit(null, List.of(activity), null, null);
        var numbers = List.of(key(), key());
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = numbers.stream().map(no -> pool.submit(() -> {
                start.await();
                try {
                    return industry.create(food(no, 6_000, null, benefit)).status();
                } catch (BizException refused) {
                    return refused.errorCode().name();
                }
            })).toList();
            start.countDown();
            var outcomes = new ArrayList<String>();
            for (var result : results) outcomes.add(result.get());
            assertThat(outcomes).containsExactlyInAnyOrder(IndustryStoreOrderPort.View.AWAITING_PAYMENT,
                    ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE.name());
        }
        assertThat(used(activity)).containsExactly(1L, 200L);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no IN (?,?)",
                Long.class, numbers.toArray())).isEqualTo(1);
    }

    @Test
    @DisplayName("整单退完名额和券都退回，部分退不退，重复通知只退一次")
    void fullRefundGivesBack() throws Exception {
        String activity = activity(200L, 5);
        String token = TestLogin.consumer(mvc, json, otp, "13000330003");
        String held = coupon(token);
        String order = industry.create(food(key(), 6_000, memberOf("13000330003"),
                new Benefit(null, List.of(activity), held, null))).storeOrderNo();
        refunded(order, 100L, false);
        assertThat(used(activity)).containsExactly(1L, 200L);
        assertThat(status(token, held)).isEqualTo("USED");

        db.update("UPDATE ord_store_order SET status='REFUNDED' WHERE store_order_no=?", order);
        refunded(order, 5_300L, true);
        refunded(order, 5_300L, true);
        assertThat(used(activity)).containsExactly(0L, 0L);
        assertThat(status(token, held)).isEqualTo("UNUSED");
    }

    @Test
    @DisplayName("只传整单优惠的旧调用方：不带出活动、不占名额，金额照旧")
    void oldCallersAreUntouched() {
        String activity = activity(200L, 5);
        var order = industry.create(new CreateCommand(MERCHANT, store(), "CLERK", "FOOD", "DINE_IN", key(), key(),
                currency(), List.of(new Line("B1", "SK0003", "菜", 1, 6_000)), 300));
        assertThat(order.totalMinor()).isEqualTo(5_700);
        assertThat(used(activity)).containsExactly(0L, 0L);
    }

    @Test
    @DisplayName("服务费不打折：只传整单优惠、活动加券加整单优惠，费用行的实付都是原价")
    void theFeeLineIsPaidInFull() throws Exception {
        assertThat(paidShares(industry.create(withFee(1_600, null, null)).storeOrderNo()))
                .containsExactly(3_200L, 3_200L, 3_000L);

        String token = TestLogin.consumer(mvc, json, otp, "13000330004");
        var benefit = new Benefit(null, List.of(activity(200L, 5)), coupon(token), null);
        String order = industry.create(withFee(300, memberOf("13000330004"), benefit)).storeOrderNo();
        assertThat(paidShares(order)).containsExactly(3_500L, 3_500L, 3_000L);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_price_quote_allocation a JOIN ord_price_quote_line l"
                + " ON l.quote_line_no=a.quote_line_no WHERE a.store_order_no=? AND l.goods_minor=3000",
                Long.class, order))
                .as("费用行没有一笔优惠").isZero();
    }

    @Test
    @DisplayName("没有顾客账号的会员在餐饮结账：不带优惠和带不限人的活动都能结，付清各计一单；点券整笔拒绝并说明原因")
    void memberWithoutAccountIsCounted() {
        String memberNo = members.enroll(MERCHANT, "13000330008", null, List.of(), store(), "CLERK").getMemberNo();
        String activity = activity(200L, 5);
        pay(industry.create(food(key(), 6_000, memberNo, null)));
        pay(industry.create(food(key(), 6_000, memberNo, new Benefit(null, List.of(activity), null, null))));
        for (int i = 0; i < 50 && dispatcher.pendingCount() > 0; i++) dispatcher.dispatchPending();
        assertThat(member.queryForObject("SELECT order_count FROM mbr_member WHERE member_no=?", Long.class, memberNo))
                .isEqualTo(2);

        assertThatThrownBy(() -> industry.quote(food(key(), 6_000, memberNo,
                new Benefit(null, List.of(), "UC-ANY", null)))).isInstanceOfSatisfying(BizDetailedException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.COUPON_NOT_APPLICABLE);
                    assertThat(e.details()).containsEntry("reason", ActivityRefusal.Reason.MEMBER_ACCOUNT_REQUIRED.name());
                });
    }

    private void pay(IndustryStoreOrderPort.View order) {
        assertThat(settlements.attachCollection(new PaidCollection("PYO" + key(), store(), order.storeOrderNo(),
                currency(), order.totalMinor(), "WX_NATIVE", null, null))).isTrue();
    }

    private CreateCommand withFee(long discount, String memberNo, Benefit benefit) {
        String no = key();
        return new CreateCommand(MERCHANT, store(), "CLERK", "FOOD", "DINE_IN", no, no, currency(),
                List.of(new Line("B1", "SK0003", "菜", 1, 4_000), new Line("B1", "SK0003", "菜", 1, 4_000),
                        new Line("B1", null, "其他费用", 1, 3_000)), discount, memberNo, null, benefit);
    }

    private List<Long> paidShares(String order) {
        return db.queryForList("SELECT paid_share_minor FROM ord_item WHERE store_order_no=? ORDER BY id", Long.class,
                order);
    }

    private CreateCommand food(String no, long amount, String memberNo, Benefit benefit) {
        return new CreateCommand(MERCHANT, store(), "CLERK", "FOOD", "DINE_IN", no, no, currency(),
                List.of(new Line("B1", "SK0003", "菜", 1, amount)), 0, memberNo, null, benefit);
    }

    private void cancel(String order) {
        industry.cancel(MERCHANT, store(), "CLERK", order, "加菜重结");
    }

    /** 满 1000 减 500 的券，领一张 */
    private String coupon(String token) throws Exception {
        String no = new CouponFixture(coupons).cash(MERCHANT, "结账用券", 500L, 1_000L, 10, 1);
        return ok(send(post("/mp/coupon/" + no + "/receive"), token, "{}")).get("userCouponNo").asString();
    }

    /** 不限条件的立减，限 {@code quota} 份 */
    private String activity(long off, int quota) {
        long now = System.currentTimeMillis();
        String no = activities.save(MERCHANT, new ActivityDraft(null, "结账立减", "BASKET", null,
                PmtActivity.TRIGGER_NONE, null, null, PmtActivity.BENEFIT_CUT, off, null, null, PmtActivity.ONE_OFF,
                now - 1000, now + DAY, null, quota, null, List.of(), List.of()), "OP").activityNo();
        running.add(no);
        return no;
    }

    private void refunded(String order, long total, boolean full) {
        var event = new OrderEvents.StoreOrderRefunded(order, null, "FOOD", MERCHANT, store(), "RF-" + key(),
                total, total, full, null, "CNY", 0L, null);
        returns.consumePayload("EV-" + key(), event.aggregateId(), json.writeValueAsString(event));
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

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 24);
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
}
