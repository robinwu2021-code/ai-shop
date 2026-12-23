package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeHandler;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.common.data.scope.DataScopeTableRegistry;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.trade.dto.PaymentExceptionVO;
import ai.neargo.shop.trade.entity.OrdPaymentExceptionNotice;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.PaymentExceptionNoticeMapper;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import ai.neargo.shop.trade.service.PaymentExceptionNotices.Notice;
import ai.neargo.shop.trade.service.impl.PaymentExceptionNoticesImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** TDD-多收付款通知接收 AC5–AC7：在模块迁移 {@code db/n_trade} 建出的库上，用真实 Mapper 登记和读取。各用例用自己的单号。 */
class PaymentExceptionNoticeMysqlTest {

    private static JdbcTemplate root;
    private static String schema;
    private static JdbcTemplate db;
    private static PaymentExceptionNotices notices;

    @BeforeAll
    static void buildDatabaseFromModuleMigrations() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "trade_fw_exc_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + schema);
        var ds = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
        TradeSchemaConfig.migrate(ds, "classpath:db/n_trade");

        var scopes = new DataScopeTableRegistry();
        scopes.register("ord_store_order", Map.of(ScopeDim.MERCHANT, "entity_no"));
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new DataPermissionInterceptor(new DataScopeHandler(scopes)));
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addInterceptor(interceptor);
        var global = new GlobalConfig();
        global.setMetaObjectHandler(new AuditMetaObjectHandler());
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(configuration);
        factory.setGlobalConfig(global);
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(PaymentExceptionNoticeMapper.class);
        session.getConfiguration().addMapper(OfflinePaymentMapper.class);
        db = new JdbcTemplate(ds);
        notices = new PaymentExceptionNoticesImpl(session.getMapper(PaymentExceptionNoticeMapper.class),
                session.getMapper(OfflinePaymentMapper.class));
    }

    @AfterAll
    static void dropDatabase() {
        if (root != null) root.execute("DROP DATABASE IF EXISTS " + schema);
    }

    @AfterEach
    void clearScope() {
        DataScopeContext.clear();
    }

    @Test
    void aRepeatedNoticeIsStoredOnceAndTheResultIsFilledInLater() {
        var order = order("OS-A", null, "E1", "S1");
        assertThat(notices.record(open("EX-A", "STORE_ORDER", "OS-A"))).isTrue();
        assertThat(notices.record(open("EX-A", "STORE_ORDER", "OS-A"))).isFalse();
        assertThat(notices.ofStore(order)).containsExactly(
                new PaymentExceptionVO(12345, "TWD", "LATE", null, null, 1_766_000_000_123L, null));

        assertThat(notices.record(closed("EX-A", "STORE_ORDER", "OS-A", "RETURNED", "RF-A"))).isTrue();
        assertThat(notices.record(closed("EX-A", "STORE_ORDER", "OS-A", "RETURNED", "RF-A"))).isFalse();
        assertThat(notices.ofStore(order)).containsExactly(new PaymentExceptionVO(12345, "TWD", "LATE", "RETURNED",
                "RF-A", 1_766_000_000_123L, 1_766_000_100_456L));
        assertThat(rows("EX-A")).isEqualTo(1);
    }

    @Test
    void theResultMayArriveFirstAndIsNeverPutBackToPending() {
        var order = order("OS-B", null, "E1", "S1");
        assertThat(notices.record(closed("EX-B", "STORE_ORDER", "OS-B", "IGNORED", null))).isTrue();
        assertThat(notices.record(open("EX-B", "STORE_ORDER", "OS-B"))).isFalse();
        assertThat(notices.record(closed("EX-B", "STORE_ORDER", "OS-B", "RETURNED", "RF-B"))).as("已有结果不改").isFalse();
        assertThat(notices.ofStore(order)).singleElement()
                .extracting(PaymentExceptionVO::result, PaymentExceptionVO::refundNo).containsExactly("IGNORED", null);
        assertThat(rows("EX-B")).isEqualTo(1);
    }

    @Test
    void noticesArrivingTogetherLeaveOneRowWithTheResult() throws Exception {
        for (int i = 0; i < 10; i++) {
            String no = "EX-C" + i;
            var barrier = new CyclicBarrier(4);
            List<Callable<Boolean>> calls = List.of(() -> at(barrier, open(no, "PAY_GROUP", "PG-C")),
                    () -> at(barrier, open(no, "PAY_GROUP", "PG-C")),
                    () -> at(barrier, closed(no, "PAY_GROUP", "PG-C", "RETURNED", "RF-C")),
                    () -> at(barrier, closed(no, "PAY_GROUP", "PG-C", "RETURNED", "RF-C")));
            try (var pool = Executors.newFixedThreadPool(4)) {
                for (var done : pool.invokeAll(calls)) done.get();
            }
            assertThat(db.queryForList("SELECT CONCAT(result,'|',refund_no) FROM ord_payment_exception_notice"
                    + " WHERE exception_no=?", String.class, no)).containsExactly("RETURNED|RF-C");
        }
    }

    @Test
    void aNoticeWithoutAMatchingOrderIsStillStored() {
        assertThat(notices.record(open("EX-D", "MALL_ORDER", "NO-SUCH-ORDER"))).isTrue();
        assertThat(rows("EX-D")).isEqualTo(1);
    }

    /** 合并付款涉及两家店：任一家店、只管一家的运营都看不到，管两家的和不限范围的看得到 */
    @Test
    void aCombinedPaymentIsShownOnlyToThoseWhoSeeEveryStore() {
        var first = order("OS-E1", "PG-E", "E1", "S1");
        var second = order("OS-E2", "PG-E", "E2", "S2");
        notices.record(open("EX-E", "MALL_ORDER", "PG-E"));

        assertThat(notices.ofStore(first)).isEmpty();
        assertThat(notices.ofStore(second)).isEmpty();
        DataScopeContext.set(DataScopeSpec.of(ScopeDim.MERCHANT, Set.of("E1")));
        assertThat(notices.ofScope(first)).isEmpty();
        DataScopeContext.set(DataScopeSpec.of(ScopeDim.MERCHANT, Set.of("E1", "E2")));
        assertThat(notices.ofScope(first)).hasSize(1);
        DataScopeContext.clear();
        assertThat(DataScopeContext.executeWithoutScope(() -> notices.ofScope(second))).hasSize(1);
    }

    @Test
    void aCombinedPaymentOfOneStoreIsShownToThatStore() {
        var order = order("OS-F", "PG-F", "E1", "S1");
        for (String type : List.of("MALL_ORDER", "PAY_GROUP", "FOOD_CHECK")) notices.record(open("EX-F-" + type, type, "PG-F"));
        assertThat(notices.ofStore(order)).hasSize(3);
    }

    /** 「＋收款」的单号不是订单号：按支付单号从这张订单的收款记录找；号码碰巧一样的别种单不算 */
    @Test
    void aDirectCollectionIsFoundThroughTheOrdersPaymentRecord() {
        var order = order("OS-G", null, "E1", "S1");
        db.update("INSERT INTO ord_payment (tenant_no,record_no,store_order_no,entity_no,store_no,purpose,source,method,"
                + "amount_minor,currency,status,pay_order_no) VALUES ('MAIN','R-G','OS-G','E1','S1','PAY','COLLECT','QR',"
                + "12345,'TWD','CONFIRMED','PYO-EX-G')");
        notices.record(open("EX-G", "BIZ_COLLECT", "COLLECT-1"));
        notices.record(open("EX-G2", "BIZ_COLLECT", "OS-G"));
        notices.record(open("EX-G3", "MALL_ORDER", "OS-G"));
        assertThat(notices.ofStore(order)).hasSize(1);
        assertThat(notices.ofStore(order("OS-G9", null, "E1", "S1"))).isEmpty();
    }

    /** AC7：登记、补结果前后，订单行与收款行一个字都不变，也没有新的收款或退款 */
    @Test
    void ordersAndMoneyRecordsStayUntouched() {
        order("OS-H", "PG-H", "E1", "S1");
        var before = money();
        notices.record(open("EX-H", "PAY_GROUP", "PG-H"));
        notices.record(closed("EX-H", "PAY_GROUP", "PG-H", "RETURNED", "RF-H"));
        assertThat(money()).isEqualTo(before);
    }

    private static List<List<Map<String, Object>>> money() {
        return List.of(db.queryForList("SELECT * FROM ord_store_order ORDER BY id"),
                db.queryForList("SELECT * FROM ord_pay_group ORDER BY id"),
                db.queryForList("SELECT * FROM ord_payment ORDER BY id"),
                db.queryForList("SELECT * FROM ord_refund_obligation ORDER BY id"));
    }

    private static Boolean at(CyclicBarrier barrier, Notice notice) throws Exception {
        barrier.await();
        return notices.record(notice);
    }

    private static long rows(String exceptionNo) {
        return db.queryForObject("SELECT COUNT(*) FROM ord_payment_exception_notice WHERE exception_no=?", Long.class,
                exceptionNo);
    }

    private static Notice open(String no, String bizType, String bizNo) {
        return new Notice(no, OrdPaymentExceptionNotice.LATE, "S1", bizType, bizNo, "PYO-" + no, "PAY-" + no, 12345,
                "TWD", 1_766_000_000_123L, null, null, null);
    }

    private static Notice closed(String no, String bizType, String bizNo, String result, String refundNo) {
        return new Notice(no, OrdPaymentExceptionNotice.LATE, "S1", bizType, bizNo, "PYO-" + no, "PAY-" + no, 12345,
                "TWD", 1_766_000_000_123L, result, refundNo, 1_766_000_100_456L);
    }

    private static OrdSubOrder order(String no, String payGroupNo, String entityNo, String storeNo) {
        db.update("INSERT INTO ord_store_order (tenant_no,store_order_no,pay_group_no,entity_no,store_no,order_kind,status,"
                + "pay_amount) VALUES ('MAIN',?,?,?,?,'NORMAL','COMPLETED',500)", no, payGroupNo, entityNo, storeNo);
        var order = new OrdSubOrder();
        order.setTenantNo("MAIN");
        order.setStoreOrderNo(no);
        order.setPayGroupNo(payGroupNo);
        order.setEntityNo(entityNo);
        order.setStoreNo(storeNo);
        return order;
    }
}
