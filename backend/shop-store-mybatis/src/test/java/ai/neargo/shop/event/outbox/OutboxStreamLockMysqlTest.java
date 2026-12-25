package ai.neargo.shop.event.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.event.outbox.runtime.JdbcOutboxStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 几个事务同时往同一条流发事件：一个等一个，不死锁，流水号连续不重。行锁只有真 MySQL 才测得出来 */
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = "jdbc:mysql:.+")
class OutboxStreamLockMysqlTest {
    private static final int THREADS = 6;
    private static final int ROUNDS = 40;
    private static final List<String> EXISTING = List.of("CHECK:1", "ORDER:1", "SKU:1", "SKU:2", "TABLE:1");

    /** 流水号表的两种形状：迁移脚本建的用流键当主键，公共库里的是自增主键加流键唯一，两种撞键时锁的范围不同 */
    enum Shape { KEY_IS_PRIMARY, KEY_IS_UNIQUE }

    private final String url = System.getenv("COMMERCE_MYSQL_URL");
    private final String catalog = "outbox_lock_" + UUID.randomUUID().toString().replace("-", "");
    private final JdbcTemplate admin = new JdbcTemplate(source(url));
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private JdbcOutboxStore store;

    @AfterEach
    void drop() {
        admin.execute("DROP DATABASE IF EXISTS `" + catalog + "`");
    }

    @ParameterizedTest
    @EnumSource(Shape.class)
    void aStreamThatExists(Shape shape) throws Exception {
        create(shape);
        publish(List.of("SKU:1"));

        together(round -> List.of("SKU:1"));

        assertSequences(1, 1 + THREADS * ROUNDS);
    }

    @ParameterizedTest
    @EnumSource(Shape.class)
    void aStreamNobodyHasUsedYet(Shape shape) throws Exception {
        create(shape);

        together(round -> List.of("ORDER:%03d".formatted(round)));

        assertSequences(ROUNDS, THREADS);
    }

    /** 每个事务几条早就有的流，互相交叉 */
    @ParameterizedTest
    @EnumSource(Shape.class)
    void existingStreamsThatCross(Shape shape) throws Exception {
        create(shape);
        publish(EXISTING);

        together(round -> some(EXISTING, 3));

        assertSequences(EXISTING.size(), null);
    }

    /** 同上，每个事务另外还建一条只有自己用的新流：像各下各的单、又动到同一个商品 */
    @ParameterizedTest
    @EnumSource(Shape.class)
    void existingStreamsThatCrossWhileOthersAreCreated(Shape shape) throws Exception {
        create(shape);
        publish(EXISTING);

        together(round -> {
            var keys = some(EXISTING, 3);
            keys.add("ORDER:" + UUID.randomUUID());
            return keys;
        });

        assertSequences(EXISTING.size() + THREADS * ROUNDS, null);
    }

    /** 几个事务抢着建同一批新流，又交叉用旧的 */
    @Test
    void newStreamsThatCross() throws Exception {
        create(Shape.KEY_IS_PRIMARY);
        publish(EXISTING);

        together(OutboxStreamLockMysqlTest::oldAndNew);

        assertSequences(null, null);
    }

    /**
     * 同上，但流键只是唯一键：抢输的一方会锁住自增主键的末尾，别人这时建别的新流仍可能互等，这是 InnoDB 的锁法，换语句避不开。
     * 这里守住的是：最多被判死锁、整个事务回滚，流水号不断不重。
     */
    @Test
    void newStreamsThatCrossOnAUniqueKeyNeverBreakTheSequence() throws Exception {
        create(Shape.KEY_IS_UNIQUE);
        publish(EXISTING);

        assertThat(failures(OutboxStreamLockMysqlTest::oldAndNew, () -> false)).allMatch(this::isDeadlock);

        assertSequences(null, null);
    }

    /** 头一个建流的回滚了，后面还排着几个：他们会一起继承间隙锁，也可能互等；同样只守流水号不断不重 */
    @ParameterizedTest
    @EnumSource(Shape.class)
    void aRolledBackFirstNeverBreaksTheSequence(Shape shape) throws Exception {
        create(shape);
        var turn = new AtomicInteger();

        assertThat(failures(round -> List.of("ORDER:%03d".formatted(round)),
                () -> turn.getAndIncrement() % THREADS == 0)).allMatch(this::isDeadlock);

        assertSequences(ROUNDS, null);
    }

    private boolean isDeadlock(String failure) {
        return failure.contains("Deadlock found");
    }

    private static List<String> oldAndNew(int round) {
        var all = new ArrayList<>(EXISTING);
        for (String kind : List.of("CHECK", "ORDER", "SKU")) all.add("%s:N%03d".formatted(kind, round));
        return some(all, 4);
    }

    private static List<String> some(List<String> all, int count) {
        var keys = new ArrayList<>(all);
        Collections.shuffle(keys);
        return new ArrayList<>(keys.subList(0, count));
    }

    private interface Keys { List<String> of(int round); }

    private void together(Keys keys) throws Exception {
        var failed = failures(keys, () -> false);
        assertThat(failed).as(failed.size() + " 个事务没成").isEmpty();
    }

    /** 每一轮大家同时开始，各自一个事务；返回没成的 */
    private List<String> failures(Keys keys, BooleanSupplier undo) throws Exception {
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
                            publish(keys.of(round), undo);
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

    private void publish(List<String> keys) {
        publish(keys, () -> false);
    }

    private void publish(List<String> keys, BooleanSupplier undo) {
        tx.executeWithoutResult(status -> {
            store.reserveStreams(keys);
            for (String key : keys) {
                String id = UUID.randomUUID().toString();
                store.append(new OutboxEnvelope(id, "PLATFORM", id, "ORDER", "O1", "ORDER_PAID", 1, key, 0, "{}",
                        Instant.now()), Map.of("a", false), false);
            }
            if (undo.getAsBoolean()) status.setRollbackOnly();
        });
    }

    /** 每条流从 1 连号到底，下一个号接得上 */
    private void assertSequences(Integer streams, Integer each) {
        var rows = jdbc.queryForList("SELECT s.stream_key,s.next_sequence,COUNT(o.id) AS n,"
                + "MIN(o.stream_sequence) AS low,MAX(o.stream_sequence) AS high,COUNT(DISTINCT o.stream_sequence) AS d"
                + " FROM sys_outbox_stream s LEFT JOIN sys_outbox o ON o.stream_key=s.stream_key"
                + " GROUP BY s.stream_key,s.next_sequence");
        assertThat(rows).isNotEmpty().allSatisfy(row -> {
            long count = number(row, "n");
            assertThat(List.of(number(row, "low"), number(row, "high"), number(row, "d"), number(row, "next_sequence")))
                    .as(row.toString()).isEqualTo(List.of(1L, count, count, count + 1));
            if (each != null) assertThat(count).isEqualTo(each.longValue());
        });
        if (streams != null) assertThat(rows).hasSize(streams);
    }

    private static long number(Map<String, Object> row, String column) {
        return ((Number) row.get(column)).longValue();
    }

    private void create(Shape shape) {
        admin.execute("CREATE DATABASE `" + catalog + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        var data = source(url.replaceFirst("(jdbc:mysql://[^/]+/)[^?]*", "$1" + catalog));
        jdbc = new JdbcTemplate(data);
        jdbc.execute("CREATE TABLE sys_outbox (id BIGINT AUTO_INCREMENT PRIMARY KEY,event_no VARCHAR(64) UNIQUE,"
                + "aggregate_type VARCHAR(32),aggregate_id VARCHAR(64),event_type VARCHAR(64),payload TEXT,"
                + "status VARCHAR(16),retry_count INT DEFAULT 0,next_retry_at DATETIME,last_error VARCHAR(512),"
                + "created_at DATETIME,sent_at DATETIME)");
        new ResourceDatabasePopulator(new FileSystemResource(
                "../shop-app/src/main/resources/db/migration/V471__outbox_delivery.sql")).execute(data);
        if (shape == Shape.KEY_IS_UNIQUE) {
            jdbc.execute("ALTER TABLE sys_outbox_stream DROP PRIMARY KEY,"
                    + "ADD COLUMN id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY FIRST,"
                    + "ADD UNIQUE KEY uk_sys_outbox_stream_key (stream_key)");
        }
        var manager = new DataSourceTransactionManager(data);
        tx = new TransactionTemplate(manager);
        store = new JdbcOutboxStore(JdbcOutboxStore.Source.PLATFORM, data, manager, new ObjectMapper());
    }

    private static DriverManagerDataSource source(String url) {
        return new DriverManagerDataSource(url, System.getenv("COMMERCE_MYSQL_USER"),
                System.getenv("COMMERCE_MYSQL_PASSWORD"));
    }
}
