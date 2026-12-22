package ai.neargo.shop.scenario;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 原生 IT 用的真库存服务：把独立仓库 {@code ../inventory} 打出的可执行包起成单独进程，连一次性库
 * {@code <root>_inv}（账）与 {@code <root>_sec}（凭证摘要），再按上线手册（deploy/ume/inventory-svc-shop）
 * 签 SHOP 系统凭证、给测试商家开账本并装档案。商城这边只配地址与凭证，与线上同一条路。
 *
 * <p>包的位置由 {@code FOOD_INVENTORY_SVC_JAR} 给出（scripts/test-food-local-mysql.sh 会自动找）。
 * 建物料、入库都走服务的接口；直接连库只用来核对账本，以及接口没有的「按重量」标记。
 */
final class FoodInventoryService {
    private static final List<String> CAPABILITIES = List.of("RESERVATION", "PRODUCTION");
    private static final String ENTITY = "M0001";
    private static final String OPTIONS = "?allowPublicKeyRetrieval=true&useSSL=false&connectionTimeZone=UTC"
            + "&forceConnectionTimeZoneToSession=true";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    /** 每个测试类一套空账：新类起来时先停掉上一套 */
    private static FoodInventoryService current;

    private final Process process;
    private final String base;
    private final String adminToken = UUID.randomUUID().toString();
    private final JdbcTemplate sql;
    private String appKey;
    private String appSecret;

    /** 起服务并把地址、凭证登记给商城；在 {@code @DynamicPropertySource} 里调，早于 Spring 上下文 */
    static synchronized void bind(DynamicPropertyRegistry registry) {
        if (current != null) current.process.destroy();
        try {
            current = new FoodInventoryService(System.getenv("FOOD_HOST_SMOKE_JDBC_URL"));
        } catch (IOException e) {
            throw new IllegalStateException("库存服务起不来", e);
        }
        FoodInventoryService started = current;
        registry.add("shop.inventory.service.base-url", () -> started.base);
        registry.add("shop.inventory.service.app-key", () -> started.appKey);
        registry.add("shop.inventory.service.app-secret", () -> started.appSecret);
    }

    static FoodInventoryService get() {
        return current;
    }

    private FoodInventoryService(String root) throws IOException {
        String jar = System.getenv("FOOD_INVENTORY_SVC_JAR");
        if (jar == null || !Files.isRegularFile(Path.of(jar))) {
            throw new IllegalStateException("要先在独立仓库 ../inventory 打包，并把 FOOD_INVENTORY_SVC_JAR 指到"
                    + " inventory-svc-*-exec.jar（~/.m2 里的那份可能是旧代码，不要用）");
        }
        int port;
        try (var free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        base = "http://127.0.0.1:" + port;
        String ledger = recreate(root, "_inv");
        String secret = recreate(root, "_sec");
        sql = new JdbcTemplate(new DriverManagerDataSource(ledger, user(), password()));
        File log = File.createTempFile("food-inventory-svc-", ".log");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx512m", "-jar", jar).redirectErrorStream(true).redirectOutput(log);
        builder.environment().putAll(Map.ofEntries(
                Map.entry("SERVER_PORT", String.valueOf(port)),
                Map.entry("INVENTORY_INSTANCE_CODE", "SHOP"),
                Map.entry("INVENTORY_INSTANCE_ALLOWED_SYSTEMS", "SHOP"),
                Map.entry("INVENTORY_DATASOURCE_URL", ledger),
                Map.entry("INVENTORY_DATASOURCE_USERNAME", user()),
                Map.entry("INVENTORY_DATASOURCE_PASSWORD", password()),
                Map.entry("INVENTORY_SECRET_ENV", "SANDBOX"),
                Map.entry("INVENTORY_SECRET_DATASOURCE_URL", secret),
                Map.entry("INVENTORY_SECRET_DATASOURCE_USERNAME", user()),
                Map.entry("INVENTORY_SECRET_DATASOURCE_PASSWORD", password()),
                Map.entry("INVENTORY_SECRET_FLYWAYENABLED", "true"),
                Map.entry("INVENTORY_ADMIN_TOKEN", adminToken)));
        process = builder.start();
        Runtime.getRuntime().addShutdownHook(new Thread(process::destroy));
        awaitHealthy(log);
        onboard();
    }

    private void awaitHealthy(File log) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (System.nanoTime() < deadline && process.isAlive()) {
            try {
                var health = HTTP.send(HttpRequest.newBuilder(URI.create(base + "/actuator/health")).build(),
                        HttpResponse.BodyHandlers.ofString());
                if (health.statusCode() == 200) return;
            } catch (IOException notYet) {
                // 端口还没开
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            sleep();
        }
        process.destroy();
        throw new IllegalStateException("库存服务没有就绪，日志：" + log);
    }

    private static void sleep() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 与 deploy/ume/inventory-svc-shop/03-onboard-81.sh 同三步 */
    private void onboard() throws IOException {
        String admin = "/api/inventory/admin/v1";
        var issued = send("POST", admin + "/systems/SHOP/credentials",
                Map.of("name", "food-native", "capabilities", CAPABILITIES), true);
        appKey = issued.path("appKey").asString();
        appSecret = issued.path("appSecret").asString();
        String owner = send("POST", admin + "/owners",
                Map.of("systemCode", "SHOP", "externalRef", ENTITY, "name", "native merchant"), true)
                .path("ownerId").asString();
        var profile = JSON.readTree(Files.readString(
                Path.of("../../deploy/ume/inventory-svc-shop/profile-shop.json")));
        // 线上那份只开了 RESERVATION；餐饮按配方预留、扣料走精确库存接口，没有 PRODUCTION 一律 403
        ((ObjectNode) profile).set("capabilities", JSON.valueToTree(CAPABILITIES));
        send("PUT", admin + "/owners/" + owner + "/profile",
                Map.of("profile", profile, "reason", "native fixture"), true);
    }

    /** 建物料（重复建同一个 SKU 只更新名称），返回物料号 */
    String upsertItem(String entity, String sku, String name, String unit) {
        requireFixtureEntity(entity);
        return send("PUT", "/api/inventory/v1/items/by-ref/" + sku,
                Map.of("name", name, "baseUom", unit, "trackingMode", "QUANTITY"), false).path("itemId").asString();
    }

    /** 门店采购入库并过账 */
    void receive(String entity, String store, String item, int qty) {
        requireFixtureEntity(entity);
        String inbounds = "/api/inventory/v1/console/docs/inbounds";
        String no = send("POST", inbounds + "?storeRef=" + store,
                Map.of("sourceType", "PURCHASE", "remark", "native",
                        "lines", List.of(Map.of("itemId", item, "qty", qty, "unitCostMinor", 100))), false)
                .path("no").asString();
        send("POST", inbounds + "/" + no + "/post", Map.of(), false);
    }

    /** 接口没有这个标记；称重物料要它才能扣小数量 */
    void markWeighed(String item) {
        sql.update("UPDATE inv_item SET weighed=1 WHERE item_id=?", item);
    }

    /** 没建过返回 null */
    String itemIdOf(String entity, String sku) {
        requireFixtureEntity(entity);
        return itemIdOfSku(sku);
    }

    String itemIdOfSku(String sku) {
        return sql.queryForList("SELECT item_id FROM inv_item WHERE external_ref=?",
                String.class, sku).stream().findFirst().orElse(null);
    }

    String ownerIdOf(String entity) {
        return sql.queryForObject("SELECT owner_id FROM inv_owner WHERE external_ref=?", String.class, entity);
    }

    /** 门店实际扣账的库位：库位可以指向货源仓 */
    String stockLocationOf(String entity, String store) {
        return sql.queryForObject("SELECT COALESCE(source_location_id,location_id) FROM inv_location"
                + " WHERE owner_id=? AND external_ref=?", String.class, ownerIdOf(entity), store);
    }

    /** 只用来核对账本 */
    JdbcTemplate sql() {
        return sql;
    }

    private JsonNode send(String method, String path, Object body, boolean admin) {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json").header("X-Inventory-Actor", "native-fixture")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (admin) request.header("X-Inventory-Admin-Token", adminToken);
        else request.header("Authorization", "Bearer " + appKey + ":" + appSecret)
                .header("X-Inventory-Owner-Ref", ENTITY).header("Idempotency-Key", UUID.randomUUID().toString());
        try {
            var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException(method + " " + path + " → " + response.statusCode() + " "
                        + response.body());
            }
            return response.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException(method + " " + path, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void requireFixtureEntity(String entity) {
        if (!ENTITY.equals(entity)) throw new IllegalArgumentException("只给 " + ENTITY + " 开了账本");
    }

    /** root 已由 FoodEmbeddedStartupIT 校验过只会是本机的一次性库 */
    private static String recreate(String root, String suffix) {
        String url = root + suffix;
        String name = url.substring(url.lastIndexOf('/') + 1);
        var admin = new JdbcTemplate(new DriverManagerDataSource(root + OPTIONS, user(), password()));
        admin.execute("DROP DATABASE IF EXISTS `" + name + "`");
        admin.execute("CREATE DATABASE `" + name + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        return url + OPTIONS;
    }

    private static String user() {
        return System.getenv().getOrDefault("FOOD_HOST_SMOKE_DB_USER", "root");
    }

    private static String password() {
        return System.getenv().getOrDefault("FOOD_HOST_SMOKE_DB_PASSWORD", "");
    }
}
