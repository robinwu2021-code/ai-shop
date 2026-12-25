package ai.neargo.shop.numbering.store;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.numbering.DocumentOwner;
import ai.neargo.shop.numbering.DocumentType;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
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

/** 两个实例同时领号段：一个等一个，不死锁，段与段接得上、不重叠。行锁只有真 MySQL 才测得出来 */
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = "jdbc:mysql:.+")
class SequenceSegmentLockMysqlTest {
    private static final int INSTANCES = 2;
    private static final int THREADS_EACH = 3;
    private static final int ROUNDS = 40;
    private static final int SIZE = 10;
    private static final LocalDate DAY = LocalDate.of(2026, 12, 25);

    /** 游标表的两种形状：迁移脚本建的用序列名当主键，公共库里的是自增主键加序列名唯一 */
    enum Shape { NAME_IS_PRIMARY, NAME_IS_UNIQUE }

    private final String url = System.getenv("COMMERCE_MYSQL_URL");
    private final String catalog = "seq_lock_" + UUID.randomUUID().toString().replace("-", "");
    private final JdbcTemplate admin = new JdbcTemplate(source(url));
    private JdbcTemplate jdbc;

    @AfterEach
    void drop() {
        admin.execute("DROP DATABASE IF EXISTS `" + catalog + "`");
    }

    /** 当天领过的单据类型：号段接着发 */
    @ParameterizedTest
    @EnumSource(Shape.class)
    void aSequenceThatExists(Shape shape) throws Exception {
        create(shape);
        repository().claim(DocumentType.SV_RECHARGE, DAY, SIZE);

        var claimed = together(this::repository,
                (instance, round) -> instance.claim(DocumentType.SV_RECHARGE, DAY, SIZE));

        assertThat(claimed).hasSize(INSTANCES * THREADS_EACH * ROUNDS);
        assertAdjacent(claimed, SIZE + 1, SIZE);
    }

    /** 每天头一次领：大家抢着建那一行，也都领得到 */
    @ParameterizedTest
    @EnumSource(Shape.class)
    void aSequenceNobodyHasUsedYet(Shape shape) throws Exception {
        create(shape);

        var claimed = together(this::repository, (instance, round) ->
                tagged(round, instance.claim(DocumentType.SV_RECHARGE, DAY.plusDays(round), SIZE)));

        assertEachRound(claimed, SIZE);
    }

    /** 换 CosId 发的号也一样：旧计数器接着发 */
    @Test
    void aCosIdCounterThatExists() throws Exception {
        create(Shape.NAME_IS_UNIQUE);
        cosId().reserveOne("lock_test");

        var claimed = together(this::cosId, (instance, round) -> one(instance.reserveOne("lock_test")));

        assertThat(claimed).hasSize(INSTANCES * THREADS_EACH * ROUNDS);
        assertAdjacent(claimed, 2, 1);
    }

    @Test
    void aCosIdCounterNobodyHasUsedYet() throws Exception {
        create(Shape.NAME_IS_UNIQUE);

        var claimed = together(this::cosId, (instance, round) ->
                tagged(round, one(instance.reserveOne("lock_test_" + round))));

        assertEachRound(claimed, 1);
    }

    private static long[] one(long value) {
        return new long[] {value, value};
    }

    /** 带上轮次，好按轮分开看 */
    private static long[] tagged(int round, long[] range) {
        return new long[] {round * 1000L + range[0], round * 1000L + range[1]};
    }

    private static void assertEachRound(List<long[]> claimed, int size) {
        for (int round = 0; round < ROUNDS; round++) {
            long base = round * 1000L;
            var same = claimed.stream().filter(r -> r[0] > base && r[0] < base + 1000).toList();
            assertThat(same).hasSize(INSTANCES * THREADS_EACH);
            assertAdjacent(same, base + 1, size);
        }
    }

    private interface Claim<T> { long[] of(T instance, int round); }

    /** 每一轮大家同时领；谁出错都算没过 */
    private <T> List<long[]> together(Supplier<T> instances, Claim<T> claim) throws Exception {
        int threads = INSTANCES * THREADS_EACH;
        var gate = new CyclicBarrier(threads);
        var pool = Executors.newFixedThreadPool(threads);
        var failed = new ArrayList<String>();
        var claimed = new ArrayList<long[]>();
        try {
            var running = new ArrayList<Future<List<Object>>>();
            for (int i = 0; i < INSTANCES; i++) {
                var instance = instances.get();
                for (int thread = 0; thread < THREADS_EACH; thread++)
                    running.add(pool.submit(() -> {
                        var results = new ArrayList<>();
                        for (int round = 0; round < ROUNDS; round++) {
                            gate.await(30, TimeUnit.SECONDS);
                            try {
                                results.add(claim.of(instance, round));
                            } catch (RuntimeException failure) {
                                results.add(String.valueOf(failure.getMessage()));
                            }
                        }
                        return results;
                    }));
            }
            for (var one : running)
                for (Object result : one.get(120, TimeUnit.SECONDS)) {
                    if (result instanceof long[] range) claimed.add(range);
                    else failed.add((String) result);
                }
        } finally {
            pool.shutdownNow();
        }
        assertThat(failed).as(failed.size() + " 次没领到").isEmpty();
        return claimed;
    }

    /** 排好序后一段接一段：没有重叠，也没有跳号 */
    private static void assertAdjacent(List<long[]> ranges, long from, int size) {
        long expected = from;
        for (long[] range : ranges.stream().sorted(Comparator.comparingLong(r -> r[0])).toList()) {
            assertThat(range).containsExactly(expected, expected + size - 1);
            expected += size;
        }
    }

    /** 一个实例：自己的连接、自己的事务管理器 */
    private JdbcDocumentNumberRepository repository() {
        return new JdbcDocumentNumberRepository(DocumentOwner.PAY, new DataSourceTransactionManager(data()));
    }

    private CosIdSequences cosId() {
        return new CosIdSequences(data(), Clock.systemUTC());
    }

    private DriverManagerDataSource data() {
        return source(url.replaceFirst("(jdbc:mysql://[^/]+/)[^?]*", "$1" + catalog));
    }

    private void create(Shape shape) {
        admin.execute("CREATE DATABASE `" + catalog + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        jdbc = new JdbcTemplate(data());
        new ResourceDatabasePopulator(new FileSystemResource(
                "../shop-app/src/main/resources/db/migration/V399__sys_sequence.sql")).execute(data());
        CosIdSequencesTest.createTable(jdbc);
        if (shape == Shape.NAME_IS_UNIQUE)
            jdbc.execute("ALTER TABLE sys_sequence DROP PRIMARY KEY,"
                    + "ADD COLUMN id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY FIRST,"
                    + "ADD UNIQUE KEY uk_sys_sequence_name (seq_name)");
    }

    private static DriverManagerDataSource source(String url) {
        return new DriverManagerDataSource(url, System.getenv("COMMERCE_MYSQL_USER"),
                System.getenv("COMMERCE_MYSQL_PASSWORD"));
    }
}
