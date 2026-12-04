package ai.neargo.inventory.svc;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.CircuitBreaker;
import ai.neargo.inventory.client.InventoryConsoleApi;
import ai.neargo.inventory.client.InventoryReservationApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.client.InventoryStockApi;
import ai.neargo.inventory.domain.support.SourceStock;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TDD-进销存独立服务与多业态 §2.30：商城远程形态线上下单的整条库存链经服务 ——
 * 预留 → 提交 / 出库 → 按原单回补；v2 退货收货；柜台单的处置确认 / 观测 / 补偿释放。客户端对真实控制器（MockMvc 传输）。
 */
@SpringBootTest(properties = {
        "inventory.flyway-locations=classpath:db/inventory-h2",
        "inventory.datasource.url=jdbc:h2:mem:inv_remote_order;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "inventory.datasource.username=sa",
        "inventory.datasource.password=",
        "inventory.instance.code=SHOP",
        "inventory.instance.allowed-systems=SHOP",
        "inventory.admin.token=admin-test-token"})
class RemoteOrderStockFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path PROFILE = Path.of("../inventory-domain/src/test/resources/profiles/shop.json");
    private static final String ACTOR = "SYSTEM:order";
    private static final String SKU = "SKU-T";
    private static final String STORE = "STORE-T";

    @Autowired WebApplicationContext context;
    @Autowired List<FilterRegistrationBean<?>> filters;
    @Autowired @Qualifier("invDataSource") DataSource invDataSource;

    MockMvc mvc;
    JdbcTemplate sql;
    InventoryReservationClient client;
    String merchant;
    String item;

    @BeforeEach
    void setUp() throws Exception {
        var builder = MockMvcBuilders.webAppContextSetup(context);
        filters.forEach(f -> builder.addFilters(f.getFilter()));
        mvc = builder.build();
        sql = new JdbcTemplate(invDataSource);

        merchant = "M" + UUID.randomUUID().toString().substring(0, 8);
        String owner = field(admin(post("/api/inventory/admin/v1/owners").content(
                "{\"systemCode\":\"SHOP\",\"externalRef\":\"" + merchant + "\",\"name\":\"店\"}")), "ownerId");
        admin(put("/api/inventory/admin/v1/owners/" + owner + "/profile")
                .content("{\"profile\":" + Files.readString(PROFILE) + ",\"reason\":\"init\"}"))
                .andExpect(status().isOk());
        JsonNode ownerKey = JSON.readTree(admin(post("/api/inventory/admin/v1/owners/" + owner + "/credentials")
                .content("{\"name\":\"stock\"}")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        String ownerBearer = "Bearer " + ownerKey.get("appKey").asString() + ":" + ownerKey.get("appSecret").asString();
        item = field(write(ownerBearer, put("/api/inventory/v1/items/by-ref/" + SKU).content("{\"name\":\"茶\"}")),
                "itemId");
        String wh = field(write(ownerBearer, post("/api/inventory/v1/warehouses").content("{\"name\":\"门店\"}")),
                "locationId");
        sql.update("update inv_location set external_ref = ? where location_id = ?", STORE, wh);
        String in = field(write(ownerBearer, post("/api/inventory/v1/inbounds").content(
                "{\"locationId\":\"%s\",\"purpose\":\"PURCHASE\",\"lines\":[{\"itemId\":\"%s\",\"qty\":10}]}"
                        .formatted(wh, item))), "docNo");
        write(ownerBearer, post("/api/inventory/v1/inbounds/" + in + "/post")).andExpect(status().isOk());

        JsonNode system = JSON.readTree(admin(post("/api/inventory/admin/v1/systems/SHOP/credentials")
                .content("{\"name\":\"shop-app\"}")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        String systemBearer = "Bearer " + system.get("appKey").asString() + ":" + system.get("appSecret").asString();
        RestClient rest = RestClient.builder()
                .requestFactory(new MockMvcClientHttpRequestFactory(mvc))
                .baseUrl("http://inventory.test")
                .defaultHeader("Authorization", systemBearer)
                .requestInterceptor(InventoryReservationClient::decodeErrors)
                .defaultStatusHandler(s -> !s.is2xxSuccessful(), (req, res) -> {
                    throw new ServiceCallException(CallOutcome.REMOTE_ERROR, "inventory", res.getStatusCode().value(),
                            "inventory " + res.getStatusCode().value());
                })
                .build();
        HttpServiceProxyFactory proxies = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(rest)).build();
        client = InventoryReservationClient.of(proxies.createClient(InventoryReservationApi.class),
                proxies.createClient(InventoryStockApi.class), proxies.createClient(InventoryConsoleApi.class),
                new CircuitBreaker(3, Duration.ofSeconds(30), Clock.systemUTC()));
    }

    @Test
    @DisplayName("★★★ AC-74/75/77：v1 预留（同键重放只占一份）→ 付款提交出库 → 按原单回补（同售后单重放只回一次）；取消释放")
    void reserveCommitRestore() {
        String order = "ORD-" + UUID.randomUUID();
        String key = "reserve:" + order + ":" + merchant;
        InventoryReservationApi.Reserve body = reserve(order, 3, "F-1", 1);
        String first = client.reserve(merchant, ACTOR, key, body).reservationId();
        assertThat(client.reserve(merchant, ACTOR, key, body).reservationId()).isEqualTo(first);
        assertThat(reserved()).isEqualTo(3);

        assertThat(client.commitByRef(ACTOR, order)).isNotNull();
        assertThat(onHand()).isEqualTo(7);
        assertThat(reserved()).isZero();

        InventoryStockApi.Restore restore = new InventoryStockApi.Restore("AS-" + order, order,
                List.of(new InventoryReservationApi.Line(null, null, SKU, STORE, 2, "F-1")));
        client.restore(merchant, ACTOR, "restore:AS-" + order, restore);
        client.restore(merchant, ACTOR, "restore:AS-" + order, restore);
        client.restore(merchant, ACTOR, restore);
        assertThat(onHand()).isEqualTo(9);
        // 回补不能超过原单出库量（再要 2 件只剩 1 件可回）
        assertThatThrownBy(() -> client.restore(merchant, ACTOR, new InventoryStockApi.Restore("AS2-" + order, order,
                List.of(new InventoryReservationApi.Line(null, null, SKU, STORE, 2, "F-1")))))
                .isInstanceOfSatisfying(InventoryException.class, e -> assertThat(e.error()).isEqualTo(InventoryError.CONFLICT));

        // 取消：没付款的单整单释放；重复取消不报错
        String other = "ORD-" + UUID.randomUUID();
        client.reserve(merchant, ACTOR, reserve(other, 2, null, 1));
        assertThat(reserved()).isEqualTo(2);
        assertThat(client.cancel(merchant, ACTOR, other).status()).isEqualTo("RELEASED");
        client.cancel(merchant, ACTOR, other);
        client.releaseByRef(ACTOR, other);
        assertThat(reserved()).isZero();
    }

    @Test
    @DisplayName("★★★ AC-76：v2 付款分配 → 交付出库 → 退货收货（可售回原库位、不可售进隔离）；同收货单重放只入一次，换内容冲突")
    void issueThenReceiveReturn() {
        String order = "ORD-" + UUID.randomUUID();
        client.reserve(merchant, ACTOR, reserve(order, 3, "F-2", 2));
        client.allocatePaidByRef(ACTOR, order);
        client.issueByFulfillment(ACTOR, "F-2");
        assertThat(onHand()).isEqualTo(7);

        String receipt = "RR-" + order;
        InventoryStockApi.ReturnReceipt body = new InventoryStockApi.ReturnReceipt(receipt, "AS-" + order, order, "F-2",
                List.of(new InventoryStockApi.ReturnLine(SKU, 1, "SALEABLE"),
                        new InventoryStockApi.ReturnLine(SKU, 1, "UNSALEABLE")));
        assertThat(client.returnReceipt(merchant, receipt).status()).isEqualTo("PENDING");
        assertThat(client.receiveReturn(merchant, ACTOR, "rr:" + receipt, body).status()).isEqualTo("COMPLETED");
        client.receiveReturn(merchant, ACTOR, "rr:" + receipt, body);
        client.receiveReturn(merchant, ACTOR, "rr2:" + receipt, body);
        assertThat(onHand()).as("可售那件回到门店库位").isEqualTo(8);
        assertThat(totalOnHand()).as("不可售那件进了隔离库位").isEqualTo(9);
        assertThat(client.returnReceipt(merchant, receipt).status()).isEqualTo("COMPLETED");

        assertThatThrownBy(() -> client.receiveReturn(merchant, ACTOR, "rr3:" + receipt,
                new InventoryStockApi.ReturnReceipt(receipt, "AS-" + order, order, "F-2",
                        List.of(new InventoryStockApi.ReturnLine(SKU, 2, "SALEABLE")))))
                .isInstanceOfSatisfying(InventoryException.class, e -> assertThat(e.error()).isEqualTo(InventoryError.CONFLICT));
        // 不是本商家的原单：404
        assertThatThrownBy(() -> client.receiveReturn(merchant, ACTOR, "rr4:" + receipt,
                new InventoryStockApi.ReturnReceipt("RR-X", "AS-X", "ORD-NOT-MINE", "F-2",
                        List.of(new InventoryStockApi.ReturnLine(SKU, 1, "SALEABLE")))))
                .isInstanceOfSatisfying(InventoryException.class, e -> assertThat(e.error()).isEqualTo(InventoryError.NOT_FOUND));
    }

    @Test
    @DisplayName("★★★ AC-78：处置 —— 占着时 RESERVED / PENDING，确认后 v1 出库 APPLIED（同确认号重放仍 APPLIED、换号冲突），补偿释放 RELEASED；没有的原单 404")
    void dispositionConfirmObserveRelease() {
        String order = "ORD-" + UUID.randomUUID();
        client.reserve(merchant, ACTOR, reserve(order, 2, "F-3", 1));
        InventoryStockApi.Manifest manifest = manifest(2, "F-3", 1);

        assertThat(client.holdCheck(merchant, order, manifest).outcome()).isEqualTo("RESERVED");
        InventoryStockApi.Operation op = new InventoryStockApi.Operation(manifest, "OP-" + order);
        InventoryStockApi.Verdict pending = client.disposition(merchant, order, op);
        assertThat(pending.outcome()).isEqualTo("PENDING");
        assertThat(pending.lines()).singleElement().satisfies(l -> {
            assertThat(l.skuNo()).isEqualTo(SKU);
            assertThat(l.state()).isEqualTo("RESERVED");
        });

        InventoryStockApi.Verdict applied = client.confirmOriginal(merchant, ACTOR, order, op);
        assertThat(applied.outcome()).isEqualTo("APPLIED");
        assertThat(applied.state()).isEqualTo("CONSUMED");
        assertThat(onHand()).isEqualTo(8);
        assertThat(client.confirmOriginal(merchant, ACTOR, order, op).outcome()).isEqualTo("APPLIED");
        assertThat(onHand()).isEqualTo(8);
        assertThat(client.disposition(merchant, order,
                new InventoryStockApi.Operation(manifest, "OP-OTHER")).reason()).isEqualTo("STOCK_OPERATION_CONFLICT");
        // 清单对不上：拒
        assertThat(client.disposition(merchant, order, new InventoryStockApi.Operation(manifest(3, "F-3", 1),
                "OP-" + order)).reason()).isEqualTo("STOCK_OWNER_MANIFEST_CONFLICT");

        // 补偿释放：占着、没确认 → 释放；再放一次仍 RELEASED
        String held = "ORD-" + UUID.randomUUID();
        client.reserve(merchant, ACTOR, reserve(held, 1, "F-4", 1));
        InventoryStockApi.Manifest heldManifest = manifest(1, "F-4", 1);
        assertThat(client.releaseOriginal(merchant, ACTOR, held, heldManifest).outcome()).isEqualTo("RELEASED");
        assertThat(client.releaseOriginal(merchant, ACTOR, held, heldManifest).outcome()).isEqualTo("RELEASED");
        assertThat(client.holdCheck(merchant, held, heldManifest).outcome()).isEqualTo("REJECTED");
        assertThat(reserved()).isZero();

        assertThatThrownBy(() -> client.holdCheck(merchant, "ORD-404", heldManifest))
                .isInstanceOfSatisfying(InventoryException.class, e -> assertThat(e.error()).isEqualTo(InventoryError.NOT_FOUND));
    }

    private static InventoryReservationApi.Reserve reserve(String order, int qty, String fulfillmentRef, int lifecycle) {
        return new InventoryReservationApi.Reserve(order,
                List.of(new InventoryReservationApi.Line(null, null, SKU, STORE, qty, fulfillmentRef)), 900, lifecycle);
    }

    private static InventoryStockApi.Manifest manifest(int qty, String fulfillmentRef, int lifecycle) {
        return new InventoryStockApi.Manifest(lifecycle, SourceStock.manifestHash(SourceStock.needs(
                List.of(new SourceStock.Qty(SKU, qty, STORE, fulfillmentRef, lifecycle)))));
    }

    private int onHand() {
        return sql.queryForObject("select b.on_hand from inv_stock_balance b join inv_location l"
                + " on l.location_id = b.location_id where b.item_id = ? and l.external_ref = ?",
                BigDecimal.class, item, STORE).intValue();
    }

    private int totalOnHand() {
        return sql.queryForObject("select sum(on_hand) from inv_stock_balance where item_id = ?", BigDecimal.class,
                item).intValue();
    }

    private int reserved() {
        return sql.queryForObject("select sum(reserved) from inv_stock_balance where item_id = ?", BigDecimal.class,
                item).intValue();
    }

    private ResultActions write(String bearer, MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer)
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
