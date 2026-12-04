package ai.neargo.inventory.svc;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.CircuitBreaker;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryConsole;
import ai.neargo.inventory.client.InventoryConsoleApi;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.inventory.client.InventoryReservationApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.client.InventoryStockApi;
import ai.neargo.inventory.domain.service.OpenApiCredentialService;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockMvcClientHttpRequestFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TDD-进销存独立服务与多业态 §2.31：按订单号的库存轨迹（AC-31.1 / AC-31.2）与开放接口凭证的系统级校验、吊销
 * （AC-31.3 / AC-31.4）。传输走 MockMvc，客户端的错误解码是真的。
 */
@SpringBootTest(properties = {
        "inventory.flyway-locations=classpath:db/inventory-h2",
        "inventory.datasource.url=jdbc:h2:mem:inv_trace_open;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "inventory.datasource.username=sa",
        "inventory.datasource.password=",
        "inventory.instance.code=SHOP",
        "inventory.instance.allowed-systems=SHOP",
        "inventory.admin.token=admin-test-token"})
@ExtendWith(OutputCaptureExtension.class)
class OrderTraceAndOpenCredentialFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path PROFILE = Path.of("../inventory-domain/src/test/resources/profiles/shop.json");

    @Autowired WebApplicationContext context;
    @Autowired List<FilterRegistrationBean<?>> filters;
    @Autowired @Qualifier("invDataSource") DataSource invDataSource;

    MockMvc mvc;
    JdbcTemplate sql;
    InventoryClient client;
    String merchant;
    String owner;
    String ownerBearer;

    @BeforeEach
    void setUp() throws Exception {
        var builder = MockMvcBuilders.webAppContextSetup(context);
        filters.forEach(f -> builder.addFilters(f.getFilter()));
        mvc = builder.build();
        sql = new JdbcTemplate(invDataSource);
        merchant = "M" + UUID.randomUUID().toString().substring(0, 8);
        owner = open("SHOP", merchant);
        ownerBearer = credential("/api/inventory/admin/v1/owners/" + owner + "/credentials");
        String item = field(write(put("/api/inventory/v1/items/by-ref/SKU-9").content("{\"name\":\"茶\"}")), "itemId");
        String wh = field(write(post("/api/inventory/v1/warehouses").content("{\"name\":\"门店\"}")), "locationId");
        sql.update("update inv_location set external_ref = 'STORE-1' where location_id = ?", wh);
        String in = field(write(post("/api/inventory/v1/inbounds").content(
                "{\"locationId\":\"%s\",\"purpose\":\"PURCHASE\",\"lines\":[{\"itemId\":\"%s\",\"qty\":5}]}"
                        .formatted(wh, item))), "docNo");
        write(post("/api/inventory/v1/inbounds/" + in + "/post")).andExpect(status().isOk());
        client = client(credential("/api/inventory/admin/v1/systems/SHOP/credentials"));
    }

    @Test
    @DisplayName("★★★ AC-31.1/31.2：按订单号查轨迹 —— 账本内只看这本账，系统级只看本系统；结构与内嵌相同")
    void orderTraceIsScopedToTheOwnerOrTheSystem() throws Exception {
        String ref = "ORD-" + UUID.randomUUID().toString().substring(0, 8);
        InventoryReservationClient reservations = client.reservations();
        reservations.reserve(merchant, "SYSTEM:order", new InventoryReservationApi.Reserve(ref,
                List.of(new InventoryReservationApi.Line(null, null, "SKU-9", "STORE-1", 2, "F-" + ref)), 900, 2));
        reservations.allocatePaidByRef("SYSTEM:order", ref);
        String outbound = reservations.issueByFulfillment("SYSTEM:order", "F-" + ref);
        // 同一单号：本系统另一本账、别的系统的一本账上也有（同库）
        String sibling = open("SHOP", "M" + UUID.randomUUID().toString().substring(0, 8));
        String foreign = open("SHAREHUB", "K" + UUID.randomUUID().toString().substring(0, 8));
        for (String other : List.of(sibling, foreign)) {
            sql.update("insert into inv_reservation (reservation_id, owner_id, external_ref, status, lifecycle_version,"
                    + " expires_at) values (?, ?, ?, 'HELD', 2, ?)", "RS-" + other, other, ref,
                    java.time.LocalDateTime.now().plusHours(1));
        }

        JsonNode mine = client.owner(merchant, null, "STAFF:E1").orderTrace(ref);
        assertThat(mine.get("orderNo").asString()).isEqualTo(ref);
        assertThat(mine.get("reservations")).hasSize(1);
        JsonNode reservation = mine.get("reservations").get(0);
        assertThat(reservation.get("ownerId").asString()).isEqualTo(owner);
        JsonNode line = reservation.get("lines").get(0);
        assertThat(line.get("fulfillmentRef").asString()).isEqualTo("F-" + ref);
        assertThat(line.get("issuedQty").asInt()).isEqualTo(2);
        assertThat(line.get("outboundNo").asString()).isEqualTo(outbound);
        assertThat(line.get("issueLedger")).singleElement()
                .satisfies(l -> assertThat(l.get("qtyDelta").asInt()).isEqualTo(-2));
        assertThat(line.get("returns")).isEmpty();
        assertThat(mine.get("syncEvents")).isEmpty();

        JsonNode across = client.orderTraceAcross(ref);
        assertThat(across.get("reservations").findValuesAsString("ownerId")).containsExactlyInAnyOrder(owner, sibling);
        assertThat(client.orderTraceAcross("ORD-NONE").get("reservations")).isEmpty();
        // 系统级只认系统凭证
        mvc.perform(get("/api/inventory/v1/system/reservations/" + ref + "/trace").header("Authorization", ownerBearer))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("★★★ AC-31.3/31.4：开放凭证系统级校验回商家号；范围不够 / 钥匙不对 / 账不归服务写都是同一个 401；吊销只吊本系统的；密钥不进日志")
    void openCredentialsAreVerifiedAndRevokedBySystem(CapturedOutput output) {
        InventoryConsole ops = client.reservations().console(merchant, "OPS1");
        var issued = ops.post("/platform/credentials", Map.of("name", "erp", "scopes", "read"),
                OpenApiCredentialService.Issued.class);

        assertThat(client.verifyOpenCredential(issued.appKey(), issued.appSecret(), "read").ownerRef())
                .isEqualTo(merchant);
        assertError(() -> client.verifyOpenCredential(issued.appKey(), issued.appSecret(), "stock:sync"),
                InventoryError.UNAUTHORIZED);
        assertError(() -> client.verifyOpenCredential(issued.appKey(), "wrong", "read"), InventoryError.UNAUTHORIZED);
        assertError(() -> client.verifyOpenCredential(null, null, "read"), InventoryError.UNAUTHORIZED);
        assertError(() -> client.verifyOpenCredential(issued.appKey(), issued.appSecret(), "service"),
                InventoryError.BAD_REQUEST);
        sql.update("update inv_owner set write_authority = 'EMBEDDED' where owner_id = ?", owner);
        assertError(() -> client.verifyOpenCredential(issued.appKey(), issued.appSecret(), "read"),
                InventoryError.UNAUTHORIZED);
        assertError(() -> client.revokeOpenCredential(issued.credentialId()), InventoryError.NOT_FOUND);
        sql.update("update inv_owner set write_authority = 'SVC' where owner_id = ?", owner);

        assertError(() -> client.revokeOpenCredential("AK-NOT-MINE"), InventoryError.NOT_FOUND);
        client.revokeOpenCredential(issued.credentialId());
        assertError(() -> client.verifyOpenCredential(issued.appKey(), issued.appSecret(), "read"),
                InventoryError.UNAUTHORIZED);
        List<Map<String, Object>> listed = ops.get("/platform/credentials", InventoryConsole.params(),
                new TypeReference<>() { });
        assertThat(listed).filteredOn(m -> issued.credentialId().equals(m.get("credentialId"))).singleElement()
                .satisfies(m -> assertThat(m.get("status")).isEqualTo("REVOKED"));

        assertThat(output.getAll()).doesNotContain(issued.appSecret());
    }

    private static void assertError(Runnable call, InventoryError error) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(InventoryException.class,
                e -> assertThat(e.error()).isEqualTo(error));
    }

    private InventoryClient client(String bearer) {
        RestClient rest = RestClient.builder()
                .requestFactory(new MockMvcClientHttpRequestFactory(mvc))
                .baseUrl("http://inventory.test")
                .defaultHeader("Authorization", bearer)
                .requestInterceptor(InventoryReservationClient::decodeErrors)
                .defaultStatusHandler(s -> !s.is2xxSuccessful(), (req, res) -> {
                    throw new ServiceCallException(CallOutcome.REMOTE_ERROR, "inventory", res.getStatusCode().value(),
                            "inventory " + res.getStatusCode().value());
                })
                .build();
        HttpServiceProxyFactory proxies = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(rest)).build();
        return InventoryClient.of(proxies.createClient(InventoryHostApi.class),
                InventoryReservationClient.of(proxies.createClient(InventoryReservationApi.class),
                        proxies.createClient(InventoryStockApi.class), proxies.createClient(InventoryConsoleApi.class),
                        new CircuitBreaker(50, Duration.ofSeconds(10), Clock.systemUTC())));
    }

    private String open(String system, String ref) throws Exception {
        String id = field(admin(post("/api/inventory/admin/v1/owners").content(
                "{\"systemCode\":\"%s\",\"externalRef\":\"%s\",\"name\":\"n\"}".formatted(system, ref))), "ownerId");
        admin(put("/api/inventory/admin/v1/owners/" + id + "/profile")
                .content("{\"profile\":" + Files.readString(PROFILE) + ",\"reason\":\"init\"}"))
                .andExpect(status().isOk());
        return id;
    }

    private String credential(String path) throws Exception {
        JsonNode issued = JSON.readTree(admin(post(path).content("{\"name\":\"app\"}")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        return "Bearer " + issued.get("appKey").asString() + ":" + issued.get("appSecret").asString();
    }

    private ResultActions write(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON).header("Authorization", ownerBearer)
                .header("Idempotency-Key", "K-" + UUID.randomUUID()).header("X-Inventory-Actor", "STAFF:E1"));
    }

    private ResultActions admin(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON)
                .header("X-Inventory-Admin-Token", "admin-test-token").header("X-Inventory-Actor", "OPS:test"));
    }

    private static String field(ResultActions r, String name) throws Exception {
        return JSON.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get(name).asString();
    }
}
