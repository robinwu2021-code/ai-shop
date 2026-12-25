package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.spi.platform.SettingPort;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 菜单再大，点单各步的读库次数也不变；占好库存之后才改的价、才停的售，落单前照样拦得住。 */
class FoodMenuSizePostpayNativeIT extends FoodPayFlowNativeSupport {
    private static final Logger LOG = LoggerFactory.getLogger(FoodMenuSizePostpayNativeIT.class);

    @Autowired MybatisPlusInterceptor plugins;
    @Autowired SettingPort settings;
    private FoodStatementTap tap;

    @BeforeEach
    void tap() {
        tap = new FoodStatementTap(plugins);
    }

    private final List<String> others = new ArrayList<>();

    @Override String payPolicy() { return "POSTPAY"; }

    @Override String stockKind() { return "FINISHED_SKU"; }

    /** 启动与旧迁移链的核对由别的整链用例做 */
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        // 不标 @Test，本类不跑
    }

    @AfterEach
    void forget() {
        tap.remove();
    }

    /** 菜单上不止一道菜时，按规格找到那一道 */
    @Override
    Map<String, Object> line(String ref) {
        try {
            var catalog = catalog();
            for (var item : catalog.path("items"))
                if (menu.skuNo().equals(item.path("skus").get(0).path("skuNo").asString()))
                    return new HashMap<>(Map.ofEntries(Map.entry("sourceLineRef", ref),
                            Map.entry("menuNo", menu.number()),
                            Map.entry("menuItemNo", item.path("menuItemNo").asString()),
                            Map.entry("menuRevisionNo", catalog.path("menus").get(0).path("revisionNo").asString()),
                            Map.entry("goodsNo", item.path("goodsNo").asString()), Map.entry("skuNo", menu.skuNo()),
                            Map.entry("qty", 1), Map.entry("selections", List.of()),
                            Map.entry("bundleChoices", List.of())));
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
        throw new IllegalStateException("Dish is not on the menu");
    }

    @Test
    void readsDoNotGrowWithTheMenu() throws Exception {
        serve(3);
        order();  // 先走一遍，把只读一次的东西读掉
        var three = order();
        serve(60);
        order();
        var sixty = order();
        for (String step : three.keySet())
            assertThat(sixty.get(step)).as(step).containsExactlyInAnyOrderEntriesOf(three.get(step));
        for (var step : sixty.entrySet())
            LOG.info("{} 共 {} 条语句，计价准备 {} 轮", step.getKey(), total(step.getValue()),
                    FoodStatementTap.preparations(step.getValue()));
        assertThat(FoodStatementTap.preparations(sixty.get("试算"))).as("算一次、存完确认一次").isEqualTo(2);
        assertThat(FoodStatementTap.preparations(sixty.get("送单"))).as("餐饮核对、零售开头、占库存后各一次")
                .isEqualTo(3);
    }

    private static int total(Map<String, Integer> taken) {
        return taken.values().stream().mapToInt(Integer::intValue).sum();
    }

    @Test
    void priceChangedAfterStockIsHeldRefusesTheOrder() throws Exception {
        long price = priceNow();
        try {
            refused(true, () -> tap.afterPlanned(() -> price(price + 500)));
        } finally {
            price(price);
        }
    }

    @Test
    void soldOutAfterStockIsHeldRefusesTheOrder() throws Exception {
        var made = new AtomicReference<JsonNode>();
        try {
            refusedWhen(() -> made.set(restrict(Map.of("skuNo", menu.skuNo(), "mode", "SOLD_OUT",
                    "reason", "native late"))));
        } finally {
            if (made.get() != null) clear(made.get());
        }
    }

    /** 平台或商家这时改了税 */
    @Test
    void taxChangedAfterStockIsHeldRefusesTheOrder() throws Exception {
        String key = "pricing.tax.merchant.M0001";
        try {
            refusedWhen(() -> tax(key, new TaxSettingDefinition(true, 0, PriceTaxMode.INCLUSIVE)));
        } finally {
            tax(key, new TaxSettingDefinition(false, null, null));
        }
    }

    /** 这时发布了新一版计价配置 */
    @Test
    void pricingPublishedAfterStockIsHeldRefusesTheOrder() throws Exception {
        String change = "UPDATE ord_pricing_definition SET revision_no=? WHERE definition_kind='STORE_CONFIG'"
                + " AND store_no='" + STORE + "' AND revision_no=?";
        String now = tradeSql().queryForObject("SELECT revision_no FROM ord_pricing_definition WHERE status='ACTIVE'"
                + " AND definition_kind='STORE_CONFIG' AND store_no=?", String.class, STORE);
        try {
            refusedWhen(() -> assertThat(tradeSql().update(change, "NATIVE_LATE", now)).isEqualTo(1));
        } finally {
            tradeSql().update(change, now, "NATIVE_LATE");
        }
    }

    /** 不记库存的菜没有占用可放：一样拒绝，库存一件不动，限量的份数还回去 */
    @Test
    void anUntrackedDishIsRefusedTheSameWay() throws Exception {
        long price = priceNow();
        withUntrackedDishAndNoStock(() -> {
            try {
                refused(true, () -> tap.afterClaimed(() -> price(price + 500)));
            } finally {
                price(price);
            }
        });
    }

    /** 顾客自己送的也只备三轮 */
    @Test
    void aGuestsOrderPreparesThePricesThreeTimes() throws Exception {
        var seated = seat();
        tap.clear();
        customerPlace(json.valueToTree(Map.of("checkNo", seated.check(), "sessionNo", seated.sessionNo(),
                "accessToken", seated.access())), seated.buyer());
        var taken = tap.taken();
        LOG.info("顾客后付：报价加送单 {} 条，计价准备 {} 轮", total(taken), FoodStatementTap.preparations(taken));
        assertThat(FoodStatementTap.preparations(taken)).as("报价 2 轮、送单 3 轮").isEqualTo(5);
    }

    /** 送单走到最后被拒：没有落单，占的库存与限量的份数都还回去，改回来再送就成 */
    private void refusedWhen(Runnable change) throws Exception {
        refused(false, () -> tap.afterPlanned(change));
    }

    private void refused(boolean limited, Runnable arm) throws Exception {
        if (limited) restrict(Map.of("skuNo", menu.skuNo(), "mode", "QUOTA", "quota", 9, "reason", "native limit"));
        try {
            var seated = seat();
            String cart = staffCart(Map.of("checkNo", seated.check()));
            var body = quoted(cart, Map.of("buyerNo", seated.buyer().userNo()));
            long before = orders();
            var held = reserved();
            arm.run();
            var refused = host.request("POST", "/biz/x/food/batch/place", body, staff, host.key());
            assertThat(tap.waiting()).as("改动确实插在了占库存那一步").isFalse();
            assertThat(refused.path("code").asInt()).as(refused.toString()).isNotZero();
            assertThat(orders()).as("没有落单").isEqualTo(before);
            assertThat(reserved()).as("占的库存放回").isEqualByComparingTo(held);
            if (limited) assertThat(limit().path("reservedQty").asInt() + limit().path("consumedQty").asInt())
                    .as("限量的份数还回去").isZero();
        } finally {
            if (limited) clear(limit());
        }
    }

    private JsonNode limit() throws Exception {
        var rows = host.ok("GET", "/biz/x/food/stores/" + STORE + "/sales-restrictions?page=1&size=20&skuNo="
                + menu.skuNo() + "&status=ACTIVE", null, staff).path("records");
        assertThat(rows.size()).as(rows.toString()).isEqualTo(1);
        return rows.get(0);
    }

    private void clear(JsonNode made) {
        restrict(Map.of("skuNo", menu.skuNo(), "mode", "CLEAR", "restrictionNo",
                made.path("restrictionNo").asString(), "version", made.path("version").asLong(),
                "reason", "native clear"));
    }

    private void tax(String key, TaxSettingDefinition value) {
        settings.compareAndSet(key, settings.getVersioned(key).orElse(null), value.canonicalJson(), "NATIVE");
    }

    private long priceNow() {
        return sql.queryForObject("SELECT price FROM prd_sku WHERE sku_no=? AND market='TW'", Long.class,
                menu.skuNo());
    }

    private long orders() {
        return tradeSql().queryForObject("SELECT COUNT(*) FROM ord_store_order", Long.class);
    }

    private void price(long minor) {
        assertThat(sql.update("UPDATE prd_sku SET price=? WHERE sku_no=? AND market='TW'", minor, menu.skuNo()))
                .isEqualTo(1);
    }

    private JsonNode restrict(Map<String, Object> req) {
        try {
            return host.post("/biz/x/food/stores/" + STORE + "/sales-restrictions", new HashMap<>(req), staff,
                    host.key());
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** 开台点两份送单，回看菜单、试算、送单各发了几条语句 */
    private Map<String, Map<String, Integer>> order() throws Exception {
        var seated = seat();
        String cart = staffCart(Map.of("checkNo", seated.check()));
        var counts = new HashMap<String, Map<String, Integer>>();
        tap.clear();
        catalog();
        counts.put("看菜单", tap.taken());
        var body = quoted(cart, Map.of("buyerNo", seated.buyer().userNo()));
        counts.put("试算", tap.taken());
        host.post("/biz/x/food/batch/place", body, staff, host.key());
        counts.put("送单", tap.taken());
        assertThat(counts.values()).noneMatch(Map::isEmpty);
        return counts;
    }

    private JsonNode catalog() throws Exception {
        return host.ok("GET", "/biz/x/food/stores/" + STORE + "/catalog?orderSource=POS&fulfillment=DINE_IN", null,
                staff);
    }

    /** 把菜单换成一共 {@code dishes} 道菜再发布 */
    private void serve(int dishes) throws Exception {
        var fixture = new FoodChannelVerticalMenuFixture(context, sql, json, port);
        while (others.size() < dishes - 1) others.add(fixture.child());
        var items = new ArrayList<Map<String, Object>>();
        items.add(item(menu.skuNo(), 0));
        for (String sku : others) items.add(item(sku, items.size()));
        long version = sql.queryForObject("SELECT version FROM prd_store_catalog WHERE catalog_no=? AND stage='DRAFT'",
                Long.class, menu.number());
        var composed = host.ok("PUT", "/biz/x/food/menus/" + menu.number() + "/definition", Map.of(
                "section", "COMPOSITION", "version", version,
                "categories", List.of(Map.of("name", "all", "sortNo", 0, "items", items))), staff);
        host.post("/biz/x/food/stores/" + STORE + "/menus/" + menu.number() + ":publish", Map.of(
                "version", composed.path("menu").path("version").asLong(),
                "effectiveAt", Instant.now().minusMillis(1).truncatedTo(ChronoUnit.MILLIS).toString()), staff,
                host.key());
        assertThat(catalog().path("items").size()).isEqualTo(dishes);
    }

    private Map<String, Object> item(String sku, int sort) {
        String goods = sql.queryForObject("SELECT goods_no FROM prd_sku WHERE sku_no=? AND market='TW'", String.class,
                sku);
        return Map.of("goodsNo", goods, "sortNo", sort, "enabled", true, "skuScope", "EXPLICIT", "skuNos",
                List.of(sku), "optionMode", "INHERIT", "optionGroupNos", List.of(), "skuRecipes", List.of());
    }
}
