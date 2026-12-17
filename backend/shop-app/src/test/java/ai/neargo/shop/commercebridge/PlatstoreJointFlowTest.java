package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.shop.common.OtpStore;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

/**
 * The whole application against a real platstore process, over HTTP in both directions. Needs SHOP_TEST_DB=mysql and
 * platstore's JointServerTest running: JOINT_PORT is platstore, JOINT_HOST_PORT this server, JOINT_STOP stops platstore.
 * With JOINT_NACOS set it uses a deployed instance instead, and whoever runs it stops that one when JOINT_STOP appears.
 */
@EnabledIfEnvironmentVariable(named = "JOINT_PORT", matches = "\\d+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
    "server.address=127.0.0.1",
    "shop.auth.token-store=db",
    "shop.sms.stub=true",
    "shop.capabilities.plan-confirmation=true",
    "commerce.enabled=true",
    "commerce.store-creation.enabled=true",
    "commerce.access.active-key-id=test",
    "commerce.access.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "commerce.catalog.enabled=true",
    "commerce.mall.enabled=true",
    "commerce.mall.http.enabled=true",
    "commerce.mall.http.buyer.enabled=true",
    "commerce.mall.http.operator.enabled=true",
    "commerce.mall.payment.enabled=true",
    "commerce.mall.offline.enabled=true",
    "shop.commerce.mall.gateway-signing-key=joint-gateway-signing-key-0123456789abcdef",
    "shop.commerce.mall.host-signing-key=joint-host-signing-key-0123456789abcdef00",
    "spring.autoconfigure.exclude=ai.neargo.common.security.SecurityAutoConfiguration,"
        + "ai.neargo.common.security.SessionStoreAutoConfiguration,ai.neargo.common.data.DataAutoConfiguration"
})
@ActiveProfiles("test")
class PlatstoreJointFlowTest {
    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry properties) {
        properties.add("server.port", () -> System.getenv("JOINT_HOST_PORT"));
        if (System.getenv("JOINT_NACOS") == null) {
            properties.add("shop.services.targets.PLATSTORE", () -> "http://127.0.0.1:" + System.getenv("JOINT_PORT"));
            return;
        }
        // A deployed instance: found through Nacos, with the keys it was deployed with.
        properties.add("shop.nacos.enabled", () -> "true");
        properties.add("shop.nacos.register.enabled", () -> "false");
        properties.add("shop.nacos.discovery.services.PLATSTORE", () -> "platstore");
        properties.add("shop.nacos.server-addr", () -> System.getenv("JOINT_NACOS"));
        for (String name : List.of("GROUP", "NAMESPACE", "USERNAME", "PASSWORD"))
            properties.add("shop.nacos." + name.toLowerCase(Locale.ROOT), () -> System.getenv("SHOP_NACOS_" + name));
        properties.add("shop.commerce.mall.gateway-signing-key", () -> System.getenv("PLATSTORE_GATEWAY_SIGNING_KEY"));
        properties.add("shop.commerce.mall.host-signing-key", () -> System.getenv("PLATSTORE_TRADE_HOST_SIGNING_KEY"));
    }

    record Reply(int status, JsonNode body) {
        JsonNode ok() {
            assertEquals(200, status, () -> body.toString());
            assertEquals(0, body.path("code").asInt(-1), () -> body.toString());
            return body.get("data");
        }
    }

    private final HttpClient http = HttpClient.newHttpClient();
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OtpStore otp;

    @Test
    void newStoreBuysTheFreePlanThroughPlatstoreAndKeepsItsRightsAfterPlatstoreStops() throws Exception {
        jdbc.execute("DROP TABLE mch_store_end_grant");
        AccessMysqlFixture.grantTables(jdbc);
        // Later platform migrations that the shared test schema does not carry yet.
        jdbc.execute("ALTER TABLE mch_entity ADD COLUMN invoice_usage VARCHAR(24) NULL");

        String phone = "15965020202";
        post("/biz/auth/otp/send", null, null, Map.of("phone", phone));
        String token = post("/biz/auth/login", null, null, Map.of("grantType", "PHONE_OTP", "principal", phone,
                "agreed", true, "credential", otp.peek(phone).orElseThrow())).ok().get("token").asString();

        // Types, plans and the new store all come from or go to platstore.
        assertEquals("RETAIL", get("/biz/business-types", token, null).ok().get(0).get("businessTypeCode").asString());
        assertFalse(get("/biz/business-types/RETAIL/plans", token, null).ok().get("plans").isEmpty());
        var created = post("/biz/merchant/store-openings", token, null, Map.of("requestNo", "JOINT-1",
                "fields", Map.of("storeName", "Joint", "businessTypeCode", "RETAIL"))).ok();
        String store = created.get("storeNo").asString();
        assertTrue(count("SELECT COUNT(*) FROM mch_store_end_grant WHERE store_no=?", store) > 0,
                "platstore called back and the free rights are in the host database");
        // The store guard admits a store that is not open yet to the mall only, as it did with the embedded mall.
        assertEquals("STORE_DISABLED", get("/biz/store/context?storeNo=" + store, token, store).body().get("msg").asString());

        String shop = "/biz/stores/" + store + "/mall";
        var products = get(shop + "/products", token, store).ok();
        assertFalse(products.get("products").isEmpty(), products::toString);
        var sku = products.get("products").get(0).get("skus").get(0);
        var quote = post(shop + "/quotes", token, store, Map.of("currency", "TWD", "lines",
                List.of(Map.of("skuVersionNo", sku.get("sku").get("skuVersionNo").asString(), "quantity", 1)))).ok();
        var order = Map.of("quoteNo", quote.get("quoteNo").asString(), "requestNo", "r1");
        var placed = post(shop + "/orders", token, store, order).ok();
        assertTrue(placed.get("subscription").get("planConfirmed").asBoolean(), placed::toString);
        assertEquals(placed.get("orderNo"), post(shop + "/orders", token, store, order).ok().get("orderNo"));
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM mch_store WHERE store_no=?", String.class, store));
        assertTrue(get("/biz/store/context?storeNo=" + store, token, store).ok().get("subscription").get("planConfirmed").asBoolean());
        get("/biz/stores/" + store + "/features", token, store).ok();
        get("/biz/store/plan-status?storeNo=" + store, token, store).ok();

        // Operator pages.
        String ops = post("/ops/auth/login", null, null, Map.of("username", "admin", "password", "admin123")).ok().get("token").asString();
        var found = get("/ops/platform-mall/orders?orderNo=" + placed.get("orderNo").asString(), ops, null).ok();
        assertEquals(1, found.get("items").size(), found::toString);
        get("/ops/platform-mall/claims", ops, null).ok();
        assertEquals(1, get("/ops/business-types", ops, null).ok().size());
        get("/ops/biz-mall/categories", ops, null).ok();
        get("/ops/biz-mall/orders/" + placed.get("orderNo").asString() + "?storeNo=" + store, ops, null).ok();
        get("/ops/stores/" + store + "/subscription", ops, null).ok();
        assertFalse(get("/ops/merchants/store-industries", ops, null).ok().isNull());

        // platstore goes away: what was bought keeps working, everything that needs the mall says so.
        Files.createFile(Path.of(System.getenv("JOINT_STOP")));
        for (int i = 0; i < 100 && get(shop + "/products", token, store).status() == 200; i++) Thread.sleep(200);
        assertEquals(503, get(shop + "/products", token, store).status());
        assertEquals(503, get("/biz/stores/" + store + "/subscription", token, store).status());
        assertEquals(503, get("/ops/platform-mall/orders", ops, null).status());
        assertEquals("RETAIL", get("/biz/business-types", token, null).ok().get(0).get("businessTypeCode").asString());
        var offline = get("/biz/store/context?storeNo=" + store, token, store).ok();
        assertTrue(offline.get("subscription").isNull());
        assertFalse(offline.get("entitlements").get("items").isEmpty());
        get("/biz/stores/" + store + "/features", token, store).ok();
        var second = post("/biz/merchant/store-openings", token, null, Map.of("requestNo", "JOINT-2",
                "entityNo", offline.get("entityNo").asString(), "sourceStoreNo", store,
                "fields", Map.of("storeName", "Second", "businessTypeCode", "RETAIL"))).ok();
        assertNotEquals(store, second.get("storeNo").asString());
    }

    private int count(String sql, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Integer.class, args));
    }

    private Reply get(String path, String token, String store) throws Exception {
        return send("GET", path, token, store, null);
    }

    private Reply post(String path, String token, String store, Object body) throws Exception {
        return send("POST", path, token, store, body);
    }

    private Reply send(String method, String path, String token, String store, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + System.getenv("JOINT_HOST_PORT") + path))
                .timeout(Duration.ofSeconds(60)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (store != null) request.header("X-Store-No", store);
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), json.readTree(response.body()));
    }
}
