package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;

import org.junit.jupiter.api.BeforeEach;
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

import javax.sql.DataSource;

/** 餐饮整链里带发票模块的部分：发票自己一个库、开票设定与号段、按单开票。发票走本地桩供应商，不出网。 */
@TestPropertySource(properties = {
    "shop.food.takeaway-postpay-enabled=true", "shop.food.bundle-publication-enabled=true",
    "shop.food.prepay-composition-enabled=true", "shop.invoice.stub.enabled=true",
    "shop.invoice.refund-adjust.enabled=true"
})
abstract class FoodInvoiceNativeSupport extends FoodPayFlowNativeSupport {
    static final Map<String, Object> TAX_ID = Map.of("taxId", "22099131", "name", "台積");
    static final Map<String, Object> CARRIER = Map.of("carrierType", "3J0002", "carrierId", "/ABC+123");
    /** 票上该有的样子（{@link #buyers}）→ 填的资料 */
    static final Map<String, Map<String, Object>> BUYERS = Map.of("22099131|-|-|Y", TAX_ID,
            "-|3J0002|/ABC+123|N", CARRIER);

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

    /** 发票模块有自己的库 */
    JdbcTemplate invoiceSql() {
        return new JdbcTemplate(context.getBean(ModuleDataSources.INVOICE_DATA_SOURCE, DataSource.class));
    }

    void timing(String value) throws Exception {
        host.post("/biz/invoice-setup/store-settings/update", Map.of("defaultTaxType", "TAXABLE", "invoiceTiming",
                value), staff, host.key());
    }

    void payCash(String order, long amount) throws Exception {
        host.post("/biz/payment/offline-records", Map.of("amountMinor", amount, "currency", "TWD", "method", "CASH",
                "orderNo", order), staff, host.key());
        assertThat(await("PAID", "SELECT pay_state FROM ord_store_order WHERE store_order_no=?", order))
                .isEqualTo("PAID");
    }

    String readiness(String order) throws Exception {
        return host.ok("GET", "/biz/store-orders/" + order, null, staff).path("invoiceReadiness").path("state")
                .asString();
    }

    JsonNode issue(String order) throws Exception {
        return host.post("/biz/invoices", Map.of("sourceType", "SUB_ORDER", "sourceNo", order), staff, host.key());
    }

    List<String> invoices(String order) {
        return invoiceSql().queryForList("SELECT invoice_no FROM ivc_invoice WHERE source_no=?", String.class, order);
    }

    /** 结账前记下买受人：发票模块自己的接口，不看是哪种单 */
    void remember(String order, Map<String, Object> buyer) throws Exception {
        host.post("/biz/invoices/buyer-preferences/update", Map.of("sourceType", "SUB_ORDER", "sourceNo", order,
                "buyer", buyer), staff, host.key());
    }

    /** 订单模块的接口多要一个种类 */
    static Map<String, Object> typed(Map<String, Object> buyer) {
        var out = new HashMap<>(buyer);
        out.put("type", buyer.containsKey("taxId") ? "COMPANY" : "CARRIER");
        return out;
    }

    /** 结账前记下买受人：订单模块的补资料接口。回整个响应，由用例看业务码 */
    JsonNode fill(String order, Map<String, Object> buyer) throws Exception {
        return host.request("POST", "/biz/store-order/invoice-data/update", Map.of("storeOrderNo", order,
                "buyer", buyer), staff, host.key());
    }

    boolean buyerSet(String order) throws Exception {
        return host.ok("GET", "/biz/store-orders/" + order, null, staff).path("invoiceReadiness").path("buyerSet")
                .asBoolean();
    }

    /** 开出来的票上的买受人：统编|载具类别|载具号码|要不要印纸本；没开过为空 */
    List<String> buyers(String order) {
        return invoiceSql().queryForList("SELECT CONCAT_WS('|',COALESCE(buyer_tax_id,'-'),COALESCE(carrier_type,'-'),"
                + "COALESCE(carrier_id,'-'),print_mark) FROM ivc_invoice WHERE source_no=? ORDER BY id", String.class,
                order);
    }

    void autoIssue(String order) throws Exception {
        host.deliver(event(order, "ORDER_PAID"), "invoice-auto-issue");
    }
}
