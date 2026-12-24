package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.print.api.PrintHashes;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.MGF1ParameterSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/** 基础能力整链，先吃后付 */
@TestPropertySource(properties = {"shop.print.agent.require-https=false",
        "shop.print.artifacts.root=target/print-private"})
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

    /** 一台当列印主機的手机：只用它真正会发的请求 */
    private final class Phone {
        final String agentNo;
        final String credential;
        final long epoch;
        final List<Map<String, Object>> known = new ArrayList<>();
        private int events;

        Phone() throws Exception {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var keys = generator.generateKeyPair();
            String open = Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
            agentNo = result(host.post("/biz/print/agents", Map.of("storeNo", STORE, "name", "native phone",
                    "platform", "ANDROID"), staff, host.key())).path("agentNo").asString();
            String code = unseal(result(host.post("/biz/print/agent/enrollments", Map.of("agentNo", agentNo,
                    "expectedRevision", 0, "clientPublicKey", open), staff, host.key()))
                    .path("sealedEnrollment").asString(), keys.getPrivate());
            credential = unseal(host.post("/device/print/v1/pair", Map.of("agentNo", agentNo, "enrollmentCode", code,
                    "clientPublicKey", open, "platform", "ANDROID", "softwareVersion", "native"), null, null)
                    .path("sealedCredential").asString(), keys.getPrivate());
            epoch = device("sessions", Map.of("softwareVersion", "native")).path("sessionEpoch").asLong();
        }

        JsonNode device(String path, Object body) throws Exception {
            return host.post("/device/print/v1/" + path, body, credential, null);
        }

        /** 先在心跳里报地址，再登记、启用 */
        String printer(String name, String address) throws Exception {
            String ref = name + "-" + agentNo;
            known.add(Map.of("physicalRegistrationRef", ref, "queueName", address));
            device("heartbeat", Map.of("sessionEpoch", epoch, "printers", List.of(), "localPendingCount", 0,
                    "discoveredPrinters", known));
            String no = result(host.post("/biz/print/printers", Map.of("storeNo", STORE, "name", name, "paperWidthMm", 80,
                    "connection", Map.of("type", "LOCAL", "adapterCode", "LOCAL_SYSTEM_QUEUE", "agentNo", agentNo,
                            "config", Map.of("queueName", address), "physicalRegistrationRef", ref,
                            "credentials", Map.of())), staff, host.key())).path("printerNo").asString();
            long revision = host.ok("GET", "/biz/print/printer?printerNo=" + no, null, staff).path("printer")
                    .path("revision").asLong();
            host.post("/biz/print/printer/status-changes", Map.of("printerNo", no, "expectedRevision", revision,
                    "status", "ACTIVE", "reason", "native"), staff, host.key());
            return no;
        }

        JsonNode claim(String printerNo) throws Exception {
            var got = device("claims", Map.of("sessionEpoch", epoch, "printerNos", List.of(printerNo), "maxJobs", 1,
                    "waitSeconds", 0)).path("attempts");
            return got.isEmpty() ? null : got.get(0);
        }

        String confirm(JsonNode ticket) throws Exception {
            String details = "{\"partialOutput\":false,\"queueTerminated\":true}";
            return device("attempts/" + ticket.path("attemptNo").asString() + "/result", Map.of("sessionEpoch", epoch,
                    "eventNo", agentNo + "-" + ++events, "sequence", events, "status", "CONFIRMED",
                    "evidenceLevel", "DEVICE_CONFIRMED", "occurredAt", Instant.now().toString(),
                    "details", Map.of("canonicalJson", details, "sha256", PrintHashes.sha256(details))))
                    .path("status").asString();
        }
    }

    private static String unseal(String sealed, PrivateKey key) throws Exception {
        var cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.DECRYPT_MODE, key, new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256,
                PSource.PSpecified.DEFAULT));
        return new String(cipher.doFinal(Base64.getDecoder().decode(sealed)), StandardCharsets.UTF_8);
    }

    /** 打印的写入都回「操作」，内容在 result 的 JSON 字串里 */
    private JsonNode result(JsonNode operation) {
        return json.readTree(operation.path("result").path("canonicalJson").asString());
    }

    private JsonNode routeHead(String scene) throws Exception {
        return host.ok("GET", "/biz/print/routes?storeNo=" + STORE + "&page=1&size=100", null, staff).path("records")
                .valueStream().filter(r -> scene.equals(r.path("scene").asString())).findFirst().orElse(null);
    }

    /** 生效中的规则；还没有路由回 null */
    private JsonNode savedRules(String scene) throws Exception {
        var head = routeHead(scene);
        if (head == null) return null;
        return host.ok("GET", "/biz/print/route/versions?routeNo=" + head.path("routeNo").asString()
                + "&page=1&size=20", null, staff).path("records").valueStream()
                .filter(v -> v.path("versionNo").asInt() == head.path("currentVersionNo").asInt()).findFirst()
                .orElseThrow().path("rules");
    }

    private static List<String> stationsOf(JsonNode rules) {
        return rules.findValues("all").stream().filter(all -> !all.isEmpty())
                .map(all -> all.get(0).path("value").asString()).toList();
    }

    /** 与 Pocket {@code RemotePrintSetupRepository.saveRules} 同样的三步 */
    private void saveRules(String scene, Object rules) throws Exception {
        var head = routeHead(scene);
        String no = head != null ? head.path("routeNo").asString() : result(host.post("/biz/print/routes",
                Map.of("storeNo", STORE, "scene", scene), staff, host.key())).path("routeNo").asString();
        var version = result(host.post("/biz/print/route/versions", Map.of("routeNo", no, "expectedRevision",
                head == null ? 0 : head.path("revision").asLong(), "rules", rules), staff, host.key()));
        host.post("/biz/print/route/version/publish", Map.of("routeNo", no, "versionNo",
                version.path("versionNo").asInt(), "expectedRevision", version.path("revision").asLong(),
                "expectedRouteRevision", head == null ? 0 : head.path("currentRevision").asLong()), staff, host.key());
    }

    /** 与 Pocket {@code PrintRules} 同样的规则；{@code station} 空 = 预设 */
    private static Map<String, Object> printRule(String key, int priority, String station, String printer) {
        var template = new HashMap<String, Object>(Map.of("mode", "SCENE_DEFAULT", "variantCode", "STANDARD_80"));
        template.put("templateNo", null);
        template.put("templateVersion", null);
        return Map.of("ruleKey", key, "priority", priority, "match", Map.of("all", station == null ? List.of()
                        : List.of(Map.of("field", "stationNo", "op", "EQ", "value", station))),
                "targets", List.of(Map.of("targetKey", "main", "printerNo", printer, "copies", 1, "required", true,
                        "templateSelection", template)));
    }

    /** 与 Pocket {@code PrintRules.policy} 的预设值相同 */
    private void savePolicy(String scene, String trigger) throws Exception {
        long revision = host.ok("GET", "/biz/print/scene-policies?storeNo=" + STORE, null, staff).valueStream()
                .filter(p -> scene.equals(p.path("scene").asString())).findFirst()
                .map(p -> p.path("revision").asLong()).orElse(0L);
        var policy = new HashMap<String, Object>(Map.of("enabled", true, "critical", false, "triggerTypes",
                List.of(trigger), "submitTimeoutSeconds", 15, "resultTimeoutSeconds", 120, "maxRetryCount", 5,
                "backlogAlertSeconds", 60, "staleAfterSeconds", 600, "notificationPolicy", Map.of("onBatchResolved",
                        true, "onIncident", true, "recipientRoleKeys", List.of("STORE_MANAGER"), "channels",
                        List.of("IN_APP")), "outputOptions", Map.of("pdfEnabled", true, "pdfProfile",
                        "ORIGINAL_ROLL")));
        policy.put("fallbackPrinterNo", null);
        // 策略的 updated_at 照进程时区写，出单时当 UTC 比；正式环境固定 -Duser.timezone=UTC，这里照做
        var zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        try {
            host.post("/biz/print/scene-policy/update", Map.of("storeNo", STORE, "scene", scene, "expectedRevision",
                    revision, "policy", policy), staff, host.key());
        } finally {
            TimeZone.setDefault(zone);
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
