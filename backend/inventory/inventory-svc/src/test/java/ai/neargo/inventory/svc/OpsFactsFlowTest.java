package ai.neargo.inventory.svc;

import ai.neargo.inventory.client.CircuitBreaker;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.inventory.client.InventoryHostApi.InLine;
import ai.neargo.inventory.client.InventoryHostApi.InboundCreate;
import ai.neargo.inventory.client.InventoryHostApi.ItemSpec;
import ai.neargo.inventory.client.InventoryHostApi.OutLine;
import ai.neargo.inventory.client.InventoryHostApi.OutboundCreate;
import ai.neargo.inventory.client.InventoryHostApi.WarehouseCreate;
import ai.neargo.inventory.client.InventoryReservationApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockMvcClientHttpRequestFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** TDD-进销存独立服务与多业态 §2.33 AC-33.5～AC-33.7：报表事实、单本账概况、系统级健康扫描（经统一客户端）。 */
@SpringBootTest(properties = {
        "inventory.flyway-locations=classpath:db/inventory-h2",
        "inventory.datasource.url=jdbc:h2:mem:inv_ops_facts;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "inventory.datasource.username=sa",
        "inventory.datasource.password=",
        "inventory.instance.code=TEST",
        "inventory.instance.allowed-systems=SHOP",
        "inventory.admin.token=admin-test-token"})
class OpsFactsFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired WebApplicationContext context;
    @Autowired List<FilterRegistrationBean<?>> filters;

    MockMvc mvc;
    InventoryClient client;
    InventoryClient.Session shop;
    String entity;

    @BeforeEach
    void setUp() throws Exception {
        var builder = MockMvcBuilders.webAppContextSetup(context);
        filters.forEach(f -> builder.addFilters(f.getFilter()));
        mvc = builder.build();
        entity = "M" + UUID.randomUUID().toString().substring(0, 8);
        open(entity);
        client = client(systemCredential());
        shop = client.owner(entity, null, "SYSTEM");
        shop.createWarehouse(k(), new WarehouseCreate("一号店", "S1", null));
        shop.upsertItem(k(), "SKU-A", new ItemSpec("茶", "PCS", null, null, null, null));
        shop.upsertItem(k(), "SKU-Z", new ItemSpec("杯", "PCS", null, null, null, null));
        inbound("SKU-A", 5);
        inbound("SKU-Z", 1);
        String out = shop.createOutbound(k(), new OutboundCreate(null, "S1", "SALE", null, Map.of(), null,
                List.of(new OutLine(null, "SKU-Z", 1, null)), null));
        shop.postOutbound(k(), out);
        shop.itemState(k(), "SKU-Z", "ON_SALE", null);
    }

    @Test
    @DisplayName("★★★ AC-33.5：报表事实按门店出货库位、按区间给流水；区间含此刻带当前余额与单位；超过上限标截断")
    void reportFacts() {
        Instant now = Instant.now();
        InventoryHostApi.ReportFacts today = shop.reportFacts("S1", now.minusSeconds(3600), now.plusSeconds(3600), 100);
        assertThat(today.locationId()).isNotNull();
        assertThat(today.ledger()).extracting(InventoryHostApi.LedgerRow::docKind).containsExactly("IN", "IN", "OUT");
        assertThat(today.ledger().get(0).qtyDelta()).isEqualByComparingTo(BigDecimal.valueOf(5));
        assertThat(today.balances()).hasSize(2);
        assertThat(today.baseUom()).containsValue("PCS").hasSize(2);
        assertThat(today.truncated()).isFalse();

        InventoryHostApi.ReportFacts past = shop.reportFacts("S1", now.minusSeconds(3 * 86400),
                now.minusSeconds(2 * 86400), 100);
        assertThat(past.ledger()).isEmpty();
        assertThat(past.balances()).as("区间不含此刻：不给当前余额").isNull();

        assertThat(shop.reportFacts("S1", now.minusSeconds(3600), now.plusSeconds(3600), 3).truncated()).isTrue();
        assertThat(shop.reportFacts("NOPE", now.minusSeconds(3600), now.plusSeconds(3600), 100).locationId())
                .as("门店没有库位").isNull();
    }

    @Test
    @DisplayName("★★ AC-33.5：也可按业务日区间问（日界按 InvBusinessDay）")
    void reportFactsByBusinessDay() throws Exception {
        String bearer = ownerCredential();
        String today = java.time.LocalDate.now(java.time.ZoneOffset.ofHours(8)).toString();
        JsonNode r = JSON.readTree(mvc.perform(get("/api/inventory/v1/report-facts?storeRef=S1&fromDay=" + today
                        + "&toDay=" + today).header("Authorization", bearer)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
        assertThat(r.get("ledger")).hasSize(3);
        assertThat(r.get("balances")).hasSize(2);
        mvc.perform(get("/api/inventory/v1/report-facts?storeRef=S1").header("Authorization", bearer))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("★★ AC-33.6：单本账概况 —— 物料数、流水笔数与最近一笔")
    void digest() {
        InventoryHostApi.Digest d = shop.digest();
        assertThat(d.itemCount()).isEqualTo(2);
        assertThat(d.ledgerCount()).isEqualTo(3);
        assertThat(d.lastLedgerAt()).isNotNull();
    }

    @Test
    @DisplayName("★★★ AC-33.7：系统级健康扫描 —— 零库存且来源在售的列出，带账本宿主编号与物料编号；按类筛")
    void health() {
        List<InventoryHostApi.HealthRow> rows = client.health(null, 100);
        assertThat(rows).anySatisfy(r -> {
            assertThat(r.kind()).isEqualTo("ZERO_ON_SALE");
            assertThat(r.ownerRef()).isEqualTo(entity);
            assertThat(r.itemRef()).isEqualTo("SKU-Z");
        });
        assertThat(rows).noneMatch(r -> "SKU-A".equals(r.itemRef()));
        assertThat(client.health("NEGATIVE", 100)).noneMatch(r -> entity.equals(r.ownerRef()));
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private void inbound(String sku, int qty) {
        String in = shop.createInbound(k(), new InboundCreate(null, "S1", "PURCHASE", null, null, null, null,
                List.of(new InLine(null, sku, qty, null, null))));
        shop.postInbound(k(), in);
    }

    private static String k() {
        return "K-" + UUID.randomUUID();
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
        CircuitBreaker breaker = new CircuitBreaker(5, Duration.ofSeconds(10), Clock.systemUTC());
        return InventoryClient.of(proxies.createClient(InventoryHostApi.class),
                InventoryReservationClient.of(proxies.createClient(InventoryReservationApi.class), breaker));
    }

    private String ownerId;

    private void open(String ref) throws Exception {
        String profile = Files.readString(Path.of("../inventory-domain/src/test/resources/profiles/shop.json"));
        ownerId = field(admin(post("/api/inventory/admin/v1/owners").content(
                "{\"systemCode\":\"SHOP\",\"externalType\":\"ENTITY\",\"externalRef\":\"%s\",\"name\":\"n\"}"
                        .formatted(ref))), "ownerId");
        admin(put("/api/inventory/admin/v1/owners/" + ownerId + "/profile")
                .content("{\"profile\":" + profile + ",\"reason\":\"init\"}")).andExpect(status().isOk());
    }

    private String systemCredential() throws Exception {
        return bearer(admin(post("/api/inventory/admin/v1/systems/SHOP/credentials").content("{\"name\":\"app\"}")));
    }

    private String ownerCredential() throws Exception {
        return bearer(admin(post("/api/inventory/admin/v1/owners/" + ownerId + "/credentials")
                .content("{\"name\":\"app\"}")));
    }

    private static String bearer(ResultActions r) throws Exception {
        JsonNode issued = JSON.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        return "Bearer " + issued.get("appKey").asString() + ":" + issued.get("appSecret").asString();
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
