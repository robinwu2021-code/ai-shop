package ai.neargo.shop.trade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.product.legacy.LegacyStockMappers.ExecutionRetentionMapper;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.mapper.StockLockSqlMapper;
import ai.neargo.shop.product.mapper.StoreSkuSqlMapper;
import ai.neargo.shop.product.policy.ExecutionStockRetentionGuard;
import ai.neargo.shop.product.policy.ExecutionStockRetentionSchemaVerifier;
import ai.neargo.shop.product.port.StockPortImpl;
import ai.neargo.shop.product.service.OriginalStockRestoreService;
import ai.neargo.shop.product.service.StoreStockReader;
import ai.neargo.shop.product.service.impl.StoreSkuWrites;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * 零售任务 T1.1：柜台门店订单退款后库存有没有归还 —— 库存权威 = 本地（真实 {@code StockPortImpl}）。
 *
 * <p>{@link StoreOrderMysqlTest} 里库存是替身，只验「交易侧调了归还」。这里沿用它的建库与装配，只把库存端口换成真实实现，
 * 逐步看库存行（{@code prd_store_sku}）与库存锁（{@code prd_stock_lock}）：建单锁 → 现金付清实扣 → 部分退不动库存 → 退完归还。
 * 库存落点两种都测：店级库存行、主体库存池（门店号为空串的那一行）。
 */
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = ".+")
@SpringJUnitConfig({StoreOrderMysqlTest.Config.class, StoreOrderRefundStockMysqlTest.PlatformStock.class})
class StoreOrderRefundStockMysqlTest {

    @Autowired StoreOrderService orders;
    @Autowired OfflineRecordService cash;
    @Autowired StoreOrderRefundService refunds;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void emptyStock() {
        stockTables(jdbc);
        jdbc.update("DELETE FROM prd_stock_lock");
        jdbc.update("DELETE FROM prd_store_sku");
    }

    @AfterAll
    static void dropSchema() {
        StoreOrderMysqlTest.dropSchema();
    }

    @Test
    void storeLevelStockComesBackOnlyWhenTheOrderIsFullyRefunded() {
        refundInPartsThenInFull("S1");
    }

    @Test
    void entityPoolStockComesBackOnlyWhenTheOrderIsFullyRefunded() {
        refundInPartsThenInFull("");
    }

    /** 一次退完（不经部分退款）也归还 */
    @Test
    void oneShotFullRefundRestoresStock() {
        seed("S1", 10);
        String order = sale(orders, "T11-ONE", 3);
        pay(cash, order, 7500);
        assertEquals("7|0", balance("S1"));
        refund(refunds, order, null, "T11-ONE-0001");
        assertEquals("REFUNDED|7500", state(jdbc, order));
        assertEquals("10|0", balance("S1"), "退完后可售回到建单前");
    }

    private void refundInPartsThenInFull(String balanceStore) {
        String tag = balanceStore.isEmpty() ? "T11-POOL" : "T11-STORE";
        seed(balanceStore, 10);
        String order = sale(orders, tag, 2);
        assertEquals("10|2", balance(balanceStore), "建单：只加锁定量");
        assertEquals(List.of("LOCKED|2"), locks(order));

        pay(cash, order, 5000);
        assertEquals("COMPLETED|0", state(jdbc, order));
        assertEquals("8|0", balance(balanceStore), "付清：锁定转实扣");
        assertEquals(List.of("CONFIRMED|2"), locks(order));

        refund(refunds, order, 400L, tag + "-0001");
        assertEquals("COMPLETED|400", state(jdbc, order));
        assertEquals("8|0", balance(balanceStore), "部分退款：不动库存");

        refund(refunds, order, null, tag + "-0002");
        assertEquals("REFUNDED|5000", state(jdbc, order));
        assertEquals("10|0", balance(balanceStore), "退完：可售回到建单前，锁定量不动");
        assertEquals(List.of("CONFIRMED|2"), locks(order), "归还不改原锁");
    }

    private void seed(String storeNo, int qty) {
        jdbc.update("INSERT INTO prd_store_sku(tenant_no,store_no,entity_no,sku_no,market,sellable_qty,locked_qty)"
                + " VALUES('MAIN',?,'E1','SKU-A','CN',?,0)", storeNo, qty);
    }

    /** 可售|锁定 */
    private String balance(String storeNo) {
        return jdbc.queryForObject("SELECT CONCAT(sellable_qty,'|',locked_qty) FROM prd_store_sku"
                + " WHERE sku_no='SKU-A' AND store_no=?", String.class, storeNo);
    }

    private List<String> locks(String order) {
        return jdbc.queryForList("SELECT CONCAT(status,'|',qty) FROM prd_stock_lock WHERE lock_no=? ORDER BY id",
                String.class, order);
    }

    // ------------------------------------------------------------------ 与进销存权威那条测试共用

    /** 库存行与库存锁两张表：模板库是旧结构，按交易库设计 DDL 原样建 */
    static void stockTables(JdbcTemplate jdbc) {
        try {
            String design = Files.readString(Path.of(System.getProperty("user.dir")).getParent().getParent()
                    .resolve("docs/technical/design/schema/ddl/05-n_trade.sql"));
            for (String table : List.of("prd_store_sku", "prd_stock_lock")) {
                var ddl = Pattern.compile("CREATE TABLE `" + table + "` \\(.*?\\n\\) ENGINE[^;]*", Pattern.DOTALL)
                        .matcher(design);
                if (!ddl.find()) throw new IllegalStateException("design DDL missing " + table);
                jdbc.execute(ddl.group().replaceFirst("CREATE TABLE", "CREATE TABLE IF NOT EXISTS"));
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** SKU-A（门店 S1，单价 2500）卖 qty 件 */
    static String sale(StoreOrderService orders, String tag, int qty) {
        return orders.create(StoreOrderMysqlTest.CLERK, new StoreOrderService.CreateCmd("K-" + tag, "POS-" + tag, "POS",
                "TWD", List.of(new StoreOrderService.LineCmd("SKU", "SKU-A", qty, 2500, null, null, null)), List.of(),
                null, null)).storeOrderNo();
    }

    static void pay(OfflineRecordService cash, String order, long amount) {
        cash.record(new OfflineRecordService.Scope("E1", "S1", "U1"), new OfflineRecordService.RecordCmd(
                "CASH-" + UUID.randomUUID(), amount, "TWD", "CASH", order, null, null, null));
    }

    /** @param amount 空 = 退剩下的全部 */
    static void refund(StoreOrderRefundService refunds, String order, Long amount, String key) {
        refunds.refund(new StoreOrderRefundService.Scope("E1", "S1", "U1", true, true),
                new StoreOrderRefundService.RefundCmd(order, amount, "客人退货", key));
    }

    /** 订单状态|已退金额 */
    static String state(JdbcTemplate jdbc, String order) {
        return jdbc.queryForObject("SELECT CONCAT(status,'|',refunded_minor) FROM ord_store_order"
                + " WHERE store_order_no=?", String.class, order);
    }

    @Configuration
    static class PlatformStock {
        @Bean
        @Primary
        StockPortImpl platformStock(SkuSqlMapper skus, StockLockSqlMapper locks, StoreSkuSqlMapper storeSkus) {
            return new StockPortImpl(skus, locks, storeSkus, mock(StoreStockReader.class));
        }

        /** 执行占用表没装（模板库里没有）：守卫按「没装」放行，与没开美业的零售部署相同 */
        @Bean
        ExecutionStockRetentionGuard retentionGuard(DataSource ds) {
            return new ExecutionStockRetentionGuard(mock(ExecutionRetentionMapper.class),
                    new ExecutionStockRetentionSchemaVerifier(ds, "flyway_schema_history", null));
        }

        @Bean
        StoreSkuWrites storeSkuWrites() {
            return mock(StoreSkuWrites.class);
        }

        @Bean
        OriginalStockRestoreService originalStockRestore() {
            return mock(OriginalStockRestoreService.class);
        }
    }
}
