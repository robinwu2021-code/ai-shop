package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * TDD-餐饮接口网址收口：餐饮商家端每条「POST + 固定地址」与它对应的旧地址，在真实过滤器、鉴权、门店准入与 MySQL 上
 * 逐条请求两次比对。查询比整份返回；写操作用不存在的编号比状态与业务码，另挑几条真的写进去。
 */
@Import(FoodNativeHost.class)
@TestPropertySource(
        properties = {
            "shop.seed.enabled=true", "shop.merchant.default-market=TW",
            "shop.food.custody.enabled=true",
            "shop.food.menu-publication-enabled=true",
            "shop.food.bundle-publication-enabled=true",
            "shop.food.recipe-publication-enabled=true",
            "shop.food.station-publication-enabled=true",
            "shop.inventory.stock-authority=INVENTORY",
            "shop.services.internal-token=food-native-only",
            "shop.outbox.sources.platform.mode=UNIFIED"
        })
class FoodFixedUrlNativeIT extends FoodEmbeddedStartupIT {
    private static final String FOOD = "/biz/x/food/";
    private static final String STORE = "ST-M0001";
    private static final String OTHER_STORE = "ST-M0002";
    private static final int FORBIDDEN = 10403;

    /** 一条固定地址：现有端点的方法与带编号的模板。 */
    record Row(String path, String method, String template) {
        List<String> names() {
            return java.util.regex.Pattern.compile("\\{(\\w+)}").matcher(template).results()
                    .map(m -> m.group(1)).toList();
        }
    }

    record Answer(int status, JsonNode body, String type) {
        String brief() {
            return status + "/" + body.path("code").asString();
        }
    }

    @DynamicPropertySource
    static void inventoryService(DynamicPropertyRegistry registry) {
        FoodInventoryService.bind(registry);
    }

    @LocalServerPort int port;
    @Autowired TokenStore tokens;
    @Autowired ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String owner;

    @BeforeEach
    void storeRules() throws Exception {
        owner = token("SF-M0001");
        sql.update("UPDATE mch_store SET open_hours='00:00-00:00' WHERE store_no=?", STORE);
        if (send("POST", FOOD + "store-policy/get", Map.of(), owner, null).body().path("code").asInt() != 0) {
            write("store-policy/create", Map.of("timezone", "UTC", "cutoverMinute", 240,
                    "effectiveFrom", Instant.now().minus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS).toString(),
                    "payPolicy", "POSTPAY", "capabilities", List.of(), "version", 0));
        }
    }

    /** AC3：查询用真数据，新旧地址的整份返回相同。 */
    @Test
    void everyQueryAnswersTheSameOnBothAddresses() throws Exception {
        Map<String, String> real = fixtures();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Map<String, Map<String, Object>> filters = Map.of(
                "queue-ticket/list", Map.of("businessDate", today.toString(), "page", 1),
                "reservation/list", Map.of("from", today.atStartOfDay().toString() + ":00Z",
                        "to", today.plusDays(5).atStartOfDay().toString() + ":00Z"),
                "production-consumption/list", Map.of("from", today.toString(), "to", today.plusDays(1).toString()),
                "production-pending/list", Map.of("limit", 10),
                "task/list", Map.of("stationNo", real.get("stations"), "status", "QUEUED"),
                "config-revision/list", Map.of("configKind", "STATION", "configNo", real.get("stations")),
                "bottle-custody/list", Map.of("customerNo", "U1"),
                "catalog/get", Map.of("orderSource", "POS", "fulfillment", "DINE_IN"),
                "menu/list", Map.of("status", "DRAFT", "page", 1, "size", 5));
        var different = new ArrayList<String>();
        var answered = new ArrayList<String>();
        for (Row row : rows()) {
            if (!"GET".equals(row.method())) continue;
            var values = new LinkedHashMap<String, Object>(numbers(row, real));
            values.putAll(filters.getOrDefault(row.path().substring(FOOD.length()), Map.of()));
            Answer was = old(row, values, owner, null), now = send("POST", row.path(), values, owner, null);
            // 经营报表要另一个报表库，这里没开：两边都没有这个接口，应答里的地址自然不同
            boolean absent = was.status() == 404 && now.status() == 404;
            if (absent && row.path().startsWith(FOOD + "operating-report/")) continue;
            if (was.status() != now.status() || !plain(was).equals(plain(now)) || !was.type().equals(now.type()))
                different.add(row.path() + " 旧 " + was.brief() + "，新 " + now.brief());
            if (now.status() == 200 && now.body().path("code").asInt() == 0)
                answered.add(row.path().substring(FOOD.length()));
        }
        assertThat(different).isEmpty();
        // 不是拿一堆相同的报错在比：这些确实读到了数据
        assertThat(answered).contains("queue-ticket/get", "queue-ticket/list", "reservation/get", "reservation/list",
                "station/get", "station/list", "option-group/get", "option-group/list", "menu/get", "menu/list",
                "modifier/list", "dish/list", "dish/get", "sku-route/get", "sales-restriction/list", "recipe/get",
                "recipe/list", "bundle/list", "catalog/get", "device/list", "task/list", "config-revision/list");
    }

    /** AC3、AC4：写操作的编号不存在时，新旧地址报同一个错；没登录、没权限、别家门店同样被拒。 */
    @Test
    void everyAddressRejectsTheSameWay() throws Exception {
        String cashier = staff("biz:order:view");
        var different = new ArrayList<String>();
        var allowed = new ArrayList<String>();
        for (Row row : rows()) {
            var values = new LinkedHashMap<String, Object>(numbers(row, Map.of()));
            if (!"GET".equals(row.method())) compare(row, values, owner, "店主", different);
            Answer anonymous = compare(row, values, null, "未登录", different);
            if (anonymous.status() != 401 && anonymous.body().path("code").asInt() == 0)
                allowed.add(row.path() + " 未登录");
            compare(row, values, cashier, "只有看单权限", different);
            // 别家门店：旧地址写在路径里，新地址写在 body 里
            if (row.names().contains("storeNo")) {
                values.put("storeNo", OTHER_STORE);
                Answer foreign = compare(row, values, owner, "别家门店", different);
                // 有的写操作先验 body 再验门店，这里只要没放行；内容正确的写操作在下面单独验
                if (!List.of(FORBIDDEN, 10400).contains(foreign.body().path("code").asInt()))
                    allowed.add(row.path() + " 别家门店 " + foreign.brief());
            }
        }
        for (var write : Map.of(
                "station/create", Map.<String, Object>of("name", "foreign", "stationType", "HOT"),
                "option-group/create", Map.<String, Object>of("name", "foreign", "minQty", 0, "maxQty", 1),
                "recipe/create", Map.<String, Object>of("skuNo", "X1", "recipeCode", "foreign",
                        "yieldQty", 1, "yieldUnit", "EA"))
                .entrySet()) {
            var body = new LinkedHashMap<>(write.getValue());
            body.put("storeNo", OTHER_STORE);
            assertThat(send("POST", FOOD + write.getKey(), body, owner, key()).body().path("code").asInt())
                    .as(write.getKey()).isEqualTo(FORBIDDEN);
        }
        assertThat(different).isEmpty();
        assertThat(allowed).isEmpty();
    }

    /** AC4：除门店号外，任何一个编号没传都回 400，不会落到别的端点上。 */
    @Test
    void missingNumberIsRejected() throws Exception {
        var passed = new ArrayList<String>();
        for (Row row : rows()) {
            for (String name : row.names()) {
                if ("storeNo".equals(name)) continue;
                var values = new LinkedHashMap<String, Object>(numbers(row, Map.of()));
                values.remove(name);
                Answer answer = send("POST", row.path(), values, owner, key());
                if (answer.status() != 400) passed.add(row.path() + " 缺 " + name + "：" + answer.brief());
            }
        }
        assertThat(passed).isEmpty();
    }

    /** AC3：同一个幂等键先走新地址、再走旧地址，拿到同一份结果，不会写两次。 */
    @Test
    void oneKeyIsSharedByBothAddresses() throws Exception {
        String key = key();
        var body = Map.of("name", "S" + key.substring(0, 8), "stationType", "HOT");
        JsonNode created = send("POST", FOOD + "station/create", body, owner, key).body();
        assertThat(created.path("code").asInt()).as(created.toString()).isZero();
        assertThat(data(send("POST", FOOD + "stores/" + STORE + "/stations", body, owner, key)))
                .isEqualTo(created.path("data"));
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_station") + " WHERE name=?", Integer.class,
                body.get("name"))).isEqualTo(1);

        String ticket = ticket();
        String change = key();
        var gone = Map.of("ticketNo", ticket, "version", 0, "reason", "guest left");
        JsonNode left = send("POST", FOOD + "queue-ticket/no-show/create", gone, owner, change).body();
        JsonNode again = send("POST", FOOD + "queue-tickets/" + ticket + ":no-show",
                Map.of("version", 0, "reason", "guest left"), owner, change).body();
        assertThat(again.path("code")).as(again.toString()).isEqualTo(left.path("code"));
        assertThat(again.path("data")).isEqualTo(left.path("data"));
    }

    /** AC3：控制器里本来就有正式地址的几条查询，除 TDD §2 写明的差异外与旧地址一致。 */
    @Test
    void queriesWithTheirOwnPostAddressMatchTheOldOnes() throws Exception {
        var table = table(key().substring(0, 8));
        String check = write("check/open", Map.of("tableNos", List.of(table.get("tableNo")), "partySize", 2,
                "payMode", "POSTPAY", "tableVersions", List.of(table), "sharingMode", "EXCLUSIVE", "seats", List.of()))
                .path("check").path("checkNo").asString();
        write("course/create", Map.of("checkNo", check, "name", "first", "sequenceNo", 1));
        String store = FOOD + "stores/" + STORE;
        var one = Map.<String, Object>of("checkNo", check);
        same(FOOD + "checks/" + check, "check/get", one);
        same(FOOD + "checks/" + check + "/courses", "course/list", one);
        same(FOOD + "checks/" + check + "/lines", "check/line/list", one);
        same(store + "/checks", "check/list", Map.of());
        same(store + "/batches", "batch/list", Map.of());
        same(store + "/table-areas", "table-area/list", Map.of());
        same(store + "/policy", "store-policy/get", Map.of());
    }

    private void same(String old, String path, Map<String, Object> body) throws Exception {
        JsonNode was = data(send("GET", old, null, owner, null));
        assertThat(data(send("POST", FOOD + path, body, owner, null))).as(path).isEqualTo(was);
    }

    // ---- 造数：全部走新地址 ----

    private Map<String, String> fixtures() throws Exception {
        String tag = key().substring(0, 8).toUpperCase(Locale.ROOT);
        var real = new LinkedHashMap<String, String>();
        String goods = "G0001";
        sql.update("UPDATE prd_goods SET store_no=?,fulfillments='[\"STORE_PICKUP\",\"DINE_IN\"]' WHERE goods_no=?",
                STORE, goods);
        String sku = sql.queryForObject("SELECT sku_no FROM prd_sku WHERE goods_no=? LIMIT 1", String.class, goods);
        write("dish/update", Map.of("goodsNo", goods, "dishKind", "SINGLE", "prepSeconds", 0, "presentation", Map.of(),
                "measurement", Map.of("unit", "EA", "mode", "COUNT", "scale", 0, "allowedDeviation", 0)));
        real.put("goodsNo", goods);
        real.put("skuNo", sku);
        real.put("stations", no(write("station/create", Map.of("name", "S" + tag, "stationType", "HOT"))));
        real.put("option-groups", no(write("option-group/create",
                Map.of("name", "O" + tag, "minQty", 0, "maxQty", 1))));
        real.put("menus", no(write("menu/create", Map.of("name", "M" + tag, "menuType", "STANDARD", "timezone", "UTC",
                "priority", 0))));
        real.put("recipeNo", no(write("recipe/create", Map.of("skuNo", sku, "recipeCode", "R" + tag, "yieldQty", 1,
                "yieldUnit", "EA"))));
        write("modifier/create",
                Map.of("name", "X" + tag, "kind", "ADDON", "salesSkuNo", sku, "components", List.of()));
        real.put("ticketNo", ticket());
        Instant start = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        real.put("reservationNo", no(write("reservation/create", Map.of("partySize", 2, "startAt", start.toString(),
                "endAt", start.plus(1, ChronoUnit.HOURS).toString(), "contactRef", "ref" + tag,
                "tables", List.of(table(tag))))));
        return real;
    }

    private Map<String, Object> table(String tag) throws Exception {
        String area = write("table-area/create", Map.of("code", tag, "name", "native area", "sortNo", 0))
                .path("area").path("areaNo").asString();
        JsonNode table = write("table/create", Map.of("areaNo", area, "code", tag, "name", "native table",
                "capacity", 4, "sortNo", 0)).path("table");
        return Map.of("tableNo", table.path("tableNo").asString(), "version", table.path("version").asLong());
    }

    private String ticket() throws Exception {
        return no(write("queue-tickets", Map.of("partySize", 2)));
    }

    /** 新建接口的返回里，编号是第一个以 No 结尾的字段（可能包了一层）。 */
    private static String no(JsonNode data) {
        for (var field : data.properties()) {
            if (field.getKey().matches("(config|station|group|menu|recipe|ticket|reservation)No"))
                return field.getValue().asString();
            if (field.getValue().isObject()) {
                String inner = no(field.getValue());
                if (inner != null) return inner;
            }
        }
        return null;
    }

    private JsonNode write(String path, Map<String, Object> body) throws Exception {
        return data(send("POST", FOOD + path, body, owner, key()));
    }

    private static JsonNode data(Answer answer) {
        assertThat(answer.brief()).as(answer.body().toString()).isEqualTo("200/0");
        return answer.body().path("data");
    }

    // ---- 比对 ----

    /** 别名表里餐饮的 POST 行，带编号的和只改方法的都算。 */
    private static List<Row> rows() throws Exception {
        String text = new ClassPathResource("gateway/biz-noid-aliases.tsv").getContentAsString(StandardCharsets.UTF_8);
        var rows = text.lines().filter(line -> line.startsWith("POST\t" + FOOD)).map(line -> line.split("\t"))
                .map(c -> new Row(c[1], c.length > 3 ? c[3] : c[0], c[2])).toList();
        assertThat(rows).hasSizeGreaterThan(100);
        return rows;
    }

    private static Map<String, String> numbers(Row row, Map<String, String> real) {
        var out = new LinkedHashMap<String, String>();
        for (String name : row.names()) {
            String key = name;
            if ("configNo".equals(name)) key = row.template().replaceAll(".*}/([a-z-]+)/\\{configNo}.*", "$1");
            out.put(name, switch (name) {
                case "storeNo" -> STORE;
                case "view" -> "daily";
                case "localDate" -> "2026-12-31";
                default -> real.getOrDefault(key, "X1");
            });
        }
        return out;
    }

    private Answer compare(Row row, Map<String, Object> values, String token, String who, List<String> different)
            throws Exception {
        Answer was = old(row, values, token, key()), now = send("POST", row.path(), values, token, key());
        if (!was.brief().equals(now.brief()))
            different.add(row.path() + " " + who + "：旧 " + was.brief() + "，新 " + now.brief());
        return now;
    }

    /** 旧地址：编号拼进路径；查询的其余条件走查询串，写操作的走 body。 */
    private Answer old(Row row, Map<String, Object> values, String token, String key) throws Exception {
        String path = row.template();
        for (String name : row.names()) path = path.replace("{" + name + "}", String.valueOf(values.get(name)));
        var rest = new LinkedHashMap<>(values);
        rest.keySet().removeAll(row.names());
        if (!"GET".equals(row.method())) return send(row.method(), path, rest, token, key);
        String query = rest.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(String.valueOf(e.getValue()), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return send("GET", query.isEmpty() ? path : path + "?" + query, null, token, key);
    }

    /** 菜单目录的取数时刻每次请求都不同，不参与比对。 */
    private static JsonNode plain(Answer answer) {
        if (answer.body().path("data") instanceof ObjectNode data) data.remove("asOf");
        return answer.body();
    }

    private String staff(String... perms) throws Exception {
        String tag = key().substring(0, 6);
        String account = data(send("POST", "/biz/staff", Map.of("loginPhone",
                "139" + String.format("%08d", Math.floorMod(tag.hashCode(), 100_000_000)), "displayName", tag),
                owner, key()))
                .path("mchAccountNo").asString();
        String role = data(send("POST", "/biz/roles", Map.of("name", "R" + tag, "perms", List.of(perms)), owner, key()))
                .path("roleCode").asString();
        data(send("POST", "/biz/staff/store", Map.of("mchAccountNo", account, "storeNo", STORE, "role", role,
                "granted", true), owner, key()));
        return token(account);
    }

    private String token(String account) {
        return tokens.issue(TokenStore.SessionData.of(LoginUser.merchant(account, "native fixed url")));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private Answer send(String method, String path, Object body, String token, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30)).header("X-Store-No", STORE);
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (key != null) request.header("Idempotency-Key", key);
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        String type = response.headers().firstValue("Content-Type").orElse("");
        try (var in = response.body()) {
            // 推送流不会结束：连上就算，不读内容
            String text = type.startsWith("text/event-stream") ? ""
                    : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonNode answer = text.startsWith("{") ? json.readTree(text) : json.createObjectNode();
            return new Answer(response.statusCode(), answer, type);
        }
    }
}
