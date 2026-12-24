package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.sql.DataSource;

/**
 * 先付单的开票资料与后付结帐单一致（X47）：付清就能开票，不用逐张补；自动开票看同一个门店开票时机；退菜后能折让。
 * 发票走本地桩供应商，不出网。
 */
@TestPropertySource(properties = {
    "shop.food.takeaway-postpay-enabled=true", "shop.food.bundle-publication-enabled=true",
    "shop.food.prepay-composition-enabled=true", "shop.invoice.stub.enabled=true",
    "shop.invoice.refund-adjust.enabled=true"
})
class FoodPrepayInvoiceNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    /** 开票的 SQL 用 MySQL 语法（FOR SHARE），不能落在餐饮冒烟给它的内存库：平台服务库另开一个 MySQL 库 */
    @DynamicPropertySource
    static void invoiceOnMysql(DynamicPropertyRegistry registry) throws Exception {
        String root = System.getenv("FOOD_HOST_SMOKE_JDBC_URL"), options = "?allowPublicKeyRetrieval=true&useSSL=false";
        String name = root.substring(root.lastIndexOf('/') + 1) + "_svc";
        try (var primary = DriverManager.getConnection(root + options, databaseUser(), databasePassword());
                var sql = primary.createStatement()) {
            sql.execute("DROP DATABASE IF EXISTS `" + name + "`");
            sql.execute("CREATE DATABASE `" + name + "`");
        }
        try (var service = DriverManager.getConnection(root + "_svc" + options, databaseUser(), databasePassword())) {
            ScriptUtils.executeSqlScript(service, new EncodedResource(
                    new ClassPathResource("schema-service-mysql-test.sql"), StandardCharsets.UTF_8),
                    false, false, "--", "$$", "/*", "*/");
        }
        registry.add("shop.datasources.food-invoice.url", () -> root + "_svc" + options);
        registry.add("shop.datasources.food-invoice.username", () -> databaseUser());
        registry.add("shop.datasources.food-invoice.password", () -> databasePassword());
        registry.add("shop.modules.invoice.datasource", () -> "food-invoice");
    }

    @BeforeEach
    void invoicing() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        // 测试库照旧迁移建，这列不可空；正式建库脚本 n_trade/V1 可空，现金退款没有支付单号
        sql.execute("ALTER TABLE ord_refund_obligation MODIFY payload_json MEDIUMTEXT NULL");
        sql.update("UPDATE mch_account SET display_name='小陈' WHERE entity_no='M0001'");
        sql.update("UPDATE mch_entity SET market='TW', pay_registration_no='12345675' WHERE entity_no='M0001'");
        host.ok("PUT", "/biz/invoice-setup/profile", Map.of("regimeCode", "TW_EGUI", "gatewayCode", "STUB"), staff);
        if (invoiceSql().queryForObject("SELECT COUNT(*) FROM ivc_number_range WHERE entity_no='M0001'",
                Long.class) > 0) return;
        var today = LocalDate.now(ZoneId.of("Asia/Taipei"));
        int month = today.getMonthValue() + today.getMonthValue() % 2;
        host.post("/biz/invoice-setup/ranges", Map.of("regimeCode", "TW_EGUI", "periodCode",
                String.format("%03d%02d", today.getYear() - 1911, month), "track", "AB", "startNo", 22000000,
                "endNo", 22000049, "storeNo", STORE), staff, host.key());
    }

    /** 同样两道菜：先付外带、先付堂食、后付外带的结帐单，开出来的票一样 */
    @Test
    void prepaidOrdersFreezeTheSameInvoiceFactsAsTheBill() throws Exception {
        timing("MANUAL");
        var bill = billed(staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "POSTPAY",
                "partyName", "李先生")));
        var facts = facts(bill);
        assertThat(facts).allSatisfy(f -> assertThat(f).startsWith("SKU|STANDARD|GOODS|").doesNotEndWith("|"));

        var pickup = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"));
        var dineIn = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        for (var placed : List.of(pickup, dineIn)) {
            String order = placed.path("subOrderNo").asString();
            payCash(order, placed.path("amountMinor").asLong());
            assertThat(facts(order)).isEqualTo(facts);
            assertThat(readiness(order)).isEqualTo("READY");
            assertThat(cashier(order)).isEqualTo(cashier(bill)).isEqualTo("小陈");
            assertThat(taxed(order)).isEqualTo(taxed(bill));
            var invoice = issue(order);
            assertThat(invoice.path("totalMinor").asLong()).isEqualTo(placed.path("amountMinor").asLong());
            assertThat(readiness(order)).isEqualTo("ISSUED");
        }
    }

    /** 套餐里的菜和加料各自成行，课税别跟着主菜；整份免税时两条路都开成免税 */
    @Test
    void addOnsAndSetDishesAreTaxedWithTheirMainDish() throws Exception {
        timing("MANUAL");
        long before = sql.queryForObject("SELECT MAX(id) FROM prd_sku", Long.class);
        var dish = new FoodComplexDishNativeScenario(host).bundleWithCombo();
        sql.update("UPDATE prd_sku SET tax_class='EXEMPT' WHERE id>?", before);
        String bill = billed(place(dish, Map.of("payMode", "POSTPAY", "partyName", "李先生")));
        var placed = place(dish, Map.of("partyName", "王小姐"));
        String order = placed.path("subOrderNo").asString();
        payCash(order, placed.path("amountMinor").asLong());

        assertThat(readiness(order)).isEqualTo("READY");
        assertThat(taxed(order)).isEqualTo(taxed(bill)).containsOnlyKeys(InvoiceSourcePort.Line.EXEMPT);
        assertThat(issue(order).path("totalMinor").asLong()).isEqualTo(placed.path("amountMinor").asLong());
    }

    /** 商品是「不在课税范围」的取门店默认，与结帐单一致 */
    @Test
    void dishOutOfScopeTakesTheStoreDefault() throws Exception {
        timing("MANUAL");
        sql.update("UPDATE prd_sku SET tax_class='OUT_OF_SCOPE' WHERE sku_no=? AND market='TW'", menu.skuNo());
        try {
            var bill = billed(staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "POSTPAY",
                    "partyName", "李先生")));
            var order = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"))
                    .path("subOrderNo").asString();
            assertThat(facts(order)).isEqualTo(facts(bill))
                    .allSatisfy(f -> assertThat(f).startsWith("SKU|STANDARD|STORE_DEFAULT|"));
        } finally {
            sql.update("UPDATE prd_sku SET tax_class='STANDARD' WHERE sku_no=? AND market='TW'", menu.skuNo());
        }
    }

    /** 门店设了付清就开：先付堂食自动开一张，事件重投、再手动开都还是那一张；退一道菜自动折让 */
    @Test
    void paidOrderIsInvoicedOnceAndAReturnedDishBecomesAnAllowance() throws Exception {
        timing("ON_PAID");
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        payCash(order, placed.path("amountMinor").asLong());
        host.deliver(event(order, "ORDER_PAID"), "invoice-auto-issue");
        assertThat(invoices(order)).hasSize(1);
        String invoice = invoices(order).getFirst();
        assertThat(issue(order).path("invoiceNo").asString()).isEqualTo(invoice);
        assertThat(invoices(order)).hasSize(1);

        acceptPaid(batch, order);
        var refund = stopAndReturn(batch, foodLines(batch).getLast()).path("refund");
        assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        host.deliver(event(order, "SUB_ORDER_REFUNDED"), "invoice-refund-adjust");
        assertThat(invoiceSql().queryForList("SELECT amount_minor FROM ivc_allowance WHERE invoice_no=?",
                Long.class, invoice))
                .containsExactly(refund.path("amountMinor").asLong());
    }

    @Test
    void takeawayPaidUpFrontIsInvoicedAutomatically() throws Exception {
        timing("ON_PAID");
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"));
        String order = placed.path("subOrderNo").asString();
        payCash(order, placed.path("amountMinor").asLong());
        host.deliver(event(order, "ORDER_PAID"), "invoice-auto-issue");
        assertThat(invoices(order)).hasSize(1);
    }

    /** 后付外带自动开票只开结帐单那一张，点菜单不再开 */
    @Test
    void postpaidTakeawayIsInvoicedByItsBillOnly() throws Exception {
        timing("ON_PAID");
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "POSTPAY",
                "partyName", "李先生"));
        String bill = billed(placed), order = placed.path("subOrderNo").asString();
        host.deliver(event(bill, "ORDER_PAID"), "invoice-auto-issue");
        assertThat(invoices(bill)).hasSize(1);
        assertThat(await("PAID", "SELECT pay_state FROM ord_store_order WHERE store_order_no=?", order))
                .isEqualTo("PAID");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_outbox WHERE event_type='ORDER_PAID'"
                + " AND aggregate_id=?", Long.class, placed.path("orderNo").asString())).isZero();
        assertThat(invoices(order)).isEmpty();
    }

    /** 发票模块有自己的库 */
    private JdbcTemplate invoiceSql() {
        return new JdbcTemplate(context.getBean(ModuleDataSources.INVOICE_DATA_SOURCE, DataSource.class));
    }

    private void timing(String value) throws Exception {
        host.post("/biz/invoice-setup/store-settings/update", Map.of("defaultTaxType", "TAXABLE", "invoiceTiming",
                value), staff, host.key());
    }

    /** 后付外带结帐、收现金，回结帐单号 */
    private String billed(JsonNode placed) throws Exception {
        String batch = placed.path("batchNo").asString();
        var settlement = host.post("/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                batchVersion(batch)), staff, host.key());
        String bill = settlement.path("storeOrderNo").asString();
        payCash(bill, settlement.path("dueMinor").asLong());
        return bill;
    }

    private JsonNode place(FoodComplexDishNativeScenario.Dish dish, Map<String, Object> place) throws Exception {
        var cart = host.post("/biz/x/food/cart/create", Map.of("storeNo", STORE, "orderSource", "POS",
                "fulfillment", "PICKUP"), staff, host.key()).path("cart");
        String cartNo = cart.path("cartNo").asString();
        host.post("/biz/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sourceLineRef", "COMPLEX",
                "version", cart.path("version").asLong(), "line", new HashMap<>(dish.line())), staff, host.key());
        host.pricingConfiguration();
        host.awaitCapabilityWindow();
        return submit(cartNo, place);
    }

    private void payCash(String order, long amount) throws Exception {
        host.post("/biz/payment/offline-records", Map.of("amountMinor", amount, "currency", "TWD", "method", "CASH",
                "orderNo", order), staff, host.key());
        assertThat(await("PAID", "SELECT pay_state FROM ord_store_order WHERE store_order_no=?", order))
                .isEqualTo("PAID");
    }

    private List<String> facts(String order) {
        return sql.queryForList("SELECT CONCAT_WS('|',COALESCE(line_kind,'-'),COALESCE(tax_class,'-'),"
                + "COALESCE(invoice_data_source,'-'),amount,COALESCE(invoice_name,'')) FROM ord_item"
                + " WHERE store_order_no=? ORDER BY id", String.class, order);
    }

    private String readiness(String order) throws Exception {
        return host.ok("GET", "/biz/store-orders/" + order, null, staff).path("invoiceReadiness").path("state")
                .asString();
    }

    /** 订单详情里收银员的姓名（X48），与逐笔收款的同一个 */
    private String cashier(String order) throws Exception {
        var full = host.ok("GET", "/biz/order/" + order + "/full", null, staff);
        var name = full.path("payments").path(0).path("confirmedByName").asString();
        assertThat(name).isEqualTo(full.path("receipts").path(0).path("operatorName").asString());
        return name;
    }

    /** 课税别 → 要开的金额 */
    private Map<String, Long> taxed(String order) {
        var port = context.getBeansOfType(InvoiceSourcePort.class).values().stream()
                .filter(p -> p.sourceTypes().contains("SUB_ORDER")).findFirst().orElseThrow();
        var out = new TreeMap<String, Long>();
        for (var line : port.load(new InvoicePort.Scope("MAIN", "M0001", STORE, "T"), "SUB_ORDER", order).lines())
            out.merge(line.taxType(), line.amountMinor(), Long::sum);
        return out;
    }

    private JsonNode issue(String order) throws Exception {
        return host.post("/biz/invoices", Map.of("sourceType", "SUB_ORDER", "sourceNo", order), staff, host.key());
    }

    private List<String> invoices(String order) {
        return invoiceSql().queryForList("SELECT invoice_no FROM ivc_invoice WHERE source_no=?", String.class, order);
    }
}
