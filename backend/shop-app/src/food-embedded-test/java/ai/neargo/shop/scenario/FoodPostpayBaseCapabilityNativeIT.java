package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 基础能力整链，先吃后付 */
class FoodPostpayBaseCapabilityNativeIT extends FoodBaseCapabilityNativeSupport {
    private static final int NO_PERMISSION = 70006;
    private static boolean frontReady;

    @Override String payPolicy() { return "POSTPAY"; }

    @Override Order order() throws Exception {
        var table = host.table(staff);
        String tableNo = table.path("tableNo").asString();
        String check = open(table);
        return new Order(null, null, 0, check, tableNo, tableLabel(tableNo)).again(place(check));
    }

    @Override Order addTo(Order first) throws Exception {
        return first.again(place(first.check()));
    }

    @Override String openCart() throws Exception {
        return staffCart(Map.of("checkNo", open(host.table(staff))));
    }

    @Override Map<String, Object> placeArgs() throws Exception {
        return Map.of("buyerNo", buyer().userNo());
    }

    @Override void move(Order order, String to) throws Exception {
        host.post("/biz/x/food/check/transfer", Map.of("checkNo", order.check(), "version",
                host.checkVersion(order.check()), "targetTableNos", List.of(to), "reason", "native transfer",
                "tableVersions", List.of(tableVersion(order.table()), tableVersion(to))), staff, host.key());
    }

    /** SF-05、SF-07：没出完的菜换台时出换台单，写明从哪桌到哪桌；结帐前打得出预结单 */
    @Test
    void movedTableAndPreBillArePrinted() throws Exception {
        dropLegacyPartyChecks();
        frontPrinter();
        var order = order();
        eventually("进厨房", () -> dishesInKitchen(order.batch()) == 2 ? true : null);

        String to = host.table(staff).path("tableNo").asString();
        move(order, to);
        var moved = onlyJob("TABLE_TRANSFER", tableLabel(to));
        assertThat(moved.findValuesAsString("fromTableLabel")).contains(order.label());
        assertThat(moved.findValuesAsString("title")).as("两道都没出").hasSizeGreaterThanOrEqualTo(2);

        for (String dish : foodLines(order.batch())) cook(dish, order.batch());
        serve(order.batch(), foodLines(order.batch()).toArray(String[]::new));
        host.post("/biz/x/food/checks/checkout", Map.of("checkNo", order.check()), staff, host.key());
        var fact = host.post("/biz/x/food/check/print", Map.of("checkNo", order.check()), staff, host.key());
        assertThat(host.post("/biz/x/food/check/print", Map.of("checkNo", order.check()), staff, host.key()))
                .as("同一次结帐是同一张").isEqualTo(fact);
        host.post("/biz/print/requests", printRequest(fact), staff, host.key());
        onlyJob("PRE_BILL", tableLabel(to));
    }

    /** 三个餐饮角色照 V8 种子给权限：都打得出预结单；只有店长标得了停售；补打给收银员与店长 */
    @Test
    void seededRolesPrintThePreBillAndOnlyTheManagerStopsSales() throws Exception {
        frontPrinter();
        for (String template : List.of("FNB_WAITER", "FNB_CASHIER", "FNB_MANAGER")) {
            String clerk = colleague(role(seeded(template)), STORE).token();
            var order = order();
            eventually("进厨房", () -> dishesInKitchen(order.batch()) == 2 ? true : null);
            for (String dish : foodLines(order.batch())) cook(dish, order.batch());
            serve(order.batch(), foodLines(order.batch()).toArray(String[]::new));
            host.post("/biz/x/food/checks/checkout", Map.of("checkNo", order.check()), clerk, host.key());
            var fact = host.post("/biz/x/food/check/print", Map.of("checkNo", order.check()), clerk, host.key());
            host.post("/biz/print/requests", printRequest(fact), clerk, host.key());
            onlyJob("PRE_BILL", order.label());

            boolean waiter = template.equals("FNB_WAITER");
            assertThat(code("GET", "/biz/print/jobs?storeNo=" + STORE, null, clerk)).as(template + " 看打印任务")
                    .isEqualTo(waiter ? NO_PERMISSION : 0);
            // 没有真打印机：当作这张已经印好，才能补打
            var job = sql.queryForMap("SELECT j.job_no,j.version FROM prn_job j JOIN prn_request r"
                    + " ON r.request_no=j.request_no WHERE r.scene='PRE_BILL' AND j.payload_snapshot LIKE ?",
                    "%" + order.label() + "%");
            sql.update("UPDATE prn_job SET delivery_stage='COMPLETED' WHERE job_no=?", job.get("job_no"));
            assertThat(code("POST", "/biz/print/jobs/" + job.get("job_no") + "/reprints", Map.of("expectedRevision",
                    job.get("version"), "reason", "native", "riskAcknowledged", false), clerk))
                    .as(template + " 补打").isEqualTo(waiter ? NO_PERMISSION : 0);

            var soldOut = Map.of("skuNo", menu.skuNo(), "mode", "SOLD_OUT", "reason", "native sold out");
            if (!template.equals("FNB_MANAGER")) {
                assertThat(code("POST", stores("/sales-restrictions"), soldOut, clerk)).as(template + " 标停售")
                        .isEqualTo(NO_PERMISSION);
                continue;
            }
            var rule = host.post(stores("/sales-restrictions"), soldOut, clerk, host.key());
            host.post(stores("/sales-restrictions"), Map.of("skuNo", menu.skuNo(), "mode", "CLEAR", "restrictionNo",
                    rule.path("restrictionNo").asString(), "version", rule.path("version").asLong(), "reason",
                    "native back"), clerk, host.key());
        }
    }

    /**
     * 安卓代理那一段照手机走 HTTP：配对、登记两台网口打印机，再用「廚房列印」页同样的请求给出品站选打印机；
     * 之后点的菜各到各站那台，票上带着那台的地址，回「已确认」后任务完成。
     */
    @Test
    void phonePrintersServeTheStationTheyWereChosenFor() throws Exception {
        var phone = new Phone();
        String hotPhone = phone.printer("hot-phone", "192.168.1.50:9100");
        String coldPhone = phone.printer("cold-phone", "192.168.1.51:9100");
        // 还没有路由的单：先建再发布
        assertThat(savedRules("CHECKOUT")).isNull();
        saveRules("CHECKOUT", List.of(printRule("pocket-default", 0, null, hotPhone)));
        assertThat(savedRules("CHECKOUT").findValuesAsString("printerNo")).containsExactly(hotPhone);

        var stations = stationsOf(savedRules("KITCHEN"));
        assertThat(stations).hasSize(2);
        var before = savedRules("KITCHEN");
        try {
            saveRules("KITCHEN", List.of(printRule("pocket-st-" + stations.get(0), 100, stations.get(0), hotPhone),
                    printRule("pocket-st-" + stations.get(1), 100, stations.get(1), coldPhone),
                    printRule("pocket-default", 0, null, hotPhone)));
            savePolicy("KITCHEN", "KITCHEN_RELEASED");

            for (int i = 0; i < 2; i++) {
                cookAt(stations.get(i));
                var order = order();
                inKitchen(order);
                String mine = List.of(hotPhone, coldPhone).get(i);
                var ticket = eventually("领到票", () -> phone.claim(mine));
                assertThat(phone.claim(List.of(coldPhone, hotPhone).get(i))).as("另一台没有票").isNull();
                assertThat(json.readTree(ticket.path("connection").path("canonicalJson").asString())
                        .path("config").path("queueName").asString())
                        .isEqualTo(List.of("192.168.1.50:9100", "192.168.1.51:9100").get(i));
                assertThat(ticket.path("layout").toString()).contains(order.label());
                assertThat(phone.confirm(ticket)).isEqualTo("ACK");
                assertThat(sql.queryForMap("SELECT delivery_stage,result_evidence FROM prn_job WHERE job_no=?",
                        ticket.path("jobNo").asString()))
                        .containsEntry("delivery_stage", "COMPLETED").containsEntry("result_evidence", "DEVICE_CONFIRMED");
            }
        } finally {
            saveRules("KITCHEN", before);
            cookAt(stations.get(0));
        }
    }

    /**
     * 加桌、拆菜、移批次、并帐、报损、重做（TDD-打印出票与消息门店配置 §3.2）：没设过的一张都不出；
     * 打开哪种出哪种，只印搬走的那几份；关掉后又都不出。
     */
    @Test
    void optionalKitchenTicketsPrintOnlyAfterTheStoreTurnsThemOn() throws Exception {
        dropLegacyPartyChecks();
        // 几条用例共用一份原料，这条多点四单
        FoodInventoryService.get().sql().update("UPDATE inv_stock_balance SET on_hand=on_hand+30");
        var triggers = Map.of("TABLE_COMBINE", "FOOD_TABLE_COMBINED", "DISH_MOVE", "FOOD_DISHES_MOVED", "BATCH_MOVE",
                "FOOD_BATCH_MOVED", "CHECK_MERGE", "FOOD_CHECK_MERGED", "KITCHEN_LOSS", "KITCHEN_LOSS_RECORDED",
                "KITCHEN_REMAKE", "KITCHEN_REMADE");
        var phone = new Phone();
        String printer = phone.printer("optional", "192.168.1.70:9100");
        for (String scene : triggers.keySet()) saveRules(scene, List.of(printRule("pocket-default", 0, null, printer)));

        var silent = order();
        inKitchen(silent);
        String quiet = host.table(staff).path("tableNo").asString();
        combine(silent, quiet);
        eventually("加桌的打印请求", () -> skipped("TABLE_COMBINE") == 1 ? true : null);
        assertThat(phone.claim(printer)).as("没设过不出").isNull();

        for (var one : triggers.entrySet()) savePolicy(one.getKey(), one.getValue());
        var first = order();
        inKitchen(first);
        var second = order();
        inKitchen(second);
        String route = first.label() + " → " + second.label();
        String dish = foodLines(first.batch()).getFirst();
        split(first, second, dish);
        assertThat(ticket(phone, printer, "移菜單", route)).containsOnlyOnce("送 1");

        merge(first, second);
        assertThat(ticket(phone, printer, "併桌單", route)).as("先拆走的那道不再写").containsOnlyOnce("送 1");

        var third = order();
        inKitchen(third);
        moveBatch(third, second, third.batch());
        assertThat(ticket(phone, printer, "移菜單", third.label() + " → " + second.label()))
                .containsSubsequence("送 1", "送 1");

        // 并进来的、移进来的都跟着加桌
        String extra = host.table(staff).path("tableNo").asString();
        combine(second, extra);
        String all = ticket(phone, printer, "加桌單", second.label() + " → ");
        assertThat(all.split("送 1", -1)).as("二、三桌和原来的一共六道").hasSize(7);

        String task = makeTask(second, 0);
        step(task, "start");
        step(task, "loss");
        assertThat(ticket(phone, printer, "報損單", second.label())).contains("作廢 1", "原因：native loss");
        step(task, "remake");
        assertThat(ticket(phone, printer, "重做單", second.label())).contains("重做 1", "原因：native remake");
        assertThat(jobs("TABLE_COMBINE", silent.label())).as("打开前发生的不补").isZero();

        for (var one : triggers.entrySet()) savePolicy(one.getKey(), one.getValue(), false);
        var before = new HashMap<String, Long>();
        for (String scene : triggers.keySet()) before.put(scene, skipped(scene));
        String other = makeTask(second, 1);
        step(other, "start");
        step(other, "loss");
        step(other, "remake");
        split(second, third, foodLines(second.batch()).getLast());
        moveBatch(second, third, third.batch());
        merge(third, second);
        combine(second, host.table(staff).path("tableNo").asString());
        for (String scene : triggers.keySet())
            eventually(scene + " 关掉后", () -> skipped(scene) == before.get(scene) + 1 ? true : null);
        assertThat(phone.claim(printer)).as("关掉后不出").isNull();
    }

    private void split(Order from, Order to, String dish) throws Exception {
        host.post("/biz/x/food/check/line/split", Map.of("source", at(from), "target", at(to), "items",
                List.of(Map.of("foodLineNo", dish, "qty", 1)), "reason", "native split"), staff, host.key());
    }

    private void merge(Order from, Order to) throws Exception {
        host.post("/biz/x/food/check/merge", Map.of("source", at(from), "target", at(to), "reason", "native merge"),
                staff, host.key());
    }

    private void moveBatch(Order from, Order to, String batch) throws Exception {
        host.post("/biz/x/food/business-operations/checkCollaboration/moveBatches", Map.of("request",
                Map.of("source", at(from), "target", at(to), "batchNos", List.of(batch), "reason", "native batch")),
                staff, host.key());
    }

    private Map<String, Object> at(Order order) {
        return Map.of("checkNo", order.check(), "version", host.checkVersion(order.check()));
    }

    private void combine(Order order, String extra) throws Exception {
        host.post("/biz/x/food/check/combine-tables", Map.of("checkNo", order.check(), "version",
                host.checkVersion(order.check()), "reason", "native combine", "tableVersions",
                List.of(tableVersion(extra))), staff, host.key());
    }

    private long skipped(String scene) {
        return sql.queryForObject("SELECT COUNT(*) FROM prn_request WHERE scene=? AND status='SKIPPED'", Long.class,
                scene);
    }

    /** 同一家店的打印路由只能建一次，几条用例共用；别的用例建过的就改规则 */
    private void frontPrinter() throws Exception {
        if (frontReady) return;
        String printer = printer("front");
        for (String scene : List.of("TABLE_TRANSFER", "PRE_BILL")) {
            if (savedRules(scene) == null) routeAll(scene, printer);
            else saveRules(scene, List.of(printRule("default", 0, null, printer)));
        }
        frontReady = true;
    }

    private int code(String method, String path, Object body, String token) throws Exception {
        return host.request(method, path, body, token, host.key()).path("code").asInt();
    }

    private static String[] seeded(String template) throws Exception {
        return Pattern.compile("'" + template + "' AS code,\\s*'([a-z:-]+)' AS perm").matcher(Files.readString(
                Path.of("src/main/resources/db/n_base/V8__food_role_templates.sql"))).results().map(m -> m.group(1))
                .toArray(String[]::new);
    }

    private static Map<String, Object> printRequest(JsonNode fact) {
        return Map.of("storeNo", STORE, "scene", "PRE_BILL", "printMode", "EXISTING_FACT", "expectedSourceRevision",
                fact.path("bizRevision").asString(), "sourceRef", Map.of("type", fact.path("sourceType").asString(),
                        "no", fact.path("sourceNo").asString(), "factNo", fact.path("factNo").asString(), "revision",
                        fact.path("bizRevision").asString(), "scene", "PRE_BILL"));
    }

    private Map<String, Object> tableVersion(String table) {
        return Map.of("tableNo", table, "version", sql.queryForObject("SELECT version FROM " + ind("fnb_table")
                + " WHERE table_no=?", Long.class, table));
    }

    /** 这桌的这种单只有一张打印任务；回单上的内容 */
    private JsonNode onlyJob(String scene, String table) throws Exception {
        String jobs = "SELECT j.payload_snapshot FROM prn_job j JOIN prn_request r ON r.request_no=j.request_no"
                + " WHERE r.scene=? AND j.payload_snapshot LIKE ?";
        eventually(scene + " 打印任务", () -> sql.queryForList(jobs, String.class, scene, "%" + table + "%").isEmpty()
                ? null : true);
        var found = sql.queryForList(jobs, String.class, scene, "%" + table + "%");
        assertThat(found).as(scene).hasSize(1);
        return json.readTree(found.getFirst());
    }

    private String open(JsonNode table) throws Exception {
        return host.post(stores("/checks"), host.openBody(table), staff, host.key()).path("check").path("checkNo")
                .asString();
    }

    private JsonNode place(String check) throws Exception {
        return staffPlace(Map.of("checkNo", check), placeArgs());
    }
}
