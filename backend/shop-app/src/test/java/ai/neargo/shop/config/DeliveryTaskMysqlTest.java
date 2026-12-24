package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort.StoreStaff;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.CourierTaskMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.service.CourierTaskService.Scope;
import ai.neargo.shop.trade.service.CourierTaskService.StoreTask;
import ai.neargo.shop.trade.service.CourierTaskService.Task;
import ai.neargo.shop.trade.service.DeliveryTaskCodes.Status;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.impl.CourierTaskServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 自送配送任务的 SQL 与锁（TDD-自送配送任务指派 §2.3、§2.4）：在模块迁移 {@code db/n_trade} 从零建出的 MySQL 上跑真实 Mapper。
 *
 * <p>订单那一侧用替身，只保留「锁住订单行」；订单状态怎么走由 DeliveryTaskFlowTest 在整个应用里验证。
 */
class DeliveryTaskMysqlTest {
    private static final Scope BOSS = new Scope("E1", "S1", "boss");

    private static JdbcTemplate root;
    private static String schema;
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static CourierTaskServiceImpl tasks;

    @BeforeAll
    static void buildDatabaseFromModuleMigrations() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "trade_fw_delivery_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + schema);
        var ds = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
        TradeSchemaConfig.migrate(ds, "classpath:db/n_trade");
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(CourierTaskMapper.class);
        configuration.addMapper(StatusCasMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(configuration);
        var session = new SqlSessionTemplate(factory.getObject());
        var locks = session.getMapper(StatusCasMapper.class);
        db = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var orders = mock(MerchantOrderService.class);
        doAnswer(call -> locks.lockOrder(call.getArgument(2))).when(orders).lockForDelivery(any(), any(), any());
        var staff = mock(StoreStaffPort.class);
        when(staff.staffWith(any(), any(), any()))
                .thenReturn(List.of(new StoreStaff("A", "阿明"), new StoreStaff("B", null)));
        tasks = new CourierTaskServiceImpl(session.getMapper(CourierTaskMapper.class), locks, orders, staff,
                mock(MerchantQueryPort.class));
    }

    @AfterAll
    static void dropDatabase() {
        if (root != null) root.execute("DROP DATABASE IF EXISTS " + schema);
    }

    @Test
    void aTaskIsWrittenStartedAndDelivered() {
        String order = order();
        StoreTask task = tx.execute(s -> tasks.assign(BOSS, order, "A", null));
        assertThat(db.queryForMap("SELECT entity_no,store_no,pay_group_no,source_system,source_type,source_no,"
                + "fulfillment_kind,status,stage,rider_ref,created_by FROM ord_fulfillment WHERE fulfillment_no=?",
                task.taskNo())).containsEntry("entity_no", "E1").containsEntry("store_no", "S1")
                .containsEntry("pay_group_no", "P-" + order).containsEntry("source_system", "SELF")
                .containsEntry("source_type", "SUB_ORDER").containsEntry("source_no", order)
                .containsEntry("fulfillment_kind", "SELF_DELIVERY").containsEntry("status", Status.PENDING)
                .containsEntry("stage", "RIDER_ASSIGNED").containsEntry("rider_ref", "MCH_ACTOR:A")
                .containsEntry("created_by", "boss");
        assertThat(mine("A", order)).containsExactly(new Task(order, "FULFILLING", Status.PENDING, null));
        assertThat(mine("B", order)).isEmpty();

        tx.executeWithoutResult(s -> tasks.start("E1", "S1", "A", order));
        assertThat(mine("A", order)).containsExactly(new Task(order, "FULFILLING", Status.DOING, null));
        tx.executeWithoutResult(s -> tasks.complete("E1", "S1", "A", order));
        assertThat(mine("A", order)).isEmpty();
        assertThat(tasks.storeTasks(BOSS, order, Status.DELIVERED, 1, 20)).satisfies(page -> {
            assertThat(page.total()).isEqualTo(1);
            assertThat(page.records().getFirst().deliveredAt()).isNotNull();
        });
    }

    @Test
    void anUnfinishedTaskShowsAsClosedOnceItsOrderEnds() {
        String order = order();
        tx.executeWithoutResult(s -> tasks.assign(BOSS, order, "A", null));
        for (String change : List.of("status='COMPLETED'", "status='WAIT_FULFILL',fulfillment='EXPRESS'")) {
            db.update("UPDATE ord_store_order SET " + change + " WHERE store_order_no=?", order);
            assertThat(mine("A", order)).as(change).isEmpty();
            assertThat(tasks.storeTasks(BOSS, order, Status.PENDING, 1, 20).total()).as(change).isZero();
            assertThat(tasks.storeTasks(BOSS, order, null, 1, 20).records()).as(change)
                    .extracting(StoreTask::status).containsExactly(Status.CLOSED);
        }
    }

    @Test
    void twoManagersAssigningAtOnceLeaveExactlyOneOpenTask() throws Exception {
        String order = order();
        var go = new CountDownLatch(1);
        List<Object> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<Object>> running = new ArrayList<>();
            for (String courier : List.of("A", "B")) {
                Callable<Object> assign = () -> {
                    go.await();
                    try {
                        return tx.execute(s -> tasks.assign(BOSS, order, courier, null));
                    } catch (BizException e) {
                        return e.errorCode();
                    }
                };
                running.add(pool.submit(assign));
            }
            go.countDown();
            for (var r : running) results.add(r.get());
        }
        assertThat(results).filteredOn(StoreTask.class::isInstance).hasSize(1);
        assertThat(results).contains(ErrorCode.CONFLICT);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_fulfillment WHERE store_order_no=?", Integer.class,
                order)).isEqualTo(1);
    }

    private static List<Task> mine(String actor, String order) {
        return tasks.tasks("E1", "S1", actor).stream().filter(t -> t.storeOrderNo().equals(order)).toList();
    }

    private static String order() {
        String no = "SUB" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        db.update("INSERT INTO ord_store_order (tenant_no,store_order_no,pay_group_no,entity_no,store_no,fulfillment,"
                + "status) VALUES ('MAIN',?,?,'E1','S1','MERCHANT_DELIVERY','WAIT_FULFILL')", no, "P-" + no);
        return no;
    }
}
