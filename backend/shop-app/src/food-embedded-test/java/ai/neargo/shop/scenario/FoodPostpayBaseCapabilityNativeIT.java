package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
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

    /** SF-05、SF-07：没出完的菜换台时出换台单，写明从哪桌到哪桌；结帐前打得出预结单 */
    @Test
    void movedTableAndPreBillArePrinted() throws Exception {
        dropLegacyPartyChecks();
        frontPrinter();
        var order = order();
        eventually("进厨房", () -> dishesInKitchen(order.batch()) == 2 ? true : null);

        String to = host.table(staff).path("tableNo").asString();
        host.post("/biz/x/food/check/transfer", Map.of("checkNo", order.check(), "version",
                host.checkVersion(order.check()), "targetTableNos", List.of(to), "reason", "native transfer",
                "tableVersions", List.of(tableVersion(order.table()), tableVersion(to))), staff, host.key());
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

    /** 同一家店的打印路由只能建一次，两条用例共用 */
    private void frontPrinter() {
        if (frontReady) return;
        String printer = printer("front");
        for (String scene : List.of("TABLE_TRANSFER", "PRE_BILL")) routeAll(scene, printer);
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
