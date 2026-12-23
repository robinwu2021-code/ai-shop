package ai.neargo.shop.trade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.mapper.StockLockSqlMapper;
import ai.neargo.shop.product.mapper.StoreSkuSqlMapper;
import ai.neargo.shop.product.port.StockPortImpl;
import ai.neargo.shop.product.service.OriginalStockRestoreService;
import ai.neargo.shop.product.service.StoreStockReader;
import ai.neargo.shop.product.service.impl.StoreSkuWrites;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;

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

    /** T2.3：按行退成的那几件当场归还；剩下的按金额退完时只还剩下的，合计回到建单前 */
    @Test
    void lineRefundPutsBackThoseUnitsAtOnceAndTheFullRefundOnlyTheRest() {
        seed("S1", 10);
        String order = sale(orders, "T23-LINE", 3);
        pay(cash, order, 7500);
        assertEquals("7|0", balance("S1"));

        refundLine(refunds, jdbc, order, 1, "T23-LINE-0001");
        assertEquals("COMPLETED|2500", state(jdbc, order));
        assertEquals("8|0", balance("S1"), "按行退一件：只还这一件");

        refundLine(refunds, jdbc, order, 1, "T23-LINE-0002");
        assertEquals("COMPLETED|5000", state(jdbc, order));
        assertEquals("9|0", balance("S1"));

        refund(refunds, order, null, "T23-LINE-0003");
        assertEquals("REFUNDED|7500", state(jdbc, order));
        assertEquals("10|0", balance("S1"), "退完：只还剩下的一件，合计不多还");
        assertEquals(List.of("CONFIRMED|3"), locks(order), "归还不改原锁");
    }

    /** 离线补传的单建单时没锁、付清时没扣（货已拿走，收银机另报线下卖出）：退多少都不去加库存，件数照记 */
    @Test
    void offlineImportedOrderNeverTookStockSoRefundsGiveNoneBack() {
        seed("S1", 10);
        String order = offlineSale(orders, "G26-OFFLINE", 3);
        pay(cash, order, 7500);
        assertEquals("10|0", balance("S1"), "补传：没扣过核心库存");
        assertEquals(List.of(), locks(order));

        refundLine(refunds, jdbc, order, 1, "G26-OFFLINE-0001");
        assertEquals(1, jdbc.queryForObject("SELECT refunded_qty FROM ord_item WHERE store_order_no=?", Integer.class,
                order));
        assertEquals("10|0", balance("S1"), "按行退：没扣过就不还");

        refund(refunds, order, null, "G26-OFFLINE-0002");
        assertEquals("REFUNDED|7500", state(jdbc, order));
        assertEquals("10|0", balance("S1"), "退完：没扣过就不还");
    }

    /*
     * 归还看的是这张单当初从哪里扣的（锁行），不看现在的库存设置（TDD-退款后归还补全 §2.5）。
     */

    /** 现货不够、占了预售额度的单：按行退、退完都只退预售额度，不凭空多出现货 */
    @Test
    void presaleQuotaComesBackAsPresaleQuota() {
        presaleColumns(jdbc);
        jdbc.update("UPDATE prd_sku SET presale_quota=5,sold_count=0 WHERE sku_no='SKU-A'");
        try {
            seed("", 1);
            String order = sale(orders, "G26-PRESALE", 3);
            pay(cash, order, 7500);
            assertEquals("1|0", balance(""), "现货不够，占的是预售额度");
            assertEquals(3, soldCount());

            refundLine(refunds, jdbc, order, 1, "G26-PRESALE-0001");
            assertEquals("1|0", balance(""));
            assertEquals(2, soldCount(), "按行退一件：额度退一件");

            refund(refunds, order, null, "G26-PRESALE-0002");
            assertEquals("REFUNDED|7500", state(jdbc, order));
            assertEquals("1|0", balance(""), "现货不变");
            assertEquals(0, soldCount(), "额度全部退回");
        } finally {
            jdbc.update("UPDATE prd_sku SET presale_quota=0,sold_count=0 WHERE sku_no='SKU-A'");
        }
    }

    /** 从主体库存池卖出、之后才启用分店库存：按行退、退完都还回池子，分店那一行不动 */
    @Test
    void stockSoldFromThePoolComesBackToThePoolAfterStoreStockIsOn() {
        seed("", 10);
        String order = sale(orders, "G26-SWITCH", 2);
        pay(cash, order, 5000);
        assertEquals("8|0", balance(""));
        seed("S1", 5);

        refundLine(refunds, jdbc, order, 1, "G26-SWITCH-0001");
        assertEquals("9|0", balance(""));
        refund(refunds, order, null, "G26-SWITCH-0002");
        assertEquals("REFUNDED|5000", state(jdbc, order));
        assertEquals("10|0", balance(""), "还回池子");
        assertEquals("5|0", balance("S1"), "分店没卖过这几件");
    }

    /** 要还的那一行库存已经没了：退款照样成，但要留下「待人工」；同一次里已经还了的另一件一起撤回，由人工整笔处理 */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void restoringToAMissingStockRowWarnsAndKeepsTheRefund(CapturedOutput output) {
        seed("S1", 10);
        seed("S1", "SKU-X", 10);
        String order = orders.create(StoreOrderMysqlTest.CLERK, new StoreOrderService.CreateCmd("K-G26-GONE",
                "POS-G26-GONE", "POS", "TWD", List.of(new StoreOrderService.LineCmd("SKU", "SKU-A", 2, 2500, null, null,
                null), new StoreOrderService.LineCmd("SKU", "SKU-X", 1, 600, null, null, null)), List.of(), null,
                null)).storeOrderNo();
        pay(cash, order, 5600);
        assertEquals("8|0", balance("S1"));
        jdbc.update("DELETE FROM prd_store_sku WHERE sku_no='SKU-X'");

        refund(refunds, order, null, "G26-GONE-0001");
        assertEquals("REFUNDED|5600", state(jdbc, order), "库存还不回去不回滚退款");
        assertEquals("8|0", balance("S1"), "一次归还全成或全不成");
        assertTrue(output.getAll().contains(order + " 已退完，归还库存失败，待人工"));
    }

    /** 没扣过库存的单（没有已确认的锁行）：不归还，也不当成失败 */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void orderThatNeverTookStockGivesNoneBack(CapturedOutput output) {
        seed("S1", 10);
        String order = sale(orders, "G26-NOLOCK", 2);
        jdbc.update("DELETE FROM prd_stock_lock WHERE lock_no=?", order);
        pay(cash, order, 5000);
        assertEquals("10|2", balance("S1"), "没有锁行：付清没扣");

        refund(refunds, order, null, "G26-NOLOCK-0001");
        assertEquals("REFUNDED|5000", state(jdbc, order));
        assertEquals("10|2", balance("S1"));
        assertFalse(output.getAll().contains(order + " 已退完，归还库存失败"));
        assertTrue(output.getAll().contains(order + " 没有扣过库存，不归还"));
    }

    private int soldCount() {
        return jdbc.queryForObject("SELECT sold_count FROM prd_sku WHERE sku_no='SKU-A'", Integer.class);
    }

    /** 装配里的 prd_sku 只有定价用到的列，这里补上预售的三列 */
    static void presaleColumns(JdbcTemplate jdbc) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()"
                + " AND table_name='prd_sku' AND column_name='presale_quota'", Integer.class) == 0) {
            jdbc.execute("ALTER TABLE prd_sku ADD COLUMN presale_quota INT NOT NULL DEFAULT 0,"
                    + " ADD COLUMN sold_count INT NOT NULL DEFAULT 0, ADD COLUMN cutoff_at DATETIME NULL");
        }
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
        seed(storeNo, "SKU-A", qty);
    }

    private void seed(String storeNo, String skuNo, int qty) {
        jdbc.update("INSERT INTO prd_store_sku(tenant_no,store_no,entity_no,sku_no,market,sellable_qty,locked_qty)"
                + " VALUES('MAIN',?,'E1',?,'CN',?,0)", storeNo, skuNo, qty);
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

    /** 断网时卖的 SKU-A（单价 2500）qty 件，联网后补传 */
    static String offlineSale(StoreOrderService orders, String tag, int qty) {
        return orders.importOffline(StoreOrderMysqlTest.CLERK, new StoreOrderService.OfflineImportCmd("K-" + tag,
                "POS-" + tag, "L-" + tag, "DEV-1", "STAFF-9", Instant.now(), "TWD", 2500L * qty, null, false, null,
                List.of(new StoreOrderService.OfflineLine("SKU-A", "紙巾", qty, 2500, 0, false, null)))).subOrderNo();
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

    /** 按行退这张单（只有一行）的 qty 件，金额由后端算 */
    static StoreOrderRefundService.RefundResult refundLine(StoreOrderRefundService refunds, JdbcTemplate jdbc,
            String order, int qty, String key) {
        long item = jdbc.queryForObject("SELECT id FROM ord_item WHERE store_order_no=?", Long.class, order);
        return refunds.refund(new StoreOrderRefundService.Scope("E1", "S1", "U1", true, true),
                new StoreOrderRefundService.RefundCmd(order, null, "客人退货", key,
                        List.of(new StoreOrderRefundService.LineQty(item, qty))));
    }

    /** 订单状态|已退金额 */
    static String state(JdbcTemplate jdbc, String order) {
        return jdbc.queryForObject("SELECT CONCAT(status,'|',refunded_minor) FROM ord_store_order"
                + " WHERE store_order_no=?", String.class, order);
    }

    /** 开事务注解：归还抛错时，退款事务还能不能提交，只有真实的事务边界才看得出来 */
    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class PlatformStock {
        /** 与线上未单独绑库时一样：各模块的事务管理器名字都指向同一个 */
        @Bean
        static BeanFactoryPostProcessor moduleTxManagers() {
            return factory -> ModuleDataSources.MODULES.forEach(module -> factory.registerAlias("transactionManager",
                    ModuleDataSources.txManager(module)));
        }

        @Bean
        @Primary
        StockPortImpl platformStock(SkuSqlMapper skus, StockLockSqlMapper locks, StoreSkuSqlMapper storeSkus) {
            return new StockPortImpl(skus, locks, storeSkus, mock(StoreStockReader.class));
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
