package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.service.EntityRegistrationProjection;
import ai.neargo.shop.merchant.service.EntityRegistrationProjection.Approved;
import ai.neargo.shop.merchant.service.EntityRegistrationProjection.Target;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * 新店从注册到第一张单结清，全程走接口、不写库：不设税、不建计价配置、没开收款通道，
 * 平台只发布过一份餐饮模板。
 *
 * <p>消息由投递泵自己送。支付服务不在本机，它的两个回音照应用收到时的入口给：主体核准、收款到帐。
 */
@TestPropertySource(properties = {"shop.auth.token-store=db", "shop.outbox.enabled=true",
    "commerce.enabled=true", "commerce.store-creation.enabled=true", "commerce.access.active-key-id=test",
    "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "shop.capabilities.plan-confirmation=true", "shop.pay.entity-profiles.enabled=true"})
class FoodNewStoreNativeIT extends FoodPayFlowNativeSupport {
    private static final long PRICE = 5000;
    private static final String CATEGORY = "CAT140";
    private static boolean ready;

    @Autowired OtpStore otp;
    @Autowired EntityRegistrationProjection registrations;

    private String ops;
    private String owner;
    private String entity;
    private String store;
    private String goods;
    private String sku;
    private String menuNo;
    private String revision;
    private List<Map<String, String>> routes;

    @Override String payPolicy() {
        return "POSTPAY";
    }

    /** 补齐表结构、发布一份餐饮模板；示范店不用开 */
    @BeforeEach
    @Override void openStore() throws Exception {
        host = new FoodChannelVerticalMenuFixture(context, sql, json, port).original;
        ops = tokens.issue(TokenStore.SessionData.of(
                LoginUser.operator("NATIVE-OPS", "native ops", List.of("SUPER_ADMIN"), List.of("*"))));
        if (ready) return;
        if (FoodSplitDatabases.real()) companyInDictionary();
        else completeStructure();
        publishFoodTemplate();
        ready = true;
    }

    /** 正式结构不带数据；正式库的字典里本来就有「公司」这一行 */
    private void companyInDictionary() {
        sql.update("INSERT INTO sys_dict_item(tenant_no,dict_type,item_code,name,attrs,sort_no,status,source)"
                + " VALUES('MAIN','LEGAL_FORM','ENTERPRISE','企业',"
                + "'{\"legacy_subject\":\"COMPANY\",\"need_license\":true}',30,'ENABLED','OFFICIAL')");
    }

    /** 测试库还缺的结构：散客约束照 53 放宽，端能力表照主库现在的样子建 */
    private void completeStructure() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String design = Files.readString(Path.of("src/test/resources/db/n_base/V1__platform_design.sql"));
        int from = design.indexOf("CREATE TABLE `mch_store_end_grant`");
        sql.execute("DROP TABLE IF EXISTS mch_store_end_grant, mch_store_end_grant_revision");
        sql.execute(design.substring(from, design.indexOf(";", design.indexOf(") COMMENT=", from))));
        for (String script : List.of("V3__mall_end_activation.sql", "V4__store_end_grant_revision.sql"))
            sql.execute((ConnectionCallback<Void>) connection -> {
                ScriptUtils.executeSqlScript(connection,
                        new FileSystemResource("src/main/resources/db/n_base/" + script));
                return null;
            });
    }

    @Test
    void newPostpayStoreServesItsFirstTableUntilItIsPaidAndCleared() throws Exception {
        openNewStore("0912000001", "POSTPAY");
        var table = table();
        String check = post("/biz/x/food/check/open", with(host.openBody(table), Map.of("storeNo", store)))
                .path("check").path("checkNo").asString();
        String batch = place(Map.of("checkNo", check), Map.of(), "POSTPAY").path("batchNo").asString();
        cookAndServe(batch);

        var settlement = post("/biz/x/food/checks/checkout", Map.of("checkNo", check));
        assertThat(settlement.path("dueMinor").asLong()).isEqualTo(2 * PRICE);
        paid(settlement.path("storeOrderNo").asString(), 2 * PRICE);

        eventually("结清关单", () -> "CLOSED".equals(post("/biz/x/food/check/get", Map.of("checkNo", check))
                .path("check").path("status").asString()));
        // 整件商品在库存服务上记的是物料号，上完菜的出库核对也要认得，不能每单留一条失败
        eventually("上完菜的出库核对通过", () -> List.of("SENT").equals(sql.queryForList(
                "SELECT DISTINCT d.status FROM sys_outbox_delivery d JOIN sys_outbox o ON o.event_no=d.event_no"
                        + " JOIN ord_industry_order_source s ON o.payload LIKE CONCAT('%\"',s.sub_order_no,'\"%')"
                        + " WHERE d.handler_id='fulfillment-stock-issue' AND s.store_no=?", String.class, store)));
        builtFromTheTemplate();
    }

    @Test
    void newPrepayStoreCollectsFirstThenCooks() throws Exception {
        openNewStore("0912000002", "PREPAY");
        String tableNo = table().path("tableNo").asString();
        var placed = place(Map.of(), Map.of("tableNo", tableNo), "PREPAY");
        assertThat(placed.path("amountMinor").asLong()).isEqualTo(2 * PRICE);
        String batch = placed.path("batchNo").asString();
        assertThat(tasks(batch)).as("没付款不进厨房").isEmpty();
        paid(placed.path("subOrderNo").asString(), 2 * PRICE);
        cookAndServe(batch);
        builtFromTheTemplate();
    }

    /** 先付店的候位客人：入座时开的空帐单在付款后作废，桌改由先付单占着，不挡清台。 */
    @Test
    void queuedPrepayGuestsLeaveNoEmptyCheckBehind() throws Exception {
        openNewStore("0912000003", "PREPAY");
        var table = table();
        String tableNo = table.path("tableNo").asString();
        String ticket = "/biz/x/food/queue-tickets/"
                + post("/biz/x/food/queue-tickets", Map.of("partySize", 2)).path("ticketNo").asString();
        long called = post(ticket + ":call", Map.of("version", 0)).path("version").asLong();
        String check = post(ticket + ":seat", Map.of("version", called, "check",
                with(host.openBody(table), Map.of("payMode", "PREPAY")))).path("checkNo").asString();

        var placed = place(Map.of(), Map.of("tableNo", tableNo), "PREPAY");
        assertThat(checkStatus(check)).as("还没付款，桌还是他们的").isEqualTo("OPEN");
        paid(placed.path("subOrderNo").asString(), 2 * PRICE);
        eventually("空帐单作废", () -> "VOIDED".equals(checkStatus(check)));
        eventually("桌由先付单占着", () -> List.of("PREPAY").equals(sql.queryForList("SELECT source_kind FROM "
                + ind("fnb_table_occupancy") + " WHERE table_no=? AND ended_at IS NULL", String.class, tableNo)));

        cookAndServe(placed.path("batchNo").asString());
    }

    private String checkStatus(String check) throws Exception {
        return post("/biz/x/food/check/get", Map.of("checkNo", check)).path("check").path("status").asString();
    }

    /** 照《零售-餐饮默认定价发布步骤》§4 */
    private void publishFoodTemplate() throws Exception {
        String base = "/ops/pricing-templates";
        String seed = Files.readString(Path.of(
                "../../docs/technical/design/schema/pricing-merchant-tax-initial-data.example.json"));
        var drafts = call("POST", base + "/seed-import", Map.of("seed", seed, "mode", "DRAFT"), ops, null);
        String template = drafts.path("templates").valueStream()
                .filter(each -> "FOOD".equals(each.path("industryCode").asString()))
                .findFirst().orElseThrow().path("templateNo").asString();
        long version = call("GET", base + "/" + template + "/draft", null, ops, null).path("draftVersion").asLong();
        var preview = call("POST", base + "/" + template + "/preview", Map.of("expectedDraftVersion", version), ops,
                null);
        call("POST", base + "/" + template + "/publish", Map.of("expectedDraftVersion", version, "previewHash",
                preview.path("previewHash").asString(), "reason", "native first publish"), ops, null);
    }

    /** 老板注册开店、主体核准、运营通过门店，再建一道菜、工位与菜单 */
    private void openNewStore(String phone, String payPolicy) throws Exception {
        call("POST", "/biz/auth/otp/send", Map.of("phone", phone), null, null);
        owner = call("POST", "/biz/auth/login", Map.of("grantType", "PHONE_OTP", "principal", phone, "agreed", true,
                "credential", otp.peek(phone).orElseThrow()), null, null).path("token").asString();
        var opened = call("POST", "/biz/merchant/store-openings", Map.of("requestNo", host.key(), "fields",
                Map.of("storeName", "native new " + payPolicy, "market", "TW", "businessTypeCode", "FOOD",
                        "hours", "00:00-00:00")), owner, null);
        store = opened.path("storeNo").asString();
        entity = opened.path("entityNo").asString();

        String request = "R-" + entity;
        registrations.observe("MAIN", entity, "NEAR-PAY", request);
        registrations.apply(new Target("MAIN", entity, "NEAR-PAY", request), new Approved(entity, "TW", 1, "REV-1",
                "native new " + payPolicy, "COMPANY", "12345675",
                "file:entity-profile/0123456789abcdef0123456789abcdef", null, null, "UNIFORM_INVOICE"), 1);

        assertThat(sql.queryForObject("SELECT qual_no FROM mch_qualification WHERE entity_no=?"
                + " AND qual_no LIKE 'EPQ-%'", String.class, entity)).as("正式库这一列是 32 位").hasSize(32);

        assertThat(call("GET", "/ops/stores/" + store + "/operational-review", null, ops, null).path("status")
                .asString()).as("新店是待开业").isEqualTo("PENDING_OPEN");
        call("POST", "/ops/stores/" + store + "/operational-review/decide",
                Map.of("approved", true, "reason", "native"), ops, null);
        assertThat(get("/biz/stores/" + store + "/features").path("commerceModel").asString()).isEqualTo("STORE_V1");

        post("/biz/x/food/store-policy/create", Map.of("timezone", "Asia/Taipei", "cutoverMinute", 240,
                "effectiveFrom", ago(ChronoUnit.DAYS), "payPolicy", payPolicy, "capabilities", List.of(),
                "version", 0));
        if ("PREPAY".equals(payPolicy)) {
            var scope = Map.<String, Object>of("entityNo", entity, "storeNo", store);
            var now = call("POST", "/ops/x/food/store-capability/get", scope, ops, null);
            call("POST", "/ops/x/food/store-capability/update", with(scope, Map.of("prepayDineIn", true,
                    "prepayDiningMinutes", 90, "postpayDeferRetailOrder", false,
                    "version", now.path("version").asLong())), ops, null);
        }
        dish();
        stations();
        publishMenu();
    }

    private void dish() throws Exception {
        // 老板先设好门店预设税别，建的菜就自带，不用逐个规格再设
        post("/biz/invoice-setup/store-settings/update", Map.of("defaultTaxType", "TAXABLE",
                "invoiceTiming", "MANUAL"));
        post("/biz/store/categories", Map.of("storeNo", store, "items", List.of(Map.of("categoryNo", CATEGORY))));
        var saved = post("/biz/goods/save", Map.of("categoryNo", CATEGORY, "title", "native rice", "skus",
                List.of(Map.of("optionValues", List.of(), "price", PRICE, "stock", openingStock())),
                "fulfillments", List.of("STORE_PICKUP", "DINE_IN")));
        goods = saved.path("goodsNo").asString();
        sku = saved.path("skus").path(0).path("skuNo").asString();
        assertThat(get("/biz/goods/" + goods + "/skus/" + sku + "/pricing-policy").path("taxClass").asString())
                .as("新建的菜自带门店预设税别").isEqualTo("STANDARD");
        stockTheDish();
        post("/biz/goods/" + goods + "/submit", Map.of());
        call("POST", "/ops/goods/" + goods + "/audit", Map.of("approved", true), ops, null);
        post("/biz/goods/" + goods + "/toggle", Map.of("onSale", true));
        put(food("/dishes/" + goods), Map.of("dishKind", "SINGLE", "prepSeconds", 0, "presentation", Map.of(),
                "measurement", Map.of("unit", "EA", "mode", "COUNT", "scale", 0, "allowedDeviation", 0)));
    }

    int openingStock() { return 30; }

    /** 填的初始库存自己进库存服务，不用再盘；之后在商品页改门店库存也改得动 */
    void stockTheDish() throws Exception {
        eventually("初始库存到账", () -> onHand() == 30);
        post("/biz/goods/" + goods + "/store-stock", Map.of("skuNo", sku, "stock", 40));
        eventually("改过的库存到账", () -> onHand() == 40);
    }

    /** 这道菜改成不记库存 */
    void leaveUncounted() throws Exception {
        put("/biz/goods/" + goods + "/inv-mode", Map.of("mode", "OFF", "confirm", true));
    }

    /** 库存服务异步建档，还没建好时回 -1，让调用方接着等 */
    private int onHand() throws Exception {
        return json.readTree(send("GET", "/biz/inventory/item-by-sku?skuNo=" + sku, null, owner, store)).path("data")
                .path("onHand").asInt(-1);
    }

    private void stations() throws Exception {
        routes = new ArrayList<>();
        var drafts = new HashMap<String, Long>();
        for (var each : Map.of("HOT", "MAKE", "PACK", "PACK").entrySet()) {
            var station = post(food("/stations"), Map.of("name", each.getKey(), "stationType", each.getKey()));
            drafts.put(station.path("configNo").asString(), station.path("version").asLong());
            routes.add(Map.of("stationNo", station.path("configNo").asString(), "taskRole", each.getValue()));
        }
        put(food("/sku-routes/" + sku), Map.of("version", get(food("/sku-routes/" + sku)).path("version").asLong(),
                "routes", routes));
        for (var draft : drafts.entrySet())
            post(food("/stations/" + draft.getKey() + ":publish"), Map.of("version", draft.getValue(),
                    "effectiveAt", ago(ChronoUnit.SECONDS)));
    }

    private void publishMenu() throws Exception {
        var draft = post(food("/menus"), Map.of("name", "native menu", "menuType", "STANDARD",
                "timezone", "Asia/Taipei", "priority", 0));
        menuNo = draft.path("configNo").asString();
        long version = define(draft.path("version").asLong(), Map.of("section", "COMPOSITION", "categories",
                List.of(Map.of("name", "native", "sortNo", 0, "items", List.of(Map.of("goodsNo", goods, "sortNo", 0,
                        "enabled", true, "skuScope", "EXPLICIT", "skuNos", List.of(sku), "optionMode", "INHERIT",
                        "optionGroupNos", List.of(), "skuRecipes", List.of()))))));
        version = define(version, Map.of("section", "CONTEXT", "contexts",
                List.of(Map.of("orderSource", "POS", "fulfillment", "DINE_IN"))));
        version = define(version, Map.of("section", "SCHEDULE", "exceptions", List.of(), "weekSchedules",
                IntStream.rangeClosed(1, 7).mapToObj(day -> Map.of("weekday", day, "startTime", "00:00",
                        "endTime", "00:00", "endDayOffset", 1)).toList()));
        revision = post(food("/menus/" + menuNo + ":publish"), Map.of("version", version,
                "effectiveAt", ago(ChronoUnit.SECONDS))).path("publication").path("revisionNo").asString();
    }

    private long define(long version, Map<String, Object> section) throws Exception {
        return put("/biz/x/food/menus/" + menuNo + "/definition", with(section, Map.of("version", version)))
                .path("menu").path("version").asLong();
    }

    private JsonNode table() throws Exception {
        String area = post("/biz/x/food/table-area/create", Map.of("code", "A", "name", "native", "sortNo", 0))
                .path("area").path("areaNo").asString();
        return post(food("/tables"), Map.of("areaNo", area, "code", "A1", "name", "A1", "capacity", 4, "sortNo", 0))
                .path("table");
    }

    /** 从菜单点两份，报价后送单 */
    private JsonNode place(Map<String, Object> cartOf, Map<String, Object> placeOf, String payMode) throws Exception {
        String item = get(food("/catalog?orderSource=POS&fulfillment=DINE_IN")).path("items").path(0)
                .path("menuItemNo").asString();
        var cart = post("/biz/x/food/cart/create", with(cartOf, Map.of("storeNo", store, "orderSource", "POS",
                "fulfillment", "DINE_IN"))).path("cart");
        String cartNo = cart.path("cartNo").asString();
        long version = cart.path("version").asLong();
        for (String ref : List.of("A", "B"))
            version = post("/biz/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sourceLineRef", ref,
                    "version", version, "line", Map.of("sourceLineRef", ref, "menuNo", menuNo, "menuItemNo", item,
                            "menuRevisionNo", revision, "goodsNo", goods, "skuNo", sku, "qty", 1,
                            "selections", List.of(), "bundleChoices", List.of()))).path("version").asLong();
        host.awaitCapabilityWindow();
        var quote = post(food("/quotes"), Map.of("cartNo", cartNo, "version", version));
        return post("/biz/x/food/batch/place", with(placeOf, Map.of("storeNo", store, "cartNo", cartNo,
                "version", version, "quoteNo", quote.path("quoteNo").asString(),
                "confirmationDigest", quote.path("confirmationDigest").asString(), "payMode", payMode)));
    }

    /** 等消息自己送到厨房，做好、上桌；内用没有打包任务 */
    private void cookAndServe(String batch) throws Exception {
        eventually("进厨房", () -> tasks(batch).size() == 2);
        for (String step : List.of("start", "ready"))
            for (var task : tasks(batch))
                post("/biz/x/food/tasks/" + task.path("taskNo").asString() + ":" + step, Map.of("version",
                        task.path("version").asLong(), "qty", 1, "reason", "native"));
        var lines = post("/biz/x/food/batch/get", Map.of("batchNo", batch)).path("items").valueStream()
                .map(dish -> Map.of("foodLineNo", dish.path("foodLineNo").asString(), "qty", 1)).toList();
        assertThat(lines).hasSize(2);
        post("/biz/x/food/batch/handover", Map.of("batchNo", batch, "kind", "DINE_IN", "lines", lines,
                "reason", "native"));
    }

    private List<JsonNode> tasks(String batch) throws Exception {
        var all = new ArrayList<JsonNode>();
        for (var route : routes)
            get(food("/kitchen/tasks?stationNo=" + route.get("stationNo"))).path("records").valueStream()
                    .filter(task -> batch.equals(task.path("batchNo").asString())).forEach(all::add);
        return all;
    }

    /** 支付服务通知：店员收的现金到帐 */
    private void paid(String storeOrder, long amount) {
        assertThat(settlements.attachCollection(new PaidCollection("PO" + host.key().substring(0, 13), store,
                storeOrder, "TWD", amount, "CASH"))).isTrue();
    }

    /** 门店的计价配置是第一次报价时照模板自动建的，没有人设过税 */
    private void builtFromTheTemplate() {
        assertThat(sql.queryForList("SELECT published_by FROM ord_pricing_definition WHERE store_no=?"
                + " AND definition_kind='STORE_CONFIG' AND status='ACTIVE'", String.class, store))
                .containsExactly("SYSTEM");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_setting WHERE setting_key LIKE 'pricing.tax.%'",
                Long.class)).isZero();
    }

    private String food(String path) {
        return "/biz/x/food/stores/" + store + path;
    }

    private static String ago(ChronoUnit unit) {
        return Instant.now().minus(2, unit).truncatedTo(ChronoUnit.MILLIS).toString();
    }

    private static Map<String, Object> with(Map<String, Object> first, Map<String, Object> second) {
        var all = new HashMap<>(first);
        all.putAll(second);
        return all;
    }

    private JsonNode get(String path) throws Exception {
        return call("GET", path, null, owner, store);
    }

    private JsonNode post(String path, Map<String, Object> body) throws Exception {
        return call("POST", path, body, owner, store);
    }

    private JsonNode put(String path, Map<String, Object> body) throws Exception {
        return call("PUT", path, body, owner, store);
    }

    private JsonNode call(String method, String path, Object body, String token, String storeNo) throws Exception {
        String reply = send(method, path, body, token, storeNo);
        var result = json.readTree(reply);
        assertThat(result.path("code").asInt(-1)).as("%s %s：%s", method, path, reply).isZero();
        return result.path("data");
    }

    private String send(String method, String path, Object body, String token, String storeNo) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json").header("Idempotency-Key", UUID.randomUUID().toString())
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (storeNo != null) request.header("X-Store-No", storeNo);
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private interface Check { boolean done() throws Exception; }

    private static void eventually(String what, Check check) throws Exception {
        for (int i = 0; i < 100 && !check.done(); i++) Thread.sleep(200);
        assertThat(check.done()).as(what).isTrue();
    }
}
