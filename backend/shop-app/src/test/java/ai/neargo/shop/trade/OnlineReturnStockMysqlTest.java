package ai.neargo.shop.trade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 线上单按原锁行归还（TDD-退款后归还补全 §2.8）里门店单没有的情形：一个锁定单号下挂几张商家订单、同一 SKU 几行、
 * 归还与售后标记同一个事务。锁行直接铺，只看归还这一步；从下单走到退款见 {@code OnlineAfterSaleStockFlowTest}。
 */
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = ".+")
@SpringJUnitConfig({StoreOrderMysqlTest.Config.class, StoreOrderRefundStockMysqlTest.PlatformStock.class,
        OnlineReturnStockMysqlTest.OwnContext.class})
class OnlineReturnStockMysqlTest {

    /** 每个测试类跑完都删库；多这一个配置，就不会拿到别的类缓存着、库已经删掉的上下文 */
    @Configuration
    static class OwnContext {
    }

    @Autowired StockPort stock;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void emptyStock() {
        StoreOrderRefundStockMysqlTest.stockTables(jdbc);
        StoreOrderRefundStockMysqlTest.presaleColumns(jdbc);
        jdbc.update("DELETE FROM prd_stock_lock");
        jdbc.update("DELETE FROM prd_store_sku");
        jdbc.update("UPDATE prd_sku SET presale_quota=5,sold_count=3 WHERE sku_no='SKU-A'");
        balance("S1", "SKU-A", 8);
        balance("S2", "SKU-A", 8);
        balance("S1", "SKU-X", 8);
    }

    @AfterAll
    static void dropSchema() {
        StoreOrderMysqlTest.dropSchema();
    }

    /** 合并付款：两张商家订单同一个 SKU，一张占预售额度、一张扣现货 —— 只动自己那一张扣过的地方 */
    @Test
    void eachMerchantOrderGivesBackToItsOwnSource() {
        deducted("SO-1", "SKU-A", null, true, 3);
        deducted("SO-2", "SKU-A", "S2", false, 2);

        giveBack("SO-2", item("SKU-A", 2));
        assertEquals("8|10|3", stockA());
        giveBack("SO-1", item("SKU-A", 3));
        assertEquals("8|10|0", stockA());
    }

    /** 正价与赠品是两行订单行、一行锁：件数合并后再对 */
    @Test
    void linesOfTheSameSkuAreAddedUp() {
        deducted("SO-1", "SKU-A", "S1", false, 3);
        giveBack("SO-1", item("SKU-A", 2), item("SKU-A", 1));
        assertEquals("11|8|3", stockA());
    }

    /** 分两次退：两次都还到同一处 */
    @Test
    void partialReturnsAddUpToTheOriginalDeduction() {
        deducted("SO-1", "SKU-A", "S1", false, 3);
        giveBack("SO-1", item("SKU-A", 1));
        giveBack("SO-1", item("SKU-A", 2));
        assertEquals("11|8|3", stockA());
    }

    /** 同一 SKU 从两处扣的：全退时各还各的；只退一部分分不清是哪一处，不猜 */
    @Test
    void splitSourcesComeBackInFullButNotInPart() {
        deducted("SO-1", "SKU-A", "S1", false, 2);
        deducted("SO-1", "SKU-A", null, true, 1);
        assertThrows(BizException.class, () -> giveBack("SO-1", item("SKU-A", 1)));
        assertEquals("8|8|3", stockA());
        giveBack("SO-1", item("SKU-A", 3));
        assertEquals("10|8|2", stockA());
    }

    /** 要还的比扣的多、没有扣过、库存行没了：都抛错，同一次里已经还了的一起撤回 */
    @Test
    void whatCannotBeGivenBackThrowsAndLeavesNothingBehind() {
        deducted("SO-1", "SKU-A", "S1", false, 2);
        deducted("SO-1", "SKU-X", "S1", false, 1);
        assertThrows(BizException.class, () -> giveBack("SO-1", item("SKU-A", 3)));
        assertThrows(BizException.class, () -> giveBack("SO-9", item("SKU-A", 1)));
        jdbc.update("DELETE FROM prd_store_sku WHERE sku_no='SKU-X'");
        assertThrows(BizException.class, () -> giveBack("SO-1", item("SKU-A", 2), item("SKU-X", 1)));
        assertEquals("8|8|3", stockA());
    }

    /** 外层退款接住异常照常提交：只撤回归还；外层回滚则归还一起回滚（重复归还就靠这个） */
    @Test
    void theReturnFollowsTheCallersTransactionButItsFailureDoesNotSinkIt() {
        deducted("SO-1", "SKU-A", "S1", false, 2);
        var caller = new TransactionTemplate(transactions);
        caller.executeWithoutResult(tx -> {
            jdbc.update("UPDATE prd_sku SET sold_count=4 WHERE sku_no='SKU-A'");
            assertThrows(BizException.class, () -> giveBack("SO-1", item("SKU-A", 9)));
        });
        assertEquals("8|8|4", stockA(), "外层自己的写入照常提交");

        caller.executeWithoutResult(tx -> {
            giveBack("SO-1", item("SKU-A", 2));
            tx.setRollbackOnly();
        });
        assertEquals("8|8|4", stockA(), "标记没记上，归还也不算");
    }

    private void giveBack(String order, SkuQty... items) {
        stock.restoreOriginal("RF-AS-1", "PG-1", order, List.of(items));
    }

    private static SkuQty item(String sku, int qty) {
        return new SkuQty(sku, qty, "S1");
    }

    private void deducted(String order, String sku, String store, boolean presale, int qty) {
        jdbc.update("INSERT INTO prd_stock_lock(lock_no,fulfillment_ref,sku_no,store_no,presale,qty,status)"
                + " VALUES('PG-1',?,?,?,?,?,'CONFIRMED')", order, sku, store, presale ? 1 : 0, qty);
    }

    private void balance(String store, String sku, int qty) {
        jdbc.update("INSERT INTO prd_store_sku(tenant_no,store_no,entity_no,sku_no,market,sellable_qty,locked_qty)"
                + " VALUES('MAIN',?,'E1',?,'CN',?,0)", store, sku, qty);
    }

    /** SKU-A：S1 可售|S2 可售|预售已售 */
    private String stockA() {
        return jdbc.queryForObject("SELECT CONCAT((SELECT sellable_qty FROM prd_store_sku WHERE sku_no='SKU-A' AND store_no='S1'),"
                + "'|',(SELECT sellable_qty FROM prd_store_sku WHERE sku_no='SKU-A' AND store_no='S2'),'|',sold_count)"
                + " FROM prd_sku WHERE sku_no='SKU-A'", String.class);
    }
}
