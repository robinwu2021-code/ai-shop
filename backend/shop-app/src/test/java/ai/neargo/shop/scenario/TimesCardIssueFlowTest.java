package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.common.PhoneRegions;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.runtime.TransactionalOutboxHandler;
import ai.neargo.shop.product.service.impl.ListingGate;
import ai.neargo.shop.promotion.dto.TimesCardIssueReason;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardIssueFailureVO;
import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardSaveCmd;
import ai.neargo.shop.promotion.event.TimesCardOrderConsumer;
import ai.neargo.shop.promotion.service.TimesCardIssueService;
import ai.neargo.shop.promotion.service.TimesCardSaleService;
import ai.neargo.shop.promotion.service.TimesCardTemplateService;
import ai.neargo.shop.spi.trade.TimesCardOrderPort;
import ai.neargo.shop.spi.trade.TimesCardOrderPort.CardLine;
import ai.neargo.shop.spi.trade.TimesCardOrderPort.OrderFact;
import ai.neargo.shop.support.TestLogin;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 次卡没绑好不能上架、付清了没发出去的看得到也补得上（TDD-次卡定义售卖扣次退次 §8）。订单、商品、卡都落真库。 */
@SpringBootTest
@ActiveProfiles("test")
class TimesCardIssueFlowTest {

    private static final int UNITS = 5;
    private static final int NOT_DEFINED = 40049;
    private static final int NOT_FOUND = 10404;

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private OtpStore otp;
    @Autowired private JdbcTemplate main;
    @Autowired private TimesCardTemplateService cards;
    @Autowired private TimesCardSaleService sales;
    @Autowired private TimesCardIssueService issues;
    @Autowired private TimesCardOrderPort orders;
    @Autowired private ListingGate gate;
    @Autowired private TimesCardOrderConsumer consumer;
    @Autowired @Qualifier("dataSource") private DataSource platform;
    @Autowired @Qualifier("transactionManager") private PlatformTransactionManager platformTx;
    private JdbcTemplate member;

    private MockMvc mvc;
    private String token;
    private String id;
    private String entity;
    private String store;
    private String otherStore;
    private String goods;
    private String sku;
    /** 每个用例一段自己的付清时间，补发只扫这一段，不碰别的用例留下的单 */
    private long paidAt;

    @Autowired
    void memberData(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource data) {
        member = new JdbcTemplate(data);
    }

    @BeforeEach
    void merchant() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String phone = "186" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999);
        token = TestLogin.merchantOwner(mvc, json, otp, phone);
        String login = main.queryForObject("SELECT login_no FROM mch_login_credential WHERE scope_key='*' "
                + "AND cred_type='PHONE' AND cred_value=?", String.class, PhoneRegions.e164(phone).orElseThrow());
        entity = "TI-E-" + id;
        store = "TI-S-" + id;
        otherStore = "TI-T-" + id;
        goods = "TI-G-" + id;
        sku = "TI-K-" + id;
        paidAt = Instant.parse("2001-01-01T00:00:00Z").toEpochMilli()
                + ThreadLocalRandom.current().nextLong(0, 200_000) * 3_600_000L;
        main.update("INSERT INTO mch_entity(entity_no,owner_user_no,owner_login_no,name,status,tenant_no,created_at,"
                + "updated_at) VALUES (?,?,?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                entity, login, login, entity);
        for (String s : List.of(store, otherStore)) {
            main.update("INSERT INTO mch_store(store_no,entity_no,name,status,tenant_no,created_at,updated_at)"
                    + " VALUES (?,?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", s, entity, s);
        }
        main.update("INSERT INTO mch_account(mch_account_no,entity_no,user_no,login_no,is_owner,is_primary,status,"
                + "tenant_no,created_at,updated_at) VALUES (?,?,?,?,1,1,'ACTIVE','MAIN',CURRENT_TIMESTAMP,"
                + "CURRENT_TIMESTAMP)", "TI-A-" + id, entity, login, login);
        goods(goods, "CARD");
        sku(goods, sku);
    }

    // ---------------------------------------------------------------- 上架

    @Test
    @DisplayName("★★★ 次卡商品没设次卡上不了架，设好就能上；普通商品不受影响")
    void cardGoodsNeedsItsCardToList() throws Exception {
        assertThat(code(toggle(goods))).isEqualTo(NOT_DEFINED);
        assertThat(onSale(goods)).isZero();

        define(sku);
        ok(toggle(goods));
        assertThat(onSale(goods)).isOne();

        goods("N-" + goods, "NORMAL");
        sku("N-" + goods, "N-" + sku);
        ok(toggle("N-" + goods));
    }

    @Test
    @DisplayName("★★ 每个在用的规格都要设：漏一个不能上架，停用的规格不算")
    void everyActiveSkuNeedsItsCard() throws Exception {
        define(sku);
        sku(goods, "B-" + sku);
        assertThat(code(toggle(goods))).isEqualTo(NOT_DEFINED);
        main.update("UPDATE prd_sku SET status='DISABLED' WHERE sku_no=?", "B-" + sku);
        ok(toggle(goods));
    }

    @Test
    @DisplayName("★★ 停售的次卡算设过，已结束的不算；草稿里还没有规格号的不能换版上架")
    void pausedCountsEndedDoesNot() {
        String card = define(sku);
        cards.setStatus(entity, card, "PAUSED");
        sales.requireDefined(entity, List.of(sku));
        cards.setStatus(entity, card, "ENDED");
        refused(() -> sales.requireDefined(entity, List.of(sku)), ErrorCode.TIMES_CARD_NOT_DEFINED);

        String category = "TI-C-" + id;
        main.update("INSERT INTO prd_category(category_no,name,template,status,tenant_no,created_at,updated_at) VALUES "
                + "(?,'次卡','VOUCHER','ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", category);
        main.update("INSERT INTO prd_store_category(tenant_no,store_no,platform_category_no,enabled) VALUES "
                + "('MAIN',?,?,1)", store, category);
        sku(goods, "B-" + sku);
        define("B-" + sku);
        gate.requireListable(entity, store, category, List.of("B-" + sku));
        List<String> withNew = new ArrayList<>(List.of("B-" + sku));
        withNew.add(null);
        refused(() -> gate.requireListable(entity, store, category, withNew), ErrorCode.TIMES_CARD_NOT_DEFINED);
    }

    // ---------------------------------------------------------------- 付清事件

    @Test
    @DisplayName("★★★ 统一发件箱投递付清事件：真的发出卡，重投不多发，全退后收回；处理失败可以重投")
    void unifiedDeliveryIssuesTheCard() {
        define(sku);
        String order = order("P", "TI-U-" + id, 2);
        assertThat(deliver(consumer, "STORE_ORDER_PAID", order)).isEqualTo(DeliveryResult.Kind.SENT);
        assertThat(held(order)).isEqualTo(2);
        assertThat(deliver(consumer, "STORE_ORDER_PAID", order)).isEqualTo(DeliveryResult.Kind.SENT);
        assertThat(held(order)).isEqualTo(2);

        main.update("UPDATE ord_store_order SET status='REFUNDED' WHERE store_order_no=?", order);
        assertThat(deliver(consumer, "STORE_ORDER_REFUNDED", order)).isEqualTo(DeliveryResult.Kind.SENT);
        assertThat(held(order)).isZero();

        // 没有订单服务可用：结果要是可重投，不能停在「结果未知」等人处理
        assertThat(deliver(new TimesCardOrderConsumer(null, json), "STORE_ORDER_PAID", order))
                .isEqualTo(DeliveryResult.Kind.RETRYABLE);
    }

    private DeliveryResult.Kind deliver(TimesCardOrderConsumer target, String type, String order) {
        String no = "TI-V-" + UUID.randomUUID().toString().substring(0, 12);
        return new TransactionalOutboxHandler(target, platform, platformTx, "sys_event_consumed").handle(
                new OutboxEnvelope(no, "PLATFORM", no, "STORE_ORDER", order, type, 1, "STORE_ORDER:" + order, 0,
                        "{\"storeOrderNo\":\"" + order + "\"}", Instant.now())).kind();
    }

    // ---------------------------------------------------------------- 没发出去的留记录

    @Test
    @DisplayName("★★★ 没有买家：留一条记录，重复来不多留；补上买家后重试发出去，再重试不多发")
    void missingBuyerIsRecordedThenRetried() throws Exception {
        define(sku);
        String order = order("1", null, 2);
        sales.sync(order);
        sales.sync(order);
        JsonNode list = ok(get("/biz/times-card/issue-failure/list"));
        assertThat(list.size()).isOne();
        JsonNode row = list.get(0);
        assertThat(row.path("storeOrderNo").asString()).isEqualTo(order);
        assertThat(row.path("storeNo").asString()).isEqualTo(store);
        assertThat(row.path("skuNo").asString()).isEqualTo(sku);
        assertThat(row.path("title").asString()).isEqualTo("护理次卡");
        assertThat(row.path("quantity").asInt()).isEqualTo(2);
        assertThat(row.path("reason").asString()).isEqualTo("NO_BUYER");
        assertThat(row.path("status").asString()).isEqualTo("EXCEPTION");
        assertThat(held(order)).isZero();

        String issueNo = row.path("issueNo").asString();
        assertThat(ok(retry(issueNo)).path("status").asString()).isEqualTo("EXCEPTION");

        main.update("UPDATE ord_store_order SET user_no=?, customer_kind='USER', admission_kind='LEGACY_FUNDED',"
                + "identity_revision=1 WHERE store_order_no=?", "TI-U-" + id, order);
        for (int i = 0; i < 2; i++) {
            JsonNode done = ok(retry(issueNo));
            assertThat(done.path("status").asString()).isEqualTo("COMMITTED");
            assertThat(done.path("reason").isNull() || done.path("reason").isMissingNode()).isTrue();
        }
        assertThat(held(order)).isEqualTo(2);
        assertThat(ok(get("/biz/times-card/issue-failure/list")).size()).isZero();
        assertThat(code(retry("PG-NOBODY"))).isEqualTo(NOT_FOUND);
    }

    @Test
    @DisplayName("★★★ 没设次卡的卡类商品卖出去了：记下来给商家看，标题用商品名；退款后不用再发")
    void soldWithoutCardIsRecordedAndEndsWithRefund() {
        String order = order("1", "TI-U-" + id, 1);
        sales.sync(order);
        TimesCardIssueFailureVO row = failures().getFirst();
        assertThat(row.reason()).isEqualTo(TimesCardIssueReason.NO_CARD);
        assertThat(row.cardNo()).isNull();
        assertThat(row.title()).isEqualTo("护理次卡商品");

        main.update("UPDATE ord_store_order SET status='REFUNDED' WHERE store_order_no=?", order);
        assertThat(issues.retry(entity, null, row.issueNo()).status()).isEqualTo("ABORTED");
        assertThat(failures()).isEmpty();
        assertThat(held(order)).isZero();
    }

    @Test
    @DisplayName("★★★ 一行出错：别的行照发，错误照样抛出去；修好后重试只补没发的那行")
    void oneBrokenLineDoesNotBlockTheOthers() {
        define(sku);
        sku(goods, "B-" + sku);
        define("B-" + sku);
        String order = order("1", "TI-U-" + id, 1);
        line(order, "B-" + sku, 1);
        member.update("UPDATE ent_template SET total_units=NULL WHERE sale_sku_no=?", sku);

        assertThatThrownBy(() -> sales.sync(order)).isInstanceOf(RuntimeException.class);
        assertThat(held(order)).isOne();
        TimesCardIssueFailureVO row = failures().getFirst();
        assertThat(row.reason()).isEqualTo(TimesCardIssueReason.ISSUE_FAILED);
        assertThat(row.skuNo()).isEqualTo(sku);

        member.update("UPDATE ent_template SET total_units=? WHERE sale_sku_no=?", UNITS, sku);
        assertThat(issues.retry(entity, null, row.issueNo()).status()).isEqualTo("COMMITTED");
        assertThat(held(order)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM ent_grant WHERE source_no=?", order)).isEqualTo(2);
    }

    @Test
    @DisplayName("★★★ 只看得到自己能管的店、自己的主体")
    void failuresStayInScope() {
        String order = order("1", null, 1);
        sales.sync(order);
        String issueNo = failures().getFirst().issueNo();
        assertThat(issues.failures(entity, Set.of(store))).hasSize(1);
        assertThat(issues.failures(entity, Set.of(otherStore))).isEmpty();
        assertThat(issues.failures(entity, Set.of())).isEmpty();
        assertThat(issues.failures("SOMEONE-ELSE", null)).isEmpty();
        refused(() -> issues.retry(entity, Set.of(otherStore), issueNo), ErrorCode.NOT_FOUND);
        refused(() -> issues.retry("SOMEONE-ELSE", null, issueNo), ErrorCode.NOT_FOUND);
    }

    // ---------------------------------------------------------------- 补发

    @Test
    @DisplayName("★★★ 付清、退款事件都丢了：补发补上、收回；重复跑不多发，对齐了的不再处理")
    void reissueAlignsOrdersWhoseEventsWereLost() {
        define(sku);
        String paid = order("1", "TI-U-" + id, 2);
        String refunded = order("2", "TI-V-" + id, 1);
        sales.sync(refunded);
        main.update("UPDATE ord_store_order SET status='REFUNDED' WHERE store_order_no=?", refunded);
        order("3", "TI-W-" + id, 1);
        main.update("UPDATE ord_store_order SET paid_at=NULL WHERE store_order_no=?", no("3"));

        assertThat(reissue()).isEqualTo(2);
        assertThat(held(paid)).isEqualTo(2);
        assertThat(held(refunded)).isZero();
        assertThat(held(no("3"))).isZero();
        assertThat(reissue()).isZero();
        assertThat(held(paid)).isEqualTo(2);
    }

    @Test
    @DisplayName("★★ 总发不出去的单：不算出错单里没设卡的，也不挡着别的单")
    void brokenOrderDoesNotBlockReissue() {
        define(sku);
        sku(goods, "B-" + sku);
        define("B-" + sku);
        String broken = order("1", "TI-U-" + id, 1);
        main.update("UPDATE ord_item SET sku_no=? WHERE store_order_no=?", "B-" + sku, broken);
        member.update("UPDATE ent_template SET total_units=NULL WHERE sale_sku_no=?", "B-" + sku);
        String good = order("2", "TI-V-" + id, 1);

        assertThat(issues.reissue(from(), to(), 200).failed()).isPositive();
        assertThat(held(good)).isOne();
        assertThat(failures()).singleElement().extracting(TimesCardIssueFailureVO::storeOrderNo).isEqualTo(broken);

        // 留了记录的走重试那条路：刚试过的先放一放，过几分钟再试
        member.update("UPDATE ent_template SET total_units=? WHERE sale_sku_no=?", UNITS, "B-" + sku);
        issues.reissue(from(), to(), 200);
        assertThat(held(broken)).isZero();
        member.update("UPDATE ent_grant SET updated_at='2001-01-01 00:00:00' WHERE source_no=?", broken);
        issues.reissue(from(), to(), 200);
        assertThat(held(broken)).isOne();
    }

    @Test
    @DisplayName("★★ 按付清时间列含卡的单：柜台单看单上的时间，线上单看合并支付单；没卡的、没付的不给；分批接得上")
    void paidOrdersWithCards() {
        String counter = order("1", "TI-U-" + id, 2);
        String online = order("2", "TI-U-" + id, 1);
        main.update("UPDATE ord_store_order SET paid_at=NULL WHERE store_order_no=?", online);
        main.update("INSERT INTO ord_pay_group(pay_group_no,user_no,status,paid_at,created_at,updated_at) VALUES "
                + "(?,?,'PAID',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", "P-" + online, "TI-U-" + id, paidAt);
        String plain = order("3", "TI-U-" + id, 1);
        main.update("UPDATE ord_item SET category_type='NORMAL' WHERE store_order_no=?", plain);
        main.update("UPDATE ord_store_order SET paid_at=NULL WHERE store_order_no=?", order("4", "TI-U-" + id, 1));

        List<OrderFact> first = orders.paidWithCards(paidAt, paidAt + 1, "", 1);
        assertThat(first).extracting(OrderFact::storeOrderNo).containsExactly(counter);
        assertThat(first.getFirst().paidAt()).isEqualTo(paidAt);
        assertThat(first.getFirst().cards()).singleElement().extracting(CardLine::qty).isEqualTo(2);
        List<OrderFact> next = orders.paidWithCards(paidAt, paidAt + 1, counter, 10);
        assertThat(next).extracting(OrderFact::storeOrderNo).containsExactly(online);
        assertThat(next.getFirst()).isEqualTo(orders.find(online));
        assertThat(orders.paidWithCards(paidAt + 1, paidAt + 2, "", 10)).isEmpty();
    }

    // ---------------------------------------------------------------- 夹具

    private int reissue() {
        var done = issues.reissue(from(), to(), 200);
        assertThat(done.failed()).isZero();
        return done.tried();
    }

    private Instant from() {
        return Instant.ofEpochMilli(paidAt);
    }

    private Instant to() {
        return Instant.ofEpochMilli(paidAt + 1);
    }

    private List<TimesCardIssueFailureVO> failures() {
        return issues.failures(entity, null);
    }

    private String define(String skuNo) {
        return cards.create(entity, new TimesCardSaveCmd("护理次卡", skuNo, UNITS, "RELATIVE", 365, null, null,
                List.of(), List.of(), null, null, null), "OP").cardNo();
    }

    private void goods(String no, String type) {
        main.update("INSERT INTO prd_goods(goods_no,entity_no,store_no,title,type,on_sale,audit_status,created_at,"
                + "updated_at) VALUES (?,?,?,'护理次卡商品',?,0,'APPROVED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                no, entity, store, type);
    }

    private void sku(String goodsNo, String skuNo) {
        main.update("INSERT INTO prd_sku(sku_no,goods_no,entity_no,market,price,status,created_at,updated_at) VALUES "
                + "(?,?,?,'CN',50000,'ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", skuNo, goodsNo, entity);
    }

    private int onSale(String goodsNo) {
        return main.queryForObject("SELECT on_sale FROM prd_goods WHERE goods_no=?", Integer.class, goodsNo);
    }

    private String no(String n) {
        return "TI-O-" + id + "-" + n;
    }

    /** 柜台付清的单，买一种次卡。没有买家的只会是渠道单 */
    private String order(String n, String userNo, int qty) {
        String order = no(n);
        main.update("INSERT INTO ord_store_order(store_order_no,pay_group_no,user_no,entity_no,store_no,status,"
                + "fulfillment,paid_at,customer_kind,admission_kind,identity_revision,caller,created_at,updated_at) "
                + "VALUES (?,?,?,?,?,'COMPLETED','STORE_PICKUP',?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", order,
                "P-" + order, userNo, entity, store, paidAt, userNo == null ? "CHANNEL" : "USER",
                userNo == null ? "CHANNEL" : "LEGACY_FUNDED", userNo == null ? null : 1, "RETAIL");
        line(order, sku, qty);
        return order;
    }

    private void line(String order, String skuNo, int qty) {
        main.update("INSERT INTO ord_item(store_order_no,pay_group_no,goods_no,sku_no,title,category_type,qty,amount,"
                + "created_at,updated_at) VALUES (?,?,?,?,'护理次卡商品','CARD',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                order, "P-" + order, goods, skuNo, qty, 50_000L * qty);
    }

    /** 这一单发出去、还在手上的卡 */
    private long held(String order) {
        return count("SELECT COUNT(*) FROM ent_instance WHERE status='ACTIVE' AND grant_no IN "
                + "(SELECT grant_no FROM ent_grant WHERE source_no=?)", order);
    }

    private long count(String sql, Object arg) {
        return member.queryForObject(sql, Long.class, arg);
    }

    private MockHttpServletRequestBuilder toggle(String goodsNo) {
        return post("/biz/goods/" + goodsNo + "/toggle").contentType(MediaType.APPLICATION_JSON)
                .content("{\"onSale\":true}");
    }

    private MockHttpServletRequestBuilder retry(String issueNo) {
        return post("/biz/times-card/issue-failure/retry").contentType(MediaType.APPLICATION_JSON)
                .content("{\"issueNo\":\"" + issueNo + "\"}");
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        JsonNode body = send(request);
        assertThat(body.path("code").asInt()).as(body.toString()).isZero();
        return body.path("data");
    }

    private int code(MockHttpServletRequestBuilder request) throws Exception {
        return send(request).path("code").asInt();
    }

    private JsonNode send(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request.header("Authorization", "Bearer " + token).header("X-Store-No", store))
                .andReturn().getResponse().getContentAsString());
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
