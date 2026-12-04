package ai.neargo.inventory.svc;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.CircuitBreaker;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.inventory.client.InventoryHostApi.InLine;
import ai.neargo.inventory.client.InventoryHostApi.InboundCreate;
import ai.neargo.inventory.client.InventoryHostApi.ItemSpec;
import ai.neargo.inventory.client.InventoryHostApi.RetentionExpect;
import ai.neargo.inventory.client.InventoryHostApi.RetentionIssued;
import ai.neargo.inventory.client.InventoryHostApi.RetentionRetain;
import ai.neargo.inventory.client.InventoryHostApi.WarehouseCreate;
import ai.neargo.inventory.client.InventoryReservationApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.domain.entity.InvLedger;
import ai.neargo.inventory.domain.entity.InvOutboundLine;
import ai.neargo.inventory.domain.entity.InvOutboundOrder;
import ai.neargo.inventory.domain.entity.InvReservation;
import ai.neargo.inventory.domain.entity.InvReservationLine;
import ai.neargo.inventory.domain.entity.InvStockBalance;
import ai.neargo.inventory.domain.mapper.InventoryMappers.BalanceMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.LedgerMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundOrderMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ReservationLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ReservationMapper;
import ai.neargo.inventory.domain.policy.ExecutionStockRetentionSchemaVerifier;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TDD-进销存独立服务与多业态 §2.33 AC-33.1～AC-33.4：美业执行留存的库存一侧经统一客户端。
 * H2 没有 V17 的触发器与校验，留存表按 V17 列形建（{@code execution-retention-h2.sql}），安装校验打桩为已安装。
 */
@SpringBootTest(properties = {
        "inventory.flyway-locations=classpath:db/inventory-h2",
        "inventory.datasource.url=jdbc:h2:mem:inv_exec_retention;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "inventory.datasource.username=sa",
        "inventory.datasource.password=",
        "inventory.instance.code=TEST",
        "inventory.instance.allowed-systems=SHOP",
        "inventory.admin.token=admin-test-token"})
/* public：H2 的 UTC_TIMESTAMP 别名要能反射到 utcTimestamp */
public class ExecutionRetentionFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired WebApplicationContext context;
    @Autowired List<FilterRegistrationBean<?>> filters;
    @Autowired @Qualifier("invDataSource") DataSource dataSource;
    @Autowired ReservationMapper reservations;
    @Autowired ReservationLineMapper reservationLines;
    @Autowired BalanceMapper balances;
    @Autowired OutboundOrderMapper outbounds;
    @Autowired OutboundLineMapper outboundLines;
    @Autowired LedgerMapper ledger;
    @MockitoBean ExecutionStockRetentionSchemaVerifier schema;

    MockMvc mvc;
    InventoryClient.Session shop;
    String entity;
    String ownerId;
    String itemId;
    String locationId;

    @BeforeEach
    void setUp() throws Exception {
        var builder = MockMvcBuilders.webAppContextSetup(context);
        filters.forEach(f -> builder.addFilters(f.getFilter()));
        mvc = builder.build();
        try (Connection c = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("execution-retention-h2.sql"));
            c.createStatement().execute("CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP FOR '"
                    + ExecutionRetentionFlowTest.class.getName() + ".utcTimestamp'");
        }
        when(schema.installation()).thenReturn(ExecutionStockRetentionSchemaVerifier.Installation.INSTALLED);
        entity = "M" + UUID.randomUUID().toString().substring(0, 8);
        open(entity);
        shop = client(systemCredential()).owner(entity, null, "SYSTEM");
        locationId = shop.createWarehouse(k(), new WarehouseCreate("一号店", "S1", null));
        itemId = shop.upsertItem(k(), "SKU-A", new ItemSpec("护理液", "PCS", null, null, null, null));
        shop.postInbound(k(), shop.createInbound(k(), new InboundCreate(null, "S1", "PURCHASE", null, null, null,
                null, List.of(new InLine(null, "SKU-A", 5, null, null)))));
    }

    public static java.sql.Timestamp utcTimestamp(int precision) {
        return java.sql.Timestamp.valueOf(LocalDateTime.now(java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("★★★ AC-33.1/33.2：已分配的原单 —— 观察给事实与摘要；摘要对得上才写留存头与逐行链接；重放原样回，不重复写")
    void retainAllocatedOriginal() {
        String order = seedAllocated(2);
        RetentionExpect expect = expect(order, "C1", "EX1");

        JsonNode first = shop.retentionObserve(expect);
        assertThat(first.path("installation").asString()).isEqualTo("INSTALLED");
        assertThat(first.path("conflict").isNull()).isTrue();
        assertThat(first.at("/facts/disposition").asString()).isEqualTo("ALLOCATED");
        assertThat(first.at("/facts/lines/0/originalQty").asInt()).isEqualTo(2);
        assertThat(first.path("claim").isNull()).isTrue();
        String digest = first.path("factsDigest").asString();
        long lineId = first.at("/facts/lines/0/originalLineId").asLong();

        JsonNode stale = shop.retentionRetain(k(), new RetentionRetain(expect, "0".repeat(64), claim("C1", "EX1"),
                Map.of(lineId, "[\"row\"]")));
        assertThat(stale.path("conflict").asString()).isEqualTo("FACTS_CHANGED");
        assertThat(stale.path("claim").isNull()).isTrue();

        JsonNode retained = shop.retentionRetain(k(), new RetentionRetain(expect, digest, claim("C1", "EX1"),
                Map.of(lineId, "[\"row\"]")));
        assertThat(retained.at("/claim/state").asString()).isEqualTo("RETAINED");
        assertThat(retained.path("links")).hasSize(1);
        assertThat(retained.at("/links/0/originalRowJson").asString()).isEqualTo("[\"row\"]");
        assertThat(retained.at("/links/0/retainedDisposition").asString()).isEqualTo("ALLOCATED");

        JsonNode again = shop.retentionRetain(k(), new RetentionRetain(expect, digest, claim("C1", "EX1"),
                Map.of(lineId, "[\"row\"]")));
        assertThat(again.path("links")).hasSize(1);
        assertThat(again.at("/claim/id").asLong()).isEqualTo(retained.at("/claim/id").asLong());

        // 同一预留不得再被另一组件以同一执行号留存
        JsonNode other = shop.retentionRetain(k(), new RetentionRetain(expect(order, "C2", "EX1"), digest,
                claim("C2", "EX1"), Map.of(lineId, "[\"row\"]")));
        assertThat(other.path("conflict").asString()).isEqualTo("PERMANENT_EXECUTION_ASSOCIATION");

        // 未出库：已出库观察不记
        JsonNode issued = shop.retentionIssued(k(), new RetentionIssued(expect, digest, "[]", "a".repeat(64)));
        assertThat(issued.path("conflict").asString()).isEqualTo("ORIGINAL_NOT_CONSUMED");
    }

    @Test
    @DisplayName("★★★ AC-33.3：已出库的原单 —— 出库单、行与流水进事实；已出库观察记一次，再记必须相同")
    void recordIssuedOnConsumedOriginal() {
        String order = seedConsumed(2);
        RetentionExpect expect = expect(order, "C9", "EX9");
        JsonNode facts = shop.retentionObserve(expect);
        assertThat(facts.at("/facts/disposition").asString()).isEqualTo("CONSUMED");
        assertThat(facts.at("/facts/outbounds/0/ledger/0/quantityDelta").asInt()).isEqualTo(-2);
        String digest = facts.path("factsDigest").asString();
        long lineId = facts.at("/facts/lines/0/originalLineId").asLong();
        shop.retentionRetain(k(), new RetentionRetain(expect, digest, claim("C9", "EX9"), Map.of(lineId, "[1]")));

        JsonNode once = shop.retentionIssued(k(), new RetentionIssued(expect, digest, "[\"obs\"]", "b".repeat(64)));
        assertThat(once.at("/claim/issueObservationHash").asString()).isEqualTo("b".repeat(64));
        assertThat(once.at("/links/0/issueObservationJson").asString()).isEqualTo("[\"obs\"]");
        assertThat(shop.retentionIssued(k(), new RetentionIssued(expect, digest, "[\"obs\"]", "b".repeat(64)))
                .path("conflict").isNull()).isTrue();
        assertThat(shop.retentionIssued(k(), new RetentionIssued(expect, digest, "[\"x\"]", "c".repeat(64)))
                .path("conflict").asString()).isEqualTo("ISSUE_OBSERVATION_CONFLICT");
    }

    @Test
    @DisplayName("★★ AC-33.4：结构冲突照内嵌原因码回；没有原单 / 表没装好都明说，不写")
    void conflictsAndUnavailable() {
        String order = seedAllocated(2);
        assertThat(shop.retentionObserve(new RetentionExpect(order, "C3", entity, 1, true, "OP1", "S1", "EX3"))
                .path("conflict").asString()).isEqualTo("STOCK_NOT_WHOLE_START_READY");
        assertThat(shop.retentionObserve(new RetentionExpect(order, "C3", entity, 2, true, "OP-X", "S1", "EX3"))
                .path("conflict").asString()).isEqualTo("NATIVE_HEAD_CONFIRMATION_CONFLICT");
        assertThat(shop.retentionObserve(new RetentionExpect(order, "C3", entity, 2, true, "OP1", "S2", "EX3"))
                .path("conflict").asString()).isEqualTo("STOCK_LINE_CONFLICT");
        assertThat(shop.retentionObserve(expect("NO-ORDER", "C3", "EX3")).path("conflict").asString())
                .isEqualTo("STOCK_ORIGINAL_MISSING");

        balances.update(null, Wrappers.<InvStockBalance>lambdaUpdate().eq(InvStockBalance::getOwnerId, ownerId)
                .set(InvStockBalance::getReservedQuantity, java.math.BigDecimal.ONE));
        assertThat(shop.retentionObserve(expect(order, "C3", "EX3")).path("conflict").asString())
                .isEqualTo("RESERVED_BALANCE_UNPROTECTED");

        when(schema.installation()).thenReturn(ExecutionStockRetentionSchemaVerifier.Installation.ABSENT);
        assertThat(shop.retentionObserve(expect(order, "C3", "EX3")).path("installation").asString()).isEqualTo("ABSENT");
    }

    @Test
    @DisplayName("★ 留存命令同键重放回首次结果；体不同报幂等冲突")
    void retainIsIdempotent() {
        String order = seedAllocated(1);
        RetentionExpect expect = expect(order, "C5", "EX5");
        JsonNode facts = shop.retentionObserve(expect);
        var body = new RetentionRetain(expect, facts.path("factsDigest").asString(), claim("C5", "EX5"),
                Map.of(facts.at("/facts/lines/0/originalLineId").asLong(), "[1]"));
        String key = k();
        shop.retentionRetain(key, body);
        assertThat(shop.retentionRetain(key, body).at("/claim/componentNo").asString()).isEqualTo("C5");
        assertThatThrownBy(() -> shop.retentionRetain(key, new RetentionRetain(expect, "x", claim("C5", "EX5"), Map.of())))
                .isInstanceOfSatisfying(InventoryException.class,
                        e -> assertThat(e.error()).isEqualTo(InventoryError.IDEMPOTENCY_CONFLICT));
    }

    // ── 造数 ──────────────────────────────────────────────────────────────

    private String seedAllocated(int qty) {
        String order = "ORD-" + UUID.randomUUID().toString().substring(0, 8);
        String reservation = reservation(order, "ALLOCATED", null);
        line(reservation, qty, 0, null);
        balances.update(null, Wrappers.<InvStockBalance>lambdaUpdate().eq(InvStockBalance::getOwnerId, ownerId)
                .eq(InvStockBalance::getItemId, itemId).set(InvStockBalance::getReservedQuantity,
                        java.math.BigDecimal.valueOf(qty)));
        return order;
    }

    private String seedConsumed(int qty) {
        String order = "ORD-" + UUID.randomUUID().toString().substring(0, 8);
        String outNo = "OUT-" + UUID.randomUUID().toString().substring(0, 8);
        String reservation = reservation(order, "COMMITTED", outNo);
        line(reservation, qty, qty, outNo);
        var out = new InvOutboundOrder();
        out.setOutboundNo(outNo);
        out.setOwnerId(ownerId);
        out.setLocationId(locationId);
        out.setPurpose("SALE");
        out.setSourceRef(order);
        out.setReservationId(reservation);
        out.setStatus("POSTED");
        out.setTotalQty(qty);
        out.setOccurredAt(LocalDateTime.now());
        out.setOperator("T");
        out.setCreatedBy("T");
        outbounds.insert(out);
        var ol = new InvOutboundLine();
        ol.setOutboundNo(outNo);
        ol.setLineNo(1);
        ol.setOwnerId(ownerId);
        ol.setItemId(itemId);
        ol.setQty(qty);
        ol.setUnitCostMinor(100L);
        ol.setUom("PCS");
        ol.setCreatedBy("T");
        outboundLines.insert(ol);
        var l = new InvLedger();
        l.setOwnerId(ownerId);
        l.setItemId(itemId);
        l.setLocationId(locationId);
        l.setDocKind("OUT");
        l.setDocNo(outNo);
        l.setLineNo(1);
        l.setReasonCode("SALE");
        l.setQtyDelta(-qty);
        l.setBalanceAfter(5 - qty);
        l.setUnitCostMinor(100L);
        l.setOccurredAt(LocalDateTime.now());
        l.setCreatedBy("T");
        ledger.insert(l);
        return order;
    }

    private String reservation(String order, String status, String outNo) {
        var r = new InvReservation();
        r.setReservationId("R" + UUID.randomUUID().toString().substring(0, 8));
        r.setOwnerId(ownerId);
        r.setExternalRef(order);
        r.setStatus(status);
        r.setLifecycleVersion(2);
        r.setSourceManifestHash("d".repeat(64));
        r.setConfirmationOperationNo("OP1");
        r.setDispositionRevision(1L);
        r.setOutboundNo(outNo);
        r.setExpiresAt(LocalDateTime.now().plusHours(1));
        r.setCreatedBy("T");
        reservations.insert(r);
        return r.getReservationId();
    }

    private void line(String reservation, int qty, int issued, String outNo) {
        var l = new InvReservationLine();
        l.setReservationId(reservation);
        l.setLineNo(1);
        l.setOwnerId(ownerId);
        l.setItemId(itemId);
        l.setLocationId(locationId);
        l.setSourceSkuNo("SKU-A");
        l.setSourceStoreNo("S1");
        l.setQty(qty);
        l.setFulfillmentRef("F-" + reservation);
        l.setIssuedQty(issued);
        l.setReleasedQty(0);
        l.setOutboundNo(outNo);
        l.setCreatedBy("T");
        reservationLines.insert(l);
    }

    private RetentionExpect expect(String order, String component, String execution) {
        return new RetentionExpect(order, component, entity, 2, true, "OP1", "S1", execution);
    }

    /** 宿主算好的留存头（这里只填身份与数，哈希与 JSON 是占位） */
    private JsonNode claim(String component, String execution) {
        return JSON.valueToTree(Map.ofEntries(Map.entry("retentionNo", "RT-" + component),
                Map.entry("componentNo", component), Map.entry("componentDescriptorHash", "e".repeat(64)),
                Map.entry("requestHash", "f".repeat(64)), Map.entry("referenceHash", "1".repeat(64)),
                Map.entry("sourceTenantNo", "MAIN"), Map.entry("sourceEntityNo", entity),
                Map.entry("sourceStoreNo", "S1"), Map.entry("executionNo", execution), Map.entry("unitNo", "U1"),
                Map.entry("grantNo", "G1"), Map.entry("attemptNo", 1), Map.entry("preparedGrantRevision", 1),
                Map.entry("proofMode", "NATIVE_CONFIRMATION"), Map.entry("ownerSetHash", "2".repeat(64)),
                Map.entry("ownerSetCount", 1), Map.entry("ownerSetJson", "{}"), Map.entry("createdBy", "STAFF:1")));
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

    private void open(String ref) throws Exception {
        String profile = Files.readString(Path.of("../inventory-domain/src/test/resources/profiles/shop.json"));
        ownerId = JSON.readTree(admin(post("/api/inventory/admin/v1/owners").content(
                "{\"systemCode\":\"SHOP\",\"externalType\":\"ENTITY\",\"externalRef\":\"%s\",\"name\":\"n\"}"
                        .formatted(ref))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("ownerId").asString();
        admin(put("/api/inventory/admin/v1/owners/" + ownerId + "/profile")
                .content("{\"profile\":" + profile + ",\"reason\":\"init\"}")).andExpect(status().isOk());
    }

    private String systemCredential() throws Exception {
        JsonNode issued = JSON.readTree(admin(post("/api/inventory/admin/v1/systems/SHOP/credentials")
                .content("{\"name\":\"app\"}")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        return "Bearer " + issued.get("appKey").asString() + ":" + issued.get("appSecret").asString();
    }

    private ResultActions admin(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON)
                .header("X-Inventory-Admin-Token", "admin-test-token").header("X-Inventory-Actor", "OPS:test"));
    }
}
