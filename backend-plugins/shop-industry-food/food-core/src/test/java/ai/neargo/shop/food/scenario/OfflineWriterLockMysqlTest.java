package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.mapper.OfflineDraftMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 同一家店的几台设备同时续租、交离线草稿：一个等一个，不互等死锁。行锁只有真 MySQL 才测得出来 */
@EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
class OfflineWriterLockMysqlTest {
    private static final int THREADS = 6;
    private static final int ROUNDS = 40;

    private final String catalog = "food_offline_lock_" + UUID.randomUUID().toString().replace("-", "");
    private JdbcTemplate admin;
    private JdbcTemplate sql;
    private OfflineDraftMapper drafts;
    private TransactionTemplate tx;

    @BeforeEach
    void create() {
        String url = System.getenv("FOOD_TEST_JDBC_URL");
        assertThat(url).matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/(?:mysql|information_schema)");
        admin = new JdbcTemplate(source(url));
        admin.execute("CREATE DATABASE " + catalog);
        var data = source(url.substring(0, url.lastIndexOf('/') + 1) + catalog);
        new ResourceDatabasePopulator(new ClassPathResource("db/industry/food/V31__food_offline_draft_evidence.sql"))
                .execute(data);
        sql = new JdbcTemplate(data);
        drafts = new OfflineDraftMapper(data);
        tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        // 与离线草稿服务同一隔离级别
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @AfterEach
    void drop() {
        if (admin != null) admin.execute("DROP DATABASE IF EXISTS " + catalog);
    }

    @Test
    void devicesOfAStoreThatAlreadyHasAWriter() throws Exception {
        advance("S1");

        assertThat(together(round -> "S1")).isEmpty();

        assertThat(sql.queryForObject("SELECT fence FROM fnb_offline_writer", Long.class))
                .isEqualTo(1L + THREADS * ROUNDS);
    }

    @Test
    void devicesOfAStoreUsingItForTheFirstTime() throws Exception {
        assertThat(together(round -> "S" + round)).isEmpty();

        assertThat(sql.queryForList("SELECT fence FROM fnb_offline_writer", Long.class))
                .hasSize(ROUNDS).containsOnly((long) THREADS);
    }

    /** 每一轮大家同时开始，各自一个事务；返回没成的 */
    private List<String> together(IntFunction<String> store) throws Exception {
        var gate = new CyclicBarrier(THREADS);
        var pool = Executors.newFixedThreadPool(THREADS);
        try {
            var running = new ArrayList<Future<List<String>>>();
            for (int thread = 0; thread < THREADS; thread++)
                running.add(pool.submit(() -> {
                    var failed = new ArrayList<String>();
                    for (int round = 0; round < ROUNDS; round++) {
                        gate.await(30, TimeUnit.SECONDS);
                        try {
                            advance(store.apply(round));
                        } catch (RuntimeException failure) {
                            failed.add(String.valueOf(failure.getMessage()));
                        }
                    }
                    return failed;
                }));
            var failed = new ArrayList<String>();
            for (var one : running) failed.addAll(one.get(120, TimeUnit.SECONDS));
            return failed;
        } finally {
            pool.shutdownNow();
        }
    }

    /** 读到的凭证号加一再写回：锁没拿住就会少加 */
    private void advance(String store) {
        tx.executeWithoutResult(status -> {
            var now = Instant.now();
            var row = drafts.lockWriter("E", store, now);
            drafts.lease("E", store, "D", 1, "K", UUID.randomUUID().toString().substring(0, 32),
                    row.number("fence") + 1, now, now);
        });
    }

    private static DriverManagerDataSource source(String url) {
        return new DriverManagerDataSource(url, System.getenv().getOrDefault("FOOD_TEST_DB_USER", "root"),
                System.getenv().getOrDefault("FOOD_TEST_DB_PASSWORD", ""));
    }
}
