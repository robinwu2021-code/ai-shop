package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.pay.client.PayCatalogInternalApi.CatalogChannel;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.report.ReportContracts.DayEvidence;
import ai.neargo.shop.spi.report.ReportContracts.Partition;
import ai.neargo.shop.spi.report.ReportContracts.Scope;
import ai.neargo.shop.spi.report.ReportContracts.SourceQuery;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Method;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.support.FakeNearPay;
import ai.neargo.shop.support.FakeNearPayCatalog;
import ai.neargo.shop.trade.port.IndustryReportFactsPortAdapter;
import ai.neargo.shop.trade.service.PricingFeeRuleService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 餐饮两条整链（先付、后付）共用的开店与各步动作，接真零售与真库存服务。
 * 只有支付服务由假的顶替：渠道收到钱、原路退成。
 */
@Import(FoodNativeHost.class)
@TestPropertySource(
        properties = {
            "shop.seed.enabled=true", "shop.merchant.default-market=TW",
            "shop.food.menu-publication-enabled=true",
            "shop.food.recipe-publication-enabled=true",
            "shop.food.station-publication-enabled=true",
            "shop.food.business-close.enabled=true",
            "shop.inventory.stock-authority=INVENTORY",
            "shop.services.internal-token=food-native-only",
            "shop.outbox.sources.platform.mode=UNIFIED"
        })
abstract class FoodPayFlowNativeSupport extends FoodEmbeddedStartupIT {
    static final String STORE = FoodNonPaymentNativeHttpIT.STORE;
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    static FoodChannelVerticalMenuFixture.Menu menu;

    @LocalServerPort int port;
    @Autowired PricingFeeRuleService fees;
    @Autowired ObjectMapper json;
    @Autowired TokenStore tokens;
    @MockitoSpyBean FakeNearPay nearPay;
    @Autowired StoreOrderSettlementService settlements;
    @MockitoSpyBean FakeNearPayCatalog channels;
    @MockitoSpyBean CollectionRefundPort refunds;

    FoodNonPaymentNativeHttpIT host;
    String staff;
    /** 哪一行排在哪个道次；没写的随单走 */
    final Map<String, String> courses = new HashMap<>();

    @DynamicPropertySource
    static void inventoryService(DynamicPropertyRegistry registry) {
        menu = null;
        FoodInventoryService.bind(registry);
        if (FoodSplitDatabases.requested()) FoodSplitDatabases.bind(registry);
    }

    @Override JdbcTemplate fixtureTemplate(JdbcTemplate main) {
        return FoodSplitDatabases.requested() ? FoodSplitDatabases.fixture(main) : super.fixtureTemplate(main);
    }

    @Test
    @Override
    void nativeMigrationsAndRealHostStartTogether() throws ReflectiveOperationException {
        if (FoodSplitDatabases.requested()) FoodSplitDatabases.verify(context);
        else super.nativeMigrationsAndRealHostStartTogether();
    }

    /** 三库下，每条走完都带着留下的数据把必启任务跑一遍 */
    @AfterEach
    void requiredJobsSucceedWhenSplit() {
        if (FoodSplitDatabases.requested() && !FoodSplitDatabases.site())
            assertThat(FoodSplitDatabases.runRequiredJobs(context)).isEmpty();
    }

    /** 门店的收款方案：PREPAY 或 POSTPAY */
    abstract String payPolicy();

    /** 台币只收整元，菜价也用整元 */
    long dishPriceMinor() { return 5000; }

    /** 餐牌另设的价（分）；空 = 餐牌没设，用商品价 */
    Long menuPriceMinor() { return null; }

    /** 这家店的菜按什么扣库存：RECIPE_MATERIAL 开工扣原料，FINISHED_SKU 上菜出成品 */
    String stockKind() { return "RECIPE_MATERIAL"; }

    /** 开店：收款方案、收款号、菜单与工位；先付店另由平台打开先付堂食 */
    @BeforeEach
    void openStore() throws Exception {
        var fixture = new FoodChannelVerticalMenuFixture(context, sql, json, port);
        host = fixture.original;
        staff = fixture.token;
        // 共用的假通道目录把台湾通道都标成不可付；这里当作 LINE Pay 已开通
        var linePay = new CatalogChannel("LINEPAY", "LINE Pay", "TW", "ONLINE", "ENABLED", true, true, 5,
                List.of("TWD"), List.of("LINE_PAY"), List.of());
        doReturn(List.of(linePay)).when(channels).channels("TW");
        doReturn(linePay).when(channels).channel("LINEPAY");
        // 行业单先登记一笔再发起；真支付方两步是同一笔，假的每次都另开一笔
        doAnswer(call -> {
            SettlePort.PaymentOpen request = call.getArgument(0);
            String opened = nearPay.outTradeNo(request.orderNo()).orElseThrow();
            return new SettlePort.PayInitResult(true, opened, request.payChannel(), Map.of("prepayId", opened), null);
        }).when(nearPay).initiate(any());
        // 当面收款的退款也要支付服务，这里当作它当场退成；同一笔请求回同一个单号，不同请求单号不同
        doAnswer(call -> new CollectionRefundPort.Result(
                "PR-" + Integer.toHexString(Arrays.hashCode(call.getArguments())), "SUCCEEDED",
                System.currentTimeMillis())).when(refunds).refund(any(), any(), any(), anyLong(), any(), any());
        if (menu != null) return;
        host.post("/biz/x/food/store-policy/create", Map.of("timezone", "UTC", "cutoverMinute", 240,
                "effectiveFrom", Instant.now().minus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS).toString(),
                "payPolicy", payPolicy(), "capabilities", List.of(), "version", 0), staff, host.key());
        // 先付要求门店已经开通收款；一种都没有时零售不收这张单
        sql.update("INSERT INTO mch_payment_merchant(entity_no,pay_merchant_no,pay_channel,sub_mchid,apply_status,"
                + "pay_methods,store_no,created_at,updated_at) VALUES('M0001','PM-NATIVE','LINEPAY','SUB-NATIVE',"
                + "'ACTIVE','[\"LINE_PAY\"]','',UTC_TIMESTAMP(),UTC_TIMESTAMP())");
        sql.update("UPDATE mch_store SET pay_merchant_no='PM-NATIVE' WHERE store_no=?", STORE);
        if ("PREPAY".equals(payPolicy())) openPrepayDineIn();
        fixture.contexts = List.of(Map.of("orderSource", "POS", "fulfillment", "DINE_IN"),
                Map.of("orderSource", "WAITER", "fulfillment", "DINE_IN"),
                Map.of("orderSource", "QR", "fulfillment", "DINE_IN"),
                Map.of("orderSource", "POS", "fulfillment", "PICKUP"),
                Map.of("orderSource", "H5", "fulfillment", "PICKUP"));
        fixture.fulfillments = "[\"STORE_PICKUP\",\"DINE_IN\"]";
        sql.update("UPDATE prd_sku SET price=? WHERE sku_no='SK0001'", dishPriceMinor());
        fixture.menuPriceMinor = menuPriceMinor();
        menu = fixture.publish(null, stockKind());
        host.awaitCapabilityWindow();
    }

    private void openPrepayDineIn() throws Exception {
        String ops = tokens.issue(TokenStore.SessionData.of(
                LoginUser.operator("NATIVE-OPS", "native ops", List.of("SUPER_ADMIN"), List.of("*"))));
        var scope = Map.of("entityNo", "M0001", "storeNo", STORE);
        var before = host.post("/ops/x/food/store-capability/get", scope, ops, host.key());
        assertThat(before.path("prepayDineIn").asBoolean()).isFalse();
        var opened = host.post("/ops/x/food/store-capability/update", Map.of("entityNo", "M0001", "storeNo", STORE,
                "prepayDineIn", true, "prepayDiningMinutes", 90, "postpayDeferRetailOrder", false,
                "version", before.path("version").asLong()), ops, host.key());
        assertThat(opened.path("prepayDineIn").asBoolean()).isTrue();
    }

    /** 直接改交易库结构用的；三库分开跑时是交易库自己的连接 */
    JdbcTemplate tradeSql() {
        return FoodSplitDatabases.requested() ? new JdbcTemplate(FoodSplitDatabases.source("_trd")) : sql;
    }

    /** 平台开关「后付不建零售订单」；只在测试库里打开 */
    void deferRetailOrder(boolean on) throws Exception {
        String ops = tokens.issue(TokenStore.SessionData.of(
                LoginUser.operator("NATIVE-OPS", "native ops", List.of("SUPER_ADMIN"), List.of("*"))));
        var before = host.post("/ops/x/food/store-capability/get", Map.of("entityNo", "M0001", "storeNo", STORE),
                ops, host.key());
        var after = host.post("/ops/x/food/store-capability/update", Map.of("entityNo", "M0001", "storeNo", STORE,
                "prepayDineIn", before.path("prepayDineIn").asBoolean(),
                "prepayDiningMinutes", before.path("prepayDiningMinutes").asInt(), "postpayDeferRetailOrder", on,
                "version", before.path("version").asLong()), ops, host.key());
        assertThat(after.path("postpayDeferRetailOrder").asBoolean()).isEqualTo(on);
    }

    /** 本机库由旧迁移链建，多两条正式交易库没有的顾客约束，会拒绝桌单的门店订单；去掉，与正式库一致 */
    void dropLegacyPartyChecks() {
        for (var extra : Map.of("ord_pay_group", "ck_counter_order_party",
                "ord_store_order", "ck_counter_sub_party").entrySet())
            if (tradeSql().queryForObject("SELECT COUNT(*) FROM information_schema.check_constraints"
                    + " WHERE constraint_schema=DATABASE() AND constraint_name=?", Long.class, extra.getValue()) == 1)
                tradeSql().execute("ALTER TABLE " + extra.getKey() + " DROP CHECK " + extra.getValue());
    }

    /** 没有会员号的单：交易库的约束要先放行，用的就是上线要执行的那份脚本 */
    void allowWalkInOrders() {
        var script = new FileSystemResource("../../deploy/ume/v2-166-release/53-trade-food-party-intent.sql");
        assertThat(script.exists()).isTrue();
        tradeSql().execute((ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection, script);
            return null;
        });
    }

    /** @param no 商家员工号 */
    record Colleague(String no, String token) { }

    /** 店员：在这些店各给一个角色，直接发登录凭证 */
    Colleague colleague(String role, String... stores) throws Exception {
        String no = host.post("/biz/staff", Map.of("loginPhone", "138" + String.format("%08d",
                System.nanoTime() % 100_000_000), "displayName", "native " + role), staff, host.key())
                .path("mchAccountNo").asString();
        for (String store : stores)
            host.post("/biz/staff/store", Map.of("mchAccountNo", no, "storeNo", store, "role", role, "granted", true),
                    staff, host.key());
        return new Colleague(no, tokens.issue(TokenStore.SessionData.of(new LoginUser(Realm.MERCHANT, SubjectKind.MCH,
                no, "native colleague", List.of(), List.of(), "MAIN", null))));
    }

    /** 自定义角色，回角色码 */
    String role(String... perms) throws Exception {
        return host.post("/biz/roles", Map.of("name", "NC_" + host.key().substring(0, 6), "perms", List.of(perms)),
                staff, host.key()).path("roleCode").asString();
    }

    record Buyer(String userNo, String token) {}

    Buyer buyer() throws Exception {
        String token = host.post("/mp/user/login", Map.of("grantType", "WECHAT_MP",
                "principal", "prepay-" + UUID.randomUUID(), "agreed", true), null, host.key())
                .path("token").asString();
        return new Buyer(host.ok("GET", "/mp/user/profile", null, token).path("userNo").asString(), token);
    }

    /** 店员点两份送单：{@code cart} 是建车参数，{@code place} 是下单时另带的参数 */
    JsonNode staffPlace(Map<String, Object> cart, Map<String, Object> place) throws Exception {
        return submit(staffCart(cart), place);
    }

    /** 店员建车、点两份，先不送 */
    String staffCart(Map<String, Object> cart) throws Exception {
        var opened = new HashMap<String, Object>(Map.of("storeNo", STORE, "orderSource", "POS",
                "fulfillment", "DINE_IN"));
        opened.putAll(cart);
        var created = host.post("/biz/x/food/cart/create", opened, staff, host.key()).path("cart");
        String cartNo = created.path("cartNo").asString();
        long version = created.path("version").asLong();
        for (String ref : List.of("A", "B"))
            version = host.post("/biz/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sourceLineRef", ref,
                    "version", version, "line", line(ref)), staff, host.key()).path("version").asLong();
        return cartNo;
    }

    /** 按车现在的版本报价、送单；被拒过的车可以再送 */
    JsonNode submit(String cartNo, Map<String, Object> place) throws Exception {
        return host.post("/biz/x/food/batch/place", quoted(cartNo, place), staff, host.key());
    }

    /** 报价，回送单要的内容 */
    Map<String, Object> quoted(String cartNo, Map<String, Object> place) throws Exception {
        return quoted(cartNo, place, Map.of());
    }

    /** 同上，报价带上选的优惠 */
    Map<String, Object> quoted(String cartNo, Map<String, Object> place, Map<String, Object> pick) throws Exception {
        long version = sql.queryForObject("SELECT version FROM " + ind("fnb_check_cart") + " WHERE cart_no=?",
                Long.class, cartNo);
        clearOfQuoteCutoff();
        var asked = new HashMap<String, Object>(Map.of("cartNo", cartNo, "version", version));
        asked.putAll(pick);
        var quote = host.post("/biz/x/food/stores/" + STORE + "/quotes", asked, staff, host.key());
        var body = new HashMap<String, Object>(Map.of("storeNo", STORE, "cartNo", cartNo, "version", version,
                "quoteNo", quote.path("quoteNo").asString(),
                "confirmationDigest", quote.path("confirmationDigest").asString(), "payMode", payPolicy()));
        body.putAll(place);
        return body;
    }

    /**
     * 报价跟着零售的计价凭证到期，凭证按整 5 分钟一格发：快到点时拿的报价只剩几秒，下单会回 10409。
     * 这里测的是下单整链，不是报价过期，所以剩不到 20 秒就等到下一格再报价。
     */
    private static void clearOfQuoteCutoff() throws InterruptedException {
        long left = 300 - Math.floorMod(Instant.now().getEpochSecond(), 300);
        if (left < 20) Thread.sleep((left + 1) * 1000);
    }

    /** 店员出桌码，顾客扫码开会话 */
    JsonNode scan(JsonNode table, Buyer buyer) throws Exception {
        String tableNo = table.path("tableNo").asString();
        String scanned = host.post("/biz/x/food/table-token/rotate", Map.of("tableNo", tableNo,
                "expiresAt", Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS).toString(),
                "version", sql.queryForObject("SELECT version FROM " + ind("fnb_table") + " WHERE table_no=?",
                        Long.class, tableNo)),
                staff, host.key()).path("token").asString();
        return mp("/mp/x/food/session/start", Map.of("tableToken", scanned), buyer, null);
    }

    record CustomerOrder(JsonNode placed, String digest, Buyer buyer) {}

    /** 顾客扫桌码、看菜单、点两份、报价、下先付单 */
    CustomerOrder customerPlace() throws Exception {
        var buyer = buyer();
        return customerPlace(scan(host.table(staff), buyer), buyer);
    }

    /** 同上，用已经扫开的会话；店员放进帐单的会话要带 {@code checkNo} */
    CustomerOrder customerPlace(JsonNode session, Buyer buyer) throws Exception {
        assertThat(guestMenus(session.path("sessionNo").asString(), session.path("accessToken").asString(), buyer))
                .as("登录了的顾客也看得到菜单").containsExactly(menu.number());
        return customerPlace(session, buyer, List.of(line("A"), line("B")));
    }

    /** 同上，点这几行 */
    CustomerOrder customerPlace(JsonNode session, Buyer buyer, List<Map<String, Object>> lines) throws Exception {
        String sessionNo = session.path("sessionNo").asString();
        String access = session.path("accessToken").asString();
        var opened = new HashMap<String, Object>(Map.of("storeNo", STORE, "sessionNo", sessionNo,
                "fulfillment", "DINE_IN"));
        if (session.hasNonNull("checkNo")) opened.put("checkNo", session.path("checkNo").asString());
        var cart = mp("/mp/x/food/cart/create", opened, buyer, access).path("cart");
        String cartNo = cart.path("cartNo").asString();
        long version = cart.path("version").asLong();
        for (var line : lines)
            version = mp("/mp/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sessionNo", sessionNo,
                    "sourceLineRef", line.get("sourceLineRef"), "version", version, "line", line), buyer, access)
                    .path("version").asLong();
        clearOfQuoteCutoff();
        var quote = mp("/mp/x/food/stores/" + STORE + "/quotes?sessionNo=" + sessionNo,
                Map.of("cartNo", cartNo, "version", version), buyer, access);
        var placed = mp("/mp/x/food/batch/place", Map.of("storeNo", STORE, "sessionNo", sessionNo,
                "cartNo", cartNo, "version", version, "quoteNo", quote.path("quoteNo").asString(),
                "confirmationDigest", quote.path("confirmationDigest").asString(), "payMode", payPolicy()),
                buyer, access);
        return new CustomerOrder(placed, quote.path("confirmationDigest").asString(), buyer);
    }

    /** 登录顾客自己下外带先付单，不扫桌码 */
    CustomerOrder customerPickup() throws Exception {
        return customerPickup(buyer(), List.of(line("A"), line("B")));
    }

    CustomerOrder customerPickup(Buyer buyer, List<Map<String, Object>> lines) throws Exception {
        var cart = mp("/mp/x/food/cart/create", Map.of("storeNo", STORE, "fulfillment", "PICKUP"), buyer, null)
                .path("cart");
        String cartNo = cart.path("cartNo").asString();
        long version = cart.path("version").asLong();
        for (var line : lines)
            version = mp("/mp/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sourceLineRef",
                    line.get("sourceLineRef"), "version", version, "line", line), buyer, null)
                    .path("version").asLong();
        clearOfQuoteCutoff();
        var quote = mp("/mp/x/food/stores/" + STORE + "/quotes", Map.of("cartNo", cartNo, "version", version),
                buyer, null);
        String digest = quote.path("confirmationDigest").asString();
        var placed = mp("/mp/x/food/batch/place", Map.of("storeNo", STORE, "cartNo", cartNo, "version", version,
                "quoteNo", quote.path("quoteNo").asString(), "confirmationDigest", digest, "payMode", "PREPAY"),
                buyer, null);
        return new CustomerOrder(placed, digest, buyer);
    }

    /** 顾客开结帐单 */
    JsonNode settle(CustomerOrder order) throws Exception {
        return mp("/mp/x/food/batches/" + order.placed().path("batchNo").asString() + "/settlements",
                Map.of("confirmationDigest", order.digest()), order.buyer(), null);
    }

    /** 顾客点付款 */
    JsonNode pay(JsonNode settlement, Buyer buyer) throws Exception {
        return pay(settlement, buyer, host.key());
    }

    /** 同一次付款重试用同一个幂等键 */
    JsonNode pay(JsonNode settlement, Buyer buyer, String key) throws Exception {
        return mp("/mp/x/food/settlements/" + settlement.path("settlementNo").asString() + ":pay",
                Map.of("version", settlement.path("version").asLong(),
                        "confirmationDigest", settlement.path("confirmationDigest").asString(),
                        "payChannel", "LINEPAY"), buyer, null, key);
    }

    /** 批准退菜即退款，只退这一道的钱 */
    void refundOneDish(String batch, String storeOrder, long paid) throws Exception {
        var result = returnOneDish(batch);
        assertThat(result.path("refund").path("status").asString()).as(result.toString()).isEqualTo("SUCCEEDED");
        assertThat(result.path("refund").path("amountMinor").asLong()).as("台币只退整元")
                .isEqualTo(paid / 2 / 100 * 100);
        assertThat(result.path("refund").path("storeOrderNo").asString()).isEqualTo(storeOrder);
    }

    /** 取过的再拿同一个码来，不能再取一次 */
    void takenOnlyOnce(String batch, String storeOrder, String code) throws Exception {
        var again = host.request("POST", "/biz/x/food/batch/verify-pickup", Map.of("batchNo", batch,
                "expectedVersion", sql.queryForObject("SELECT version FROM ord_store_order WHERE store_order_no=?",
                        Long.class, storeOrder), "verifyCode", code), staff, host.key());
        assertThat(again.path("code").asInt()).as(again.toString()).isNotZero();
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("COMPLETED");
    }

    /** 这张单只入过一笔收款；同一笔再送来不会重复入帐 */
    void collectedOnce(String storeOrder, long amount) {
        String rows = "SELECT pay_order_no FROM ord_payment WHERE store_order_no=? AND purpose='PAY' AND deleted=0";
        var paid = sql.queryForList(rows + " AND amount_minor=?", String.class, storeOrder, amount);
        assertThat(paid).hasSize(1);
        assertThat(settlements.attachCollection(new PaidCollection(
                paid.getFirst(), STORE, storeOrder, "TWD", amount, "LINEPAY"))).as("同一笔不再入帐").isFalse();
        assertThat(sql.queryForList(rows, String.class, storeOrder)).isEqualTo(paid);
    }

    /** 店员当面收了一笔 */
    void collect(String storeOrder, long amount) {
        String payment = "PO" + host.key().replace("-", "").substring(0, 16);
        assertThat(settlements.attachCollection(new PaidCollection(
                payment, STORE, storeOrder, "TWD", amount, "LINEPAY"))).isTrue();
    }

    /** 店员收到的「新訂單」提醒写了什么：每位店员一条，正文都一样 */
    java.util.List<String> newOrderNotices(String storeOrder) {
        return sql.queryForList("SELECT DISTINCT body FROM notify_message WHERE title='新訂單' AND link LIKE ?",
                String.class, "%orderNo=" + storeOrder + "&%");
    }

    record Notice(String text, String status) {}

    /** 给店员的提醒：通用收件箱开着时在 rt_inbox（通知号按来源取哈希），没开在餐饮自己的待播表；两边合起来只有一条 */
    Notice notice(String source) {
        var found = new ArrayList<>(sql.query("SELECT payload,status FROM rt_inbox WHERE notice_id LIKE ?",
                (row, n) -> new Notice(json.readTree(row.getString(1)).path("text").asString(), row.getString(2)),
                "FN:" + FoodCommandFingerprint.hash(source).substring(0, 32) + ":%"));
        found.addAll(sql.query("SELECT text,status FROM " + ind("fnb_notice_delivery") + " WHERE source_event_no=?",
                (row, n) -> new Notice(row.getString(1), row.getString(2)), source));
        // 订单异常默认提醒服务员与收银各一条，内容与状态都一样
        assertThat(new HashSet<>(found)).as(source).hasSize(1);
        return found.getFirst();
    }

    String await(String expected, String query, Object... args) throws InterruptedException {
        String actual = null;
        for (int i = 0; i < 50 && !expected.equals(actual); i++) {
            Thread.sleep(100);
            actual = sql.queryForObject(query, String.class, args);
        }
        return actual;
    }

    Map<String, Object> line(String ref) {
        String item = sql.queryForObject("SELECT i.catalog_item_no FROM prd_catalog_item i JOIN prd_store_category c"
                + " ON i.category_no=c.category_no WHERE c.catalog_no=?", String.class, menu.number());
        String goods = sql.queryForObject("SELECT goods_no FROM prd_sku WHERE sku_no=? AND market='TW'",
                String.class, menu.skuNo());
        var line = new HashMap<String, Object>(Map.ofEntries(Map.entry("sourceLineRef", ref), Map.entry("menuNo", menu.number()),
                Map.entry("menuItemNo", item), Map.entry("menuRevisionNo", menu.revision()),
                Map.entry("goodsNo", goods), Map.entry("skuNo", menu.skuNo()), Map.entry("qty", 1),
                Map.entry("selections", List.of()), Map.entry("bundleChoices", List.of())));
        if (courses.containsKey(ref)) line.put("courseNo", courses.get(ref));
        return line;
    }

    /** 零售付清后餐饮当场受理，再下达厨房 */
    void acceptPaid(String batch, String storeOrder) throws Exception {
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("WAIT_FULFILL");
        // 门店订单已付不落发件箱：提交后由后台线程当场通知餐饮，不用投递，等它一下
        assertThat(await("ACCEPTED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                .isEqualTo("ACCEPTED");
        String root = sql.queryForObject("SELECT pay_group_no FROM ord_store_order WHERE store_order_no=?",
                String.class, storeOrder);
        host.deliver(event(root, "INV_MIRROR_ALLOCATE"), "inventory-lifecycle-svc");
        assertThat(FoodInventoryService.get().sql().queryForObject(
                "SELECT status FROM inv_demand_plan WHERE external_ref=?", String.class, root))
                .as("付清后原料占用转为已分配，不会到期退回").isEqualTo("ALLOCATED");
        toKitchen(batch);
    }

    void toKitchen(String batch) throws Exception {
        host.deliver(event(batch, "DINING_ORDER_ACCEPTED"), FoodOutboxRouting.KITCHEN_ACCEPTED_HANDLER);
        assertThat(dishesInKitchen(batch)).as("两道菜都进了厨房").isEqualTo(2);
    }

    /** 做一道，核对开工按配方扣了原料；先付、后付都一样 */
    void cookFirstLine(String batch) throws Exception {
        cook(foodLines(batch).getFirst(), batch);
    }

    void cook(String dish, String batch) throws Exception {
        String task = sql.queryForObject("SELECT MIN(t.task_no) FROM " + ind("fnb_kitchen_task") + " t JOIN "
                + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no JOIN " + ind("fnb_order_line") + " l"
                + " ON l.food_line_no=t.food_line_no WHERE k.batch_no=? AND k.kind='MAKE'"
                + " AND t.task_role='MAKE' AND l.food_line_no=?",
                String.class, batch, dish);
        var stock = FoodInventoryService.get().sql();
        String onHand = "SELECT SUM(on_hand) FROM inv_stock_balance";
        var before = stock.queryForObject(onHand, BigDecimal.class);
        for (String step : List.of("start", "ready"))
            host.post("/biz/x/food/tasks/" + task + ":" + step, Map.of("version", host.taskVersion(task), "qty", 1,
                    "reason", "native " + step), staff, host.key());
        assertThat(stock.queryForObject(onHand, BigDecimal.class))
                .isEqualByComparingTo(before.subtract(BigDecimal.ONE));
    }

    /** 外带：两道都做好、打包核对、交到柜台 */
    void packAndHandOver(String batch) throws Exception {
        var dishes = foodLines(batch);
        for (String dish : dishes) cook(dish, batch);
        for (String task : sql.queryForList("SELECT t.task_no FROM " + ind("fnb_kitchen_task") + " t JOIN "
                + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no WHERE k.batch_no=? AND k.kind='MAKE'"
                + " AND t.task_role='PACK'", String.class, batch))
            for (String step : List.of("start", "ready"))
                host.post("/biz/x/food/tasks/" + task + ":" + step, Map.of("version", host.taskVersion(task), "qty", 1,
                        "reason", "native pack"), staff, host.key());
        var lines = dishes.stream().map(dish -> Map.of("foodLineNo", dish, "qty", 1)).toList();
        host.post("/biz/x/food/batch/confirm-packing", Map.of("batchNo", batch, "lines", lines, "reason", "native pack"),
                staff, host.key());
        host.post("/biz/x/food/batch/handover", Map.of("batchNo", batch, "kind", "PICKUP", "lines", lines,
                "reason", "native pickup"), staff, host.key());
    }

    /** 外带退掉几道之后：剩下的做好、打包、交到柜台 */
    void packAndHandOver(String batch, List<String> dishes) throws Exception {
        for (String role : List.of("MAKE", "PACK"))
            for (String dish : dishes)
                for (String task : sql.queryForList("SELECT task_no FROM " + ind("fnb_kitchen_task")
                        + " WHERE food_line_no=? AND task_role=?", String.class, dish, role)) {
                    act(task, "start");
                    act(task, "ready");
                }
        var lines = dishes.stream().map(dish -> Map.of("foodLineNo", dish, "qty", 1)).toList();
        host.post("/biz/x/food/batch/confirm-packing", Map.of("batchNo", batch, "lines", lines, "reason", "native pack"),
                staff, host.key());
        host.post("/biz/x/food/batch/handover", Map.of("batchNo", batch, "kind", "PICKUP", "lines", lines,
                "reason", "native pickup"), staff, host.key());
    }

    /** 顾客报取餐码，店员核对；返回整个应答 */
    JsonNode takeAway(String batch, String storeOrder) throws Exception {
        String code = host.ok("GET", "/biz/order/" + storeOrder, null, staff).path("verifyCode").asString();
        return host.request("POST", "/biz/x/food/batch/verify-pickup", Map.of("batchNo", batch, "expectedVersion",
                sql.queryForObject("SELECT version FROM ord_store_order WHERE store_order_no=?", Long.class, storeOrder),
                "verifyCode", code), staff, host.key());
    }

    /** 退菜要厨房处理时厨房怎么选：KEEP 照做，CANCEL 停做 */
    String kitchenDecision() { return "KEEP"; }

    /** 退还没做的那道：店员申请、批准；重放不再退一次 */
    JsonNode returnOneDish(String batch) throws Exception {
        return returnDish(batch, foodLines(batch).getLast());
    }

    JsonNode returnDish(String batch, String line) throws Exception {
        var dishes = host.post("/biz/x/food/batch/get", Map.of("batchNo", batch), staff, host.key()).path("items");
        assertThat(dishes.valueStream().map(dish -> dish.path("foodLineNo").asString()).toList())
                .as("店员从批次详情取得菜品行号").isEqualTo(foodLines(batch)).contains(line);
        assertThat(dishes.valueStream().map(dish -> dish.path("kitchenStatus").asString()).toList())
                .as("开了工的那道与没做的看得出来；内用不打包，做好就是 READY")
                .doesNotContain("NOT_SENT", "").first().isIn("MAKING", "READY");
        return returnLine(batch, line, kitchenDecision());
    }

    /** 店员申请、批准退这一道，不管进没进厨房；厨房还没定的按 disposition 处理（KEEP 照做，CANCEL 不做了） */
    JsonNode returnLine(String batch, String line, String disposition) throws Exception {
        var applied = host.post("/biz/x/food/batches/" + batch + "/business-returns", Map.of(
                "batchVersion", batchVersion(batch), "lines", List.of(Map.of("foodLineNo", line, "qty", 1)),
                "reason", "native return"), staff, host.key());
        String number = applied.path("returnNo").asString();
        var approval = Map.of("returnNo", number, "version", applied.path("version").asLong(), "reason", "native approve");
        String key = host.key();
        String approve = "/biz/x/food/return/approve";
        var result = host.post(approve, approval, staff, key);
        if (result.path("pending").asBoolean()) {
            var kitchen = host.ok("GET", "/biz/x/food/return/kitchen?returnNo=" + number, null, staff);
            var decisions = new ArrayList<Map<String, String>>();
            for (var item : kitchen.path("items"))
                decisions.add(Map.of("returnItemNo", item.path("returnItemNo").asString(), "disposition", disposition));
            host.post("/biz/x/food/returns/" + number + "/kitchen", Map.of("version",
                    kitchen.path("version").asLong(), "decisions", decisions, "reason", "native stop"),
                    staff, host.key());
            result = host.post(approve, approval, staff, key);
        }
        assertThat(host.post(approve, approval, staff, key)).as("重放不再退一次").isEqualTo(result);
        return result;
    }

    /** 订单页把整单退完：没做的那道停掉，做好的那道还没上，异常留着、提醒店员 */
    JsonNode refundWholeWhileOneDishIsCooking(String batch, String storeOrder, long amount) throws Exception {
        host.post("/biz/store-orders/refunds", Map.of("storeOrderNo", storeOrder, "amountMinor", amount,
                "reason", "native whole", "requestKey", host.key()), staff, host.key());
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("REFUNDED");
        String event = event(storeOrder, "STORE_ORDER_REFUNDED");
        host.deliver(event, "food-direct-refund");
        assertThat(sql.update("UPDATE sys_outbox_delivery SET status='PENDING',completed_at=NULL WHERE event_no=?"
                + " AND handler_id='food-direct-refund'", event)).as("同一条消息再送一次").isOne();
        host.deliver(event, "food-direct-refund");
        assertThat(sql.queryForList("SELECT CAST(t.void_qty AS SIGNED) FROM " + ind("fnb_kitchen_task") + " t JOIN "
                + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no WHERE k.batch_no=? AND t.task_role='MAKE'",
                Long.class, batch)).as("只停没做的那道").containsExactlyInAnyOrder(0L, 1L);

        var row = refundedOrder(storeOrder, "OPEN");
        assertThat(row.path("fullyRefunded").asBoolean()).as(row.toString()).isTrue();
        assertThat(row.path("unfinished")).hasSize(1);
        var cooking = row.path("unfinished").path(0);
        assertThat(cooking.path("batchNo").asString()).isEqualTo(batch);
        assertThat(cooking.path("foodLineNo").asString()).isEqualTo(foodLines(batch).getFirst());
        assertThat(cooking.path("title").asString()).isNotBlank();
        assertThat(cooking.path("qty").decimalValue()).isEqualByComparingTo("1");
        assertThat(cooking.path("startedQty").decimalValue()).isEqualByComparingTo("1");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_outbox WHERE aggregate_id=?"
                + " AND event_type='FOOD_ORDER_EXCEPTION'", Long.class, row.path("exceptionNo").asString()))
                .as("只提醒一次").isOne();
        recoverTransactions();
        assertThat(refundedOrder(storeOrder, "OPEN")).as("还没上完，不自己了结").isNotNull();
        return cooking;
    }

    /** 店员按列表给的编号与版本，把在做的那份报损 */
    void disposeOf(JsonNode cooking) throws Exception {
        host.post("/biz/x/food/tasks/" + cooking.path("taskNo").asString() + ":loss", Map.of("version",
                cooking.path("version").asLong(), "qty", cooking.path("qty").decimalValue(), "reason", "native loss"),
                staff, host.key());
    }

    void refundedOrderEndsByItself(String storeOrder) throws Exception {
        recoverTransactions();
        assertThat(refundedOrder(storeOrder, "OPEN")).isNull();
        assertThat(refundedOrder(storeOrder, "HANDLED").path("resolution").asString()).isEqualTo("AUTO");
        assertThat(sql.queryForObject("SELECT SUM(amount_minor) FROM ord_payment WHERE store_order_no=? AND deleted=0",
                Long.class, storeOrder)).as("收多少退多少，没有多退").isZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_order_exception")
                + " WHERE kind='SHORTAGE_UNREFUNDED' AND detail_json LIKE ?", Long.class, "%" + storeOrder + "%"))
                .isZero();
    }

    private JsonNode refundedOrder(String storeOrder, String status) throws Exception {
        var numbers = sql.queryForList("SELECT exception_no FROM " + ind("fnb_order_exception")
                + " WHERE kind='REFUNDED_ELSEWHERE' AND detail_json LIKE ?", String.class, "%" + storeOrder + "%");
        return host.post("/biz/x/food/order-exception/list", Map.of("status", status, "size", 100), staff, host.key())
                .path("records").valueStream()
                .filter(row -> numbers.contains(row.path("exceptionNo").asString())).findFirst().orElse(null);
    }

    /** 单库跑时任务没装进应用，直接调它做的事 */
    private void recoverTransactions() {
        context.getBean(OrderExceptionService.class).stopRefunded(200);
    }

    interface Scene { void play() throws Exception; }

    /** 菜设成「不记库存」，而且一件库存都没有；演完库存一件不动，再改回来 */
    void withUntrackedDishAndNoStock(Scene scene) throws Exception {
        var stock = FoodInventoryService.get().sql();
        String goods = sql.queryForObject("SELECT goods_no FROM prd_sku WHERE sku_no=? AND market='TW'",
                String.class, menu.skuNo());
        String mode = sql.queryForObject("SELECT inv_mode FROM prd_goods WHERE goods_no=?", String.class, goods);
        stock.update("UPDATE inv_stock_balance SET on_hand=reserved");
        sql.update("UPDATE prd_goods SET inv_mode='OFF' WHERE goods_no=?", goods);
        String state = "SELECT CONCAT(COALESCE(SUM(on_hand),0),'/',COALESCE(SUM(reserved),0),'/',"
                + "(SELECT COUNT(*) FROM inv_demand_plan)) FROM inv_stock_balance";
        String before = stock.queryForObject(state, String.class);
        try {
            scene.play();
            assertThat(stock.queryForObject(state, String.class)).as("库存、占用都没动").isEqualTo(before);
        } finally {
            sql.update("UPDATE prd_goods SET inv_mode=? WHERE goods_no=?", mode, goods);
            stock.update("UPDATE inv_stock_balance SET on_hand=reserved+30");
        }
    }

    /** 两道都做好、上桌，开工不扣料 */
    void cookAndServeUntracked(String batch) throws Exception {
        for (String dish : foodLines(batch)) {
            String task = sql.queryForObject("SELECT MIN(task_no) FROM " + ind("fnb_kitchen_task")
                    + " WHERE food_line_no=? AND task_role='MAKE'", String.class, dish);
            act(task, "start");
            act(task, "ready");
            serve(batch, new String[] {dish});
        }
    }

    void act(String task, String step) throws Exception {
        host.post("/biz/x/food/tasks/" + task + ":" + step, Map.of("version", host.taskVersion(task), "qty", 1,
                "reason", "native " + step), staff, host.key());
    }

    /** 传菜打包后交给客人，当场回报零售 */
    void serve(String batch, String... dishes) throws Exception {
        var handed = handover(batch, dishes);
        assertThat(handed.path("code").asInt()).as(handed.toString()).isZero();
        assertThat(handed.path("data").path("deliveryPending").asBoolean()).as(handed.toString()).isFalse();
    }

    /** 同 {@link #serve}，回原样的应答：零售没报成时页面会看到错误，交接已经记下 */
    JsonNode handover(String batch, String... dishes) throws Exception {
        for (String dish : dishes)
            for (String task : sql.queryForList("SELECT task_no FROM " + ind("fnb_kitchen_task")
                    + " WHERE food_line_no=? AND task_role='PACK'", String.class, dish)) {
                act(task, "start");
                act(task, "ready");
            }
        return host.request("POST", "/biz/x/food/batch/handover", Map.of("batchNo", batch, "kind", "DINE_IN", "lines",
                Arrays.stream(dishes).map(dish -> Map.of("foodLineNo", dish, "qty", 1)).toList(),
                "reason", "native serve"), staff, host.key());
    }

    /** 把这批的交接时间拨早五分钟：刚交接的不补 */
    void ageHandovers(String batch) {
        String earlier = Instant.now().minusSeconds(300).toString();
        assertThat(sql.update("UPDATE " + ind("fnb_kitchen_event") + " e JOIN " + ind("fnb_kitchen_task")
                + " t ON t.task_no=e.task_no JOIN " + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no"
                + " SET e.created_at=e.created_at-INTERVAL 5 MINUTE,"
                + " e.custody_snapshot=JSON_SET(e.custody_snapshot,'$.recordedAt',?)"
                + " WHERE k.batch_no=? AND e.event_type='CUSTODY_HANDOVER' AND e.custody_snapshot IS NOT NULL",
                earlier, batch)).isPositive();
    }

    /** 已经记下「报到零售了」的交接次数 */
    int reportedHandovers(String batch) {
        return sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_operation_receipt") + " WHERE object_no=?"
                + " AND action='HANDOVER_REPORTED'", Integer.class, batch);
    }

    /** 进销存里所有物料占着的数合计 */
    BigDecimal reserved() {
        return FoodInventoryService.get().sql().queryForObject(
                "SELECT COALESCE(SUM(reserved),0) FROM inv_stock_balance", BigDecimal.class);
    }

    /** 进销存里所有物料的账面数合计 */
    BigDecimal ledgerOnHand() {
        return FoodInventoryService.get().sql().queryForObject("SELECT SUM(on_hand) FROM inv_stock_balance",
                BigDecimal.class);
    }

    /** 厨房把这批剩下的活做完、上桌：放台前不能还有没做完的（退菜时选了继续做的也算） */
    void finishKitchen(String batch) throws Exception {
        for (String role : List.of("MAKE", "PACK"))
            for (String task : sql.queryForList("SELECT t.task_no FROM " + ind("fnb_kitchen_task") + " t JOIN "
                    + ind("fnb_order_line") + " l ON l.food_line_no=t.food_line_no WHERE l.batch_no=? AND t.task_role=?"
                    + " AND t.status NOT IN ('SERVED','VOIDED')", String.class, batch, role)) {
                String status = sql.queryForObject("SELECT status FROM " + ind("fnb_kitchen_task") + " WHERE task_no=?",
                        String.class, task);
                for (String step : "READY".equals(status) ? List.of("serve") : List.of("start", "ready", "serve"))
                    host.post("/biz/x/food/tasks/" + task + ":" + step, Map.of("version", host.taskVersion(task),
                            "qty", 1, "reason", "native " + step), staff, host.key());
            }
    }

    /** 店员申请并批准退这一道，厨房停做、不再上桌 */
    JsonNode stopAndReturn(String batch, String dish) throws Exception {
        return approve(host.post("/biz/x/food/batches/" + batch + "/business-returns", Map.of("batchVersion",
                batchVersion(batch), "lines", List.of(Map.of("foodLineNo", dish, "qty", 1)), "reason",
                "native return"), staff, host.key()));
    }

    /** 批准退菜；要厨房先停做的，停了再批一次 */
    JsonNode approve(JsonNode applied) throws Exception {
        return approveWith(applied, Map.of());
    }

    /** 同上，{@code extra} 是批准时另带的参数（换菜的那辆车） */
    JsonNode approveWith(JsonNode applied, Map<String, Object> extra) throws Exception {
        String number = applied.path("returnNo").asString();
        var approval = new HashMap<>(extra);
        approval.putAll(Map.of("returnNo", number, "version", applied.path("version").asLong(), "reason",
                "native approve"));
        String path = "/biz/x/food/return/approve";
        String key = host.key();
        var result = host.post(path, approval, staff, key);
        if (!result.path("pending").asBoolean()) return result;
        var kitchen = host.ok("GET", "/biz/x/food/return/kitchen?returnNo=" + number, null, staff);
        host.post("/biz/x/food/returns/" + number + "/kitchen", Map.of("version", kitchen.path("version").asLong(),
                "decisions", kitchen.path("items").valueStream().map(item -> Map.of("returnItemNo",
                        item.path("returnItemNo").asString(), "disposition", "CANCEL")).toList(),
                "reason", "native stop"), staff, host.key());
        return host.post(path, approval, staff, key);
    }

    List<String> guestMenus(String sessionNo, String access, Buyer buyer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mp/x/food/catalog?storeNo="
                        + STORE + "&orderSource=QR&fulfillment=DINE_IN&sessionNo=" + sessionNo))
                .timeout(Duration.ofSeconds(45)).header("Authorization", "Bearer " + buyer.token())
                .header("X-Food-Session", access).GET();
        var result = json.readTree(HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString()).body());
        assertThat(result.path("code").asInt()).as(result.toString()).isZero();
        var menus = new ArrayList<String>();
        for (var each : result.path("data").path("menus")) menus.add(each.path("menuNo").asString());
        return menus;
    }

    JsonNode mp(String path, Object body, Buyer buyer, String session) throws Exception {
        return mp(path, body, buyer, session, host.key());
    }

    JsonNode mp(String path, Object body, Buyer buyer, String session, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(45)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + buyer.token()).header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (session != null) request.header("X-Food-Session", session);
        var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", path, response.body()).isEqualTo(200);
        var result = json.readTree(response.body());
        assertThat(result.path("code").asInt()).as("%s %s", path, result).isZero();
        return result.path("data");
    }

    String event(String aggregate, String type) {
        return sql.queryForObject("SELECT event_no FROM sys_outbox WHERE aggregate_id=? AND event_type=?",
                String.class, aggregate, type);
    }

    long dishesInKitchen(String batch) {
        return sql.queryForObject("SELECT COUNT(DISTINCT t.food_line_no) FROM " + ind("fnb_kitchen_task") + " t JOIN "
                + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no WHERE k.batch_no=? AND k.kind='MAKE'",
                Long.class, batch);
    }

    List<String> foodLines(String batch) {
        return sql.queryForList("SELECT food_line_no FROM " + ind("fnb_order_line") + " WHERE batch_no=? ORDER BY id",
                String.class, batch);
    }

    long batchVersion(String batch) {
        return sql.queryForObject("SELECT version FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", Long.class, batch);
    }

    String storeOrderStatus(String storeOrder) {
        return sql.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class,
                storeOrder);
    }

    /** 零售今天收了多少、退了多少（{@code /biz/order/money-summary}） */
    record Retail(long collected, long refunded) {
        Retail since(Retail before) {
            return new Retail(collected - before.collected, refunded - before.refunded);
        }
    }

    Retail retailMoney() throws Exception {
        var today = LocalDate.now(ZoneOffset.UTC);
        for (var total : host.ok("GET", "/biz/order/money-summary?from=" + today.minusDays(1) + "&to="
                + today.plusDays(1), null, staff).path("totals"))
            if ("TWD".equals(total.path("currency").asString()))
                return new Retail(total.path("collectedMinor").asLong(), total.path("refundedMinor").asLong());
        return new Retail(0, 0);
    }

    /** 今天还没结束，签不了：把这几单挪到几天前那个营业日，再开那一天 */
    void moveToEndedDay(LocalDate day, List<String> batches, List<String> checks) throws Exception {
        for (String batch : batches)
            sql.update("UPDATE " + ind("fnb_order_batch") + " SET business_date=? WHERE batch_no=?", day, batch);
        for (String check : checks)
            sql.update("UPDATE " + ind("fnb_check") + " SET business_date=? WHERE check_no=?", day, check);
        assertThat(host.post("/biz/x/food/business-day/open", Map.of("businessDate", day.toString()), staff, host.key())
                .path("status").asString()).isEqualTo("OPEN");
    }

    /** 把一桌收清的时刻挪到那天中午；日结按它决定补收记在哪天 */
    void paidOn(LocalDate day, String check) {
        assertThat(sql.update("UPDATE " + ind("fnb_check") + " SET closed_at=? WHERE check_no=? AND status='CLOSED'",
                day.atTime(12, 0), check)).isEqualTo(1);
    }

    JsonNode previewDay(LocalDate day) throws Exception {
        return host.post("/biz/x/food/business-day/close/preview", Map.of("businessDate", day.toString(), "currency", "TWD"), staff,
                host.key());
    }

    JsonNode signDay(JsonNode preview, boolean acceptUncollected) throws Exception {
        return host.request("POST", "/biz/x/food/business-day/close/confirm", Map.of("closeNo", preview.path("closeNo").asString(),
                "snapshotHash", preview.path("snapshotHash").asString(), "acceptUncollected", acceptUncollected), staff,
                host.key());
    }

    /** 还没处理的：哪一单 → 为什么 */
    static Map<String, String> unresolved(JsonNode close, String list) {
        var result = new HashMap<String, String>();
        for (var issue : close.path("report").path(list))
            result.put(issue.path("sourceRef").asString(), issue.path("reason").asString());
        return result;
    }

    /** 预览、同一个人签：没有没处理的，签完这天就关了；再预览、再签都是同一份 */
    JsonNode closeDay(LocalDate day) throws Exception {
        var preview = previewDay(day);
        assertThat(unresolved(preview, "issues")).as(preview.toString()).isEmpty();
        assertThat(unresolved(preview, "uncollected")).as(preview.toString()).isEmpty();
        var signed = signDay(preview, false);
        assertThat(signed.path("code").asInt()).as(signed.toString()).isZero();
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_business_day") + " WHERE business_date=?",
                String.class, day)).isEqualTo("CLOSED");
        assertThat(signDay(preview, false).path("data")).as("再签一次").isEqualTo(signed.path("data"));
        assertThat(previewDay(day)).as("关了再预览").isEqualTo(signed.path("data"));
        return signed.path("data").path("report");
    }

    /** 零售给经营报表的成交额 */
    long retailTraded(String batch) {
        return retailReported("ORDER_TRANSACTED_AMOUNT", List.of(batch));
    }

    /** 零售给经营报表的一项金额；报表没开时这个来源没有装配，这里单独建一个 */
    long retailReported(String metric, List<String> batches) {
        var roots = batches.stream().map(batch -> sql.queryForObject("SELECT payment_root_no FROM "
                + ind("fnb_core_order_binding") + " WHERE batch_no=?", String.class, batch)).toList();
        var start = Instant.parse("2026-01-01T00:00:00Z");
        var facts = context.getAutowireCapableBeanFactory().createBean(IndustryReportFactsPortAdapter.class)
                .readSnapshot(new SourceQuery(new Partition(new Scope("MAIN", "M0001", STORE),
                        LocalDate.of(2026, 1, 1), 1), new DayEvidence("D1", "P1", 0, "UTC", 0, start,
                        start.plusSeconds(86400)), "ACTOR", roots, 100)).facts();
        return facts.stream().filter(f -> metric.equals(f.metricCode()))
                .mapToLong(f -> f.value().amountMinor()).sum();
    }

    record Seated(String check, String sessionNo, String access, Buyer buyer) { }

    /** 开台、顾客扫码、店员放行 */
    Seated seat() throws Exception {
        var buyer = buyer();
        var table = host.table(staff);
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(table), staff, host.key())
                .path("check").path("checkNo").asString();
        var session = scan(table, buyer);
        String sessionNo = session.path("sessionNo").asString();
        host.post("/biz/x/food/session/authorize", Map.of("checkNo", check, "sessionNo", sessionNo,
                "version", sql.queryForObject("SELECT version FROM " + ind("fnb_guest_session") + " WHERE session_no=?",
                        Long.class, sessionNo)), staff, host.key());
        return new Seated(check, sessionNo, session.path("accessToken").asString(), buyer);
    }

    JsonNode bill(Seated table) throws Exception {
        return mp("/mp/x/food/table/bill/get", Map.of("sessionNo", table.sessionNo()), table.buyer(), table.access());
    }

    void serveAll(String batch) throws Exception {
        if (dishesInKitchen(batch) == 0) toKitchen(batch);
        for (String dish : foodLines(batch)) cook(dish, batch);
        serve(batch, foodLines(batch).toArray(String[]::new));
    }

    void assertClosed(String check) throws Exception {
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check))
                .isEqualTo("CLOSED");
    }

    /** 老板在零售设一条附加费规则、再在餐饮绑上；{@code check} 空 = 全店 */
    void chargeFee(String check, Kind kind, Method method, String unit, long amountMinor, Integer rateBp)
            throws Exception {
        var rule = feeRule(kind, method, unit, amountMinor, rateBp);
        host.post("/biz/x/food/business-operations/foodFeeSource/bind", feeBinding(check, rule, kind, unit), staff,
                host.key());
    }

    PricingFeeFacts.Rule feeRule(Kind kind, Method method, String unit, long amountMinor, Integer rateBp) {
        String rule = "FEE" + host.key().replace("-", "").substring(0, 16);
        return fees.save(new PricingSourceFactsPort.Scope("MAIN", "M0001", STORE), "NATIVE", rule,
                new PricingFeeRuleService.SaveReq(-1, new PricingFeeFacts.Definition(kind, method, unit, "TWD",
                        amountMinor, rateBp, TaxClass.STANDARD), "ACTIVE", "native fee"), host.key());
    }

    static Map<String, Object> feeBinding(String check, PricingFeeFacts.Rule rule, Kind kind, String unit) {
        var request = new HashMap<String, Object>(Map.of("expectedVersion", -1, "ruleNo", rule.ruleNo(),
                "revisionNo", rule.revisionNo(),
                "kind", kind.name(), "unit", unit, "reason", "native fee", "enabled", true));
        if (check != null) request.put("checkNo", check);
        return Map.of("request", request);
    }

    long dishPrice() {
        return sql.queryForObject("SELECT price FROM prd_sku WHERE sku_no=? AND market='TW'", Long.class, menu.skuNo());
    }
}
