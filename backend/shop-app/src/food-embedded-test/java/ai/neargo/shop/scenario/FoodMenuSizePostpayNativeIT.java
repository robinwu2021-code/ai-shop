package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.context.request.RequestContextHolder;
import tools.jackson.databind.JsonNode;

/** 菜单再大，点单各步的读库次数也不变；占好库存之后才改的价、才停的售，落单前照样拦得住。 */
class FoodMenuSizePostpayNativeIT extends FoodPayFlowNativeSupport {
    /** 只数接口请求经 MyBatis 发出的语句，后台任务不算；拼 SQL 直接查的（占位、发号等）不经过这里 */
    private static final Map<String, Integer> STATEMENTS = new ConcurrentHashMap<>();
    /** 库存计划存下之后、最后核对之前做一次 */
    private static final AtomicReference<Runnable> AFTER_PLANNED = new AtomicReference<>();

    /** 所有库共用的那一个；它建得很早，测试的后处理器碰不到，只能直接加 */
    @Autowired MybatisPlusInterceptor plugins;
    private InnerInterceptor counter;

    @BeforeEach
    void countStatements() {
        counter = new InnerInterceptor() {
            // 数的是「问了几次」：同一事务里重复问同一批编号会命中一级缓存，命中与否看编号的先后，不能当准
            @Override
            public void beforeQuery(Executor executor, MappedStatement statement, Object parameter, RowBounds rows,
                    ResultHandler handler, BoundSql sql) {
                asked(sql.getSql());
            }

            @Override
            public void beforeUpdate(Executor executor, MappedStatement statement, Object parameter) {
                String sql = statement.getBoundSql(parameter).getSql();
                asked(sql);
                if (RequestContextHolder.getRequestAttributes() == null || !sql.contains("demand_plan_snapshot")
                        || !sql.stripLeading().regionMatches(true, 0, "UPDATE", 0, 6)) return;
                var once = AFTER_PLANNED.getAndSet(null);
                if (once != null) once.run();
            }

            private void asked(String sql) {
                // 品类有定时过期的缓存，哪一次赶上过期就多查一句，与菜单大小无关
                if (RequestContextHolder.getRequestAttributes() == null || sql.contains("FROM prd_category ")) return;
                STATEMENTS.merge(shape(sql), 1, Integer::sum);
            }
        };
        replaceInterceptors(all -> all.add(counter));
    }

    /** 整份换掉而不是原地加：后台任务可能正在遍历 */
    private void replaceInterceptors(Consumer<List<InnerInterceptor>> change) {
        var all = new ArrayList<>(plugins.getInterceptors());
        change.accept(all);
        plugins.setInterceptors(all);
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
        AFTER_PLANNED.set(null);
        replaceInterceptors(all -> all.remove(counter));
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
    }

    @Test
    void priceChangedAfterStockIsHeldRefusesTheOrder() throws Exception {
        long price = sql.queryForObject("SELECT price FROM prd_sku WHERE sku_no=? AND market='TW'", Long.class,
                menu.skuNo());
        try {
            refusedWhen(() -> price(price + 500));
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
            if (made.get() != null)
                restrict(Map.of("skuNo", menu.skuNo(), "mode", "CLEAR", "restrictionNo",
                        made.get().path("restrictionNo").asString(), "version", made.get().path("version").asLong(),
                        "reason", "native clear"));
        }
    }

    private void refusedWhen(Runnable late) throws Exception {
        var seated = seat();
        String cart = staffCart(Map.of("checkNo", seated.check()));
        var body = quoted(cart, Map.of("buyerNo", seated.buyer().userNo()));
        long before = orders();
        AFTER_PLANNED.set(late);
        var refused = host.request("POST", "/biz/x/food/batch/place", body, staff, host.key());
        assertThat(AFTER_PLANNED.get()).as("改动确实插在了占库存那一步").isNull();
        assertThat(refused.path("code").asInt()).as(refused.toString()).isNotZero();
        assertThat(orders()).as("没有落单").isEqualTo(before);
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
        STATEMENTS.clear();
        catalog();
        counts.put("看菜单", taken());
        var body = quoted(cart, Map.of("buyerNo", seated.buyer().userNo()));
        counts.put("试算", taken());
        host.post("/biz/x/food/batch/place", body, staff, host.key());
        counts.put("送单", taken());
        assertThat(counts.values()).noneMatch(Map::isEmpty);
        return counts;
    }

    private static Map<String, Integer> taken() {
        var taken = Map.copyOf(STATEMENTS);
        STATEMENTS.clear();
        return taken;
    }

    /** 同一条语句问几个编号都算同一条 */
    private static String shape(String sql) {
        return sql.replaceAll("\\s+", " ").replaceAll("\\?(\\s*,\\s*\\?)+", "?");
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
