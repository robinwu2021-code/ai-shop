package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.trade.delivery.IndustryLineProgress;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentLifecycleService;
import ai.neargo.shop.trade.service.IndustryFulfillmentService;
import ai.neargo.shop.trade.service.OrderService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 主库与交易库分开时的付款确认与履约登记（非餐饮交接清单 X11）。
 *
 * <p>交易库另建一个，主库删掉这条链路用到的交易表：谁拿错句柄，当场报缺表；谁开错事务，失败后留得下半截数据。
 * 发件箱与正式环境同一配置（统一发件箱，经业务库连接写主库的表）；不开投递，只看事件有没有落下。
 */
@SpringBootTest(properties = {"shop.outbox.enabled=false", "shop.outbox.sources.platform.mode=unified",
        "shop.outbox.sources.platform.same-instance-common=true"})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
class OrderPaidSplitDatabaseMysqlTest {
    private static final String TRADE = "shopt_paid_"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static final List<String> TRADE_ONLY = List.of("ord_pay_group", "ord_store_order", "ord_item",
            "ord_status_log", "ord_payment", "biz_print_fact", "ord_industry_order_source", "ord_fulfillment",
            "ord_fulfillment_unit", "ord_after_sale", "ord_after_sale_item");

    @Autowired OrderService orders;
    @Autowired IndustryLineProgress progress;
    @Autowired OrderItemMapper items;
    @Autowired StoreOrderMapper storeOrders;
    @Autowired IndustryOrderAmendmentMapper amendments;
    @Autowired IndustryFulfillmentService fulfillments;
    @Autowired JdbcTemplate main;
    @Autowired @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource tradeSource;
    @Autowired @Qualifier(ModuleDataSources.TRADE_TX_MANAGER)
    PlatformTransactionManager tradeTransactions;
    @MockitoSpyBean PaymentLifecycleService payments;

    private JdbcTemplate trade;
    private final String entity = "E" + uid();
    private final String store = "S" + uid();
    private final String order = "PG" + uid();
    private final String storeOrder = "SO" + uid();

    @DynamicPropertySource
    static void split(DynamicPropertyRegistry registry) throws SQLException {
        new JdbcTemplate(source("")).execute("CREATE DATABASE `" + TRADE + "`");
        try (var connection = source(TRADE).getConnection()) {
            ScriptUtils.executeSqlScript(connection, new EncodedResource(
                    new ClassPathResource("schema-mysql-test.sql"), StandardCharsets.UTF_8),
                    false, false, "--", "$$", "/*", "*/");
        }
        registry.add("shop.datasources.paidtrade.url", () -> url(TRADE));
        registry.add("shop.datasources.paidtrade.username", () -> env("SHOP_TEST_MYSQL_USER", "root"));
        registry.add("shop.datasources.paidtrade.password", () -> env("SHOP_TEST_MYSQL_PASSWORD", "shoptest"));
        registry.add("shop.modules.trade.datasource", () -> "paidtrade");
        registry.add("shop.modules.product.datasource", () -> "paidtrade");
    }

    @AfterAll
    static void dropTradeDatabase() {
        new JdbcTemplate(source("")).execute("DROP DATABASE IF EXISTS `" + TRADE + "`");
    }

    @BeforeEach
    void unpaidOnlineOrder() {
        trade = new JdbcTemplate(tradeSource);
        assertThat(trade.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(TRADE);
        main.execute("SET FOREIGN_KEY_CHECKS=0");
        TRADE_ONLY.forEach(table -> main.execute("DROP TABLE IF EXISTS " + table));
        main.update("INSERT INTO mch_payment_merchant(entity_no,store_no,pay_channel,apply_status,created_at,"
                + "updated_at)"
                + " VALUES (?,?,'NEWEBPAY','ACTIVE',NOW(),NOW())", entity, store);
        trade.update("INSERT INTO ord_pay_group(tenant_no,pay_group_no,user_no,identity_revision,status,"
                + "currency,goods_amount,"
                + "freight_amount,discount_amount,pay_amount,created_at,updated_at)"
                + " VALUES ('MAIN',?,'U-PAID',1,'WAIT_PAY','TWD',12000,0,0,12000,NOW(),NOW())", order);
        trade.update("INSERT INTO ord_store_order(tenant_no,store_order_no,pay_group_no,user_no,"
                + "identity_revision,entity_no,store_no,"
                + "entity_name,status,fulfillment,currency,goods_amount,freight_amount,discount_amount,pay_amount,"
                + "created_at,updated_at) VALUES ('MAIN',?,?,'U-PAID',1,?,?,'分库门店','WAIT_PAY','STORE_PICKUP','TWD',"
                + "12000,0,0,12000,NOW(),NOW())", storeOrder, order, entity, store);
        trade.update("INSERT INTO ord_item(tenant_no,store_order_no,pay_group_no,goods_no,sku_no,title,price,"
                + "qty,amount,"
                + "paid_share_minor,created_at,updated_at) VALUES ('MAIN',?,?,'G1','K1','牛肉面',12000,1,12000,12000,"
                + "NOW(),NOW())", storeOrder, order);
        doReturn(new SettlePort.PaymentReceipt("PAY1", order, "U-PAID", "NEWEBPAY", "T1", 12000L, "TWD", "SUCCESS",
                null, "OUT1")).when(payments).readConfirmed(eq(order), any(), any());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void repeatedCallbackPaysTheOrderAndCountsTheQuotaOnce(CapturedOutput logs) {
        orders.markPaid(order, "NEWEBPAY", "T1");
        orders.markPaid(order, "NEWEBPAY", "T1");

        assertPaidOnce();
        assertThat(logs.getAll()).as("付款成功不该留下提交后动作失败的错误日志").doesNotContain("[after-commit]");
    }

    /** 最后几步失败时一样都不留；渠道重推后补得上，额度不会加两次。 */
    @Test
    void failedConfirmationLeavesNothingBehindAndTheRetryCompletes() {
        trade.execute("RENAME TABLE biz_print_fact TO biz_print_fact_away");
        try {
            assertThatThrownBy(() -> orders.markPaid(order, "NEWEBPAY", "T1")).hasMessageContaining("biz_print_fact");
        } finally {
            trade.execute("RENAME TABLE biz_print_fact_away TO biz_print_fact");
        }
        assertThat(status("ord_pay_group", "pay_group_no", order)).isEqualTo("WAIT_PAY");
        assertThat(status("ord_store_order", "store_order_no", storeOrder)).isEqualTo("WAIT_PAY");
        assertThat(count(trade, "ord_payment WHERE store_order_no=?", storeOrder)).isZero();
        assertThat(quota()).isZero();
        assertThat(paidEvents()).isZero();

        orders.markPaid(order, "NEWEBPAY", "T1");

        assertPaidOnce();
    }

    /** 当面收款由商家端先开交易库事务：它回滚，付款事件不能已经发出去。 */
    @Test
    void offlineConfirmationFollowsTheCallersTradeTransaction() {
        trade.update("UPDATE ord_pay_group SET status='WAIT_OFFLINE_PAY',pay_channel='OFFLINE' WHERE pay_group_no=?",
                order);

        confirmOffline(true);
        assertThat(status("ord_pay_group", "pay_group_no", order)).isEqualTo("WAIT_OFFLINE_PAY");
        assertThat(paidEvents()).isZero();

        confirmOffline(false);
        assertThat(status("ord_pay_group", "pay_group_no", order)).isEqualTo("PAID");
        assertThat(paidEvents()).isEqualTo(1);
    }

    @Test
    void fulfillmentProgressIsKeptInTheTradeDatabase() {
        DataScopeContext.executeWithoutScope(() -> {
            trade.update("UPDATE ord_item SET qty=2,sale_quantity=2 WHERE store_order_no=?", storeOrder);
            var line = items.selectOne(Wrappers.<OrdItem>lambdaQuery().eq(OrdItem::getStoreOrderNo, storeOrder));
            var sub = storeOrders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                    .eq(OrdSubOrder::getStoreOrderNo, storeOrder));
            progress.deliver(sub, line, BigDecimal.ONE, "U1");
            progress.deliver(sub, line, BigDecimal.TWO, "U1");
            assertThat(progress.of(line).done()).isEqualByComparingTo("2");
            return null;
        });
        assertThat(count(trade, "ord_fulfillment_unit WHERE store_order_no=? AND state='DONE'", storeOrder))
                .isEqualTo(1);
        assertThat(amendments.pendingAmendments("MAIN", storeOrder)).isZero();
        assertThat(amendments.pending(1)).isEmpty();
        assertThat(fulfillments.recover(1)).isZero();
    }

    /** 与商家端确认收款同样的次序：先划延后动作的边界，再开交易库事务。 */
    private void confirmOffline(boolean rollback) {
        AfterCommit.withDeferredActions(() -> new TransactionTemplate(tradeTransactions).execute(s -> {
            orders.markPaid(order, "OFFLINE", "OFFLINE:U1");
            if (rollback) s.setRollbackOnly();
            return null;
        }));
    }

    private void assertPaidOnce() {
        assertThat(status("ord_pay_group", "pay_group_no", order)).isEqualTo("PAID");
        assertThat(status("ord_store_order", "store_order_no", storeOrder)).isEqualTo("WAIT_FULFILL");
        assertThat(count(trade, "ord_payment WHERE store_order_no=?", storeOrder)).isEqualTo(1);
        assertThat(count(trade, "biz_print_fact WHERE store_order_no=? AND scene='ORDER_PAID'", storeOrder))
                .isEqualTo(1);
        assertThat(quota()).isEqualTo(12000);
        assertThat(paidEvents()).isEqualTo(1);
    }

    private String status(String table, String key, String no) {
        return trade.queryForObject("SELECT status FROM " + table + " WHERE " + key + "=?", String.class, no);
    }

    private long quota() {
        return main.queryForObject("SELECT quota_used_minor FROM mch_payment_merchant WHERE entity_no=?", Long.class,
                entity);
    }

    private long paidEvents() {
        return count(main, "sys_outbox WHERE event_type='ORDER_PAID' AND aggregate_id=?", order);
    }

    private static long count(JdbcTemplate db, String from, Object... args) {
        return db.queryForObject("SELECT COUNT(*) FROM " + from, Long.class, args);
    }

    private static String uid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private static DataSource source(String db) {
        return new DriverManagerDataSource(url(db), env("SHOP_TEST_MYSQL_USER", "root"),
                env("SHOP_TEST_MYSQL_PASSWORD", "shoptest"));
    }

    private static String url(String db) {
        return env("SHOP_TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:" + env("SHOP_TEST_MYSQL_PORT", "3499")) + "/" + db
                + "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&connectionTimeZone=LOCAL"
                + "&forceConnectionTimeZoneToSession=true";
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
