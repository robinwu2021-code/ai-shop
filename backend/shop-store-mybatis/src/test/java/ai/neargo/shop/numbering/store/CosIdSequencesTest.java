package ai.neargo.shop.numbering.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import me.ahoo.cosid.RangeUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 默认跑 H2；{@code -Dnumbering.test.mysql=jdbc:mysql://127.0.0.1:3308/?user=…&password=…} 时跑本机 MySQL，
 * 每个用例建一个随机库，跑完即删。
 */
class CosIdSequencesTest {
    static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    static final String MYSQL = System.getProperty("numbering.test.mysql");
    final String database = "numbering_" + UUID.randomUUID().toString().replace("-", "");
    final List<AutoCloseable> opened = new ArrayList<>();
    HikariDataSource business;
    JdbcTemplate jdbc;

    static void createTable(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE sys_number_range(range_key VARCHAR(255) PRIMARY KEY,next_value BIGINT NOT NULL,sealed BOOLEAN DEFAULT FALSE NOT NULL)");
    }

    @BeforeEach
    void setup() {
        if (MYSQL != null) {
            assertThat(MYSQL).startsWith("jdbc:mysql://127.0.0.1:");
            try (var admin = pool(MYSQL, 1)) { new JdbcTemplate(admin).execute("CREATE DATABASE " + database); }
        }
        business = pool(url(), 5);
        jdbc = new JdbcTemplate(business);
        jdbc.execute("CREATE TABLE sys_sequence(seq_name VARCHAR(32) PRIMARY KEY,next_value BIGINT NOT NULL,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        createTable(jdbc);
    }

    @AfterEach
    void cleanup() throws Exception {
        for (var it : opened) it.close();
        if (MYSQL != null) jdbc.execute("DROP DATABASE " + database);
        business.close();
    }

    String url() {
        return MYSQL == null ? "jdbc:h2:mem:" + database + ";MODE=MySQL;DB_CLOSE_DELAY=-1" : MYSQL.replace("/?", "/" + database + "?");
    }

    static HikariDataSource pool(String url, int size) {
        var pool = new HikariDataSource();
        pool.setJdbcUrl(url);
        pool.setMaximumPoolSize(size);
        return pool;
    }

    CosIdSequences sequences(String now) {
        var it = new CosIdSequences(pool(url(), 2), Clock.fixed(Instant.parse(now), TAIPEI));
        opened.add(it);
        return it;
    }

    CosIdSequences sequences() { return sequences("2026-12-14T02:00:00Z"); }

    void counterAt(String key, long next) {
        jdbc.update("INSERT INTO sys_number_range(range_key,next_value) VALUES(?,?)", key, next);
    }

    static <T> List<T> together(List<Callable<T>> work) throws Exception {
        try (var threads = Executors.newFixedThreadPool(work.size())) {
            var out = new ArrayList<T>();
            for (Future<T> f : threads.invokeAll(work)) out.add(f.get());
            return out;
        }
    }

    /** AC1：格式不变，按业务时区取日期，次日接着数不归零 */
    @Test
    void numbersKeepTheFormatAndDoNotResetByDay() {
        assertThat(sequences("2026-12-14T17:00:00Z").next(BizNumber.TERMINAL_PAYMENT)).isEqualTo("TPA261215000001");
        assertThat(sequences("2026-12-16T02:00:00Z").next(BizNumber.TERMINAL_PAYMENT)).matches("TPA261216\\d{6}").doesNotEndWith("000001");
    }

    /** AC4：满 999999 回到 000001；撞上已占用的号取下一个，最多 3 次 */
    @Test
    void wrapsAfterTheLastSixDigitNumber() {
        counterAt("shop/TPA", 999_998);
        var seq = sequences();
        assertThat(List.of(seq.next(BizNumber.TERMINAL_PAYMENT), seq.next(BizNumber.TERMINAL_PAYMENT))).containsExactly("TPA261214999998", "TPA261214999999");
        assertThat(seq.next(BizNumber.TERMINAL_PAYMENT, no -> no.equals("TPA261214000001"))).isEqualTo("TPA261214000002");
        assertThatThrownBy(() -> seq.next(BizNumber.TERMINAL_PAYMENT, no -> true)).isInstanceOf(IllegalStateException.class);
    }

    /** AC3：两个实例并发、关掉重开，都不重号 */
    @Test
    void instancesAndRestartsNeverReuseNumbers() throws Exception {
        var a = sequences();
        var b = sequences();
        var work = new ArrayList<Callable<List<String>>>();
        for (int t = 0; t < 8; t++) {
            var seq = t % 2 == 0 ? a : b;
            work.add(() -> { var l = new ArrayList<String>(); for (int i = 0; i < 500; i++) l.add(seq.next(BizNumber.ORDER)); return l; });
        }
        var all = new ArrayList<String>();
        together(work).forEach(all::addAll);
        for (int i = 0; i < 5; i++) all.add(sequences().next(BizNumber.ORDER));
        assertThat(new HashSet<>(all)).hasSize(4005);
    }

    /** AC5：离线号段与在线号同一个计数器、不重叠，不跨回绕点 */
    @Test
    void offlineRangesShareTheCounterAndNeverCrossTheWrap() {
        var seq = sequences();
        assertThat(seq.allocate("SH", 30)).isEqualTo(new SequenceNumbers.Range("SH", 1, 30));
        assertThat(seq.next(BizNumber.SHIFT_HANDOVER)).isEqualTo("SH261214000031");
        counterAt("shop/L", 999_991);
        assertThat(seq.allocate("L", 30)).isEqualTo(new SequenceNumbers.Range("L", 999_991, 999_999));
        assertThat(seq.allocate("L", 5)).isEqualTo(new SequenceNumbers.Range("L", 22, 26));
        assertThatThrownBy(() -> seq.allocate("OD", 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> seq.allocate("SH", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> seq.allocate("SH", 1001)).isInstanceOf(IllegalArgumentException.class);
    }

    /** 门店代码：接着旧值走，逐个领；月份按台湾时间，与业务时区无关 */
    @Test
    void storeCodesUseTheirOwnFormatAndTaiwanMonth() {
        counterAt("shop/store_login_code", 8999);
        var seq = new CosIdSequences(pool(url(), 2), Clock.fixed(Instant.parse("2026-11-30T17:30:00Z"), ZoneOffset.UTC));
        opened.add(seq);
        assertThat(List.of(seq.next(BizNumber.STORE_CODE), seq.next(BizNumber.STORE_CODE), seq.next(BizNumber.STORE_CODE)))
                .containsExactly("26129998", "26129999", "26121000");
        assertThat(jdbc.queryForObject("SELECT next_value FROM sys_number_range WHERE range_key='shop/store_login_code'", Long.class))
                .as("不预取").isEqualTo(9002);
    }

    /** AC7：业务回滚不退号；业务连接池被事务占满、又是第一次取号，也领得到 */
    @Test
    void numbersDoNotDependOnTheBusinessTransactionOrItsPool() throws Exception {
        var seq = sequences();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(business));
        var allHoldAConnection = new CyclicBarrier(5);
        var work = new ArrayList<Callable<String>>();
        for (int i = 0; i < 5; i++) work.add(() -> tx.execute(status -> {
            jdbc.queryForObject("SELECT 1", Integer.class);
            try { allHoldAConnection.await(); } catch (Exception e) { throw new IllegalStateException(e); }
            status.setRollbackOnly();
            return seq.next(BizNumber.ORDER);
        }));
        var taken = new HashSet<>(together(work));
        assertThat(taken).hasSize(5);
        assertThat(taken).doesNotContain(seq.next(BizNumber.ORDER));
    }

    /** 数据库断开时取号报错；恢复后不用重启，CosId 的重试间隔最长 5 秒，过后就能接着发，不重号 */
    @Test
    void recoversWhenTheDatabaseComesBack() throws Exception {
        var down = new AtomicBoolean();
        var flaky = new DelegatingDataSource(pool(url(), 2)) {
            @Override public Connection getConnection() throws SQLException {
                if (down.get()) throw new SQLException("database down");
                return super.getConnection();
            }
        };
        opened.add((AutoCloseable) flaky.getTargetDataSource());
        var seq = new CosIdSequences(flaky, Clock.systemUTC());
        opened.add(seq);
        var taken = new HashSet<String>();
        taken.add(seq.next(BizNumber.ORDER));
        down.set(true);
        assertThatThrownBy(() -> { for (int i = 0; i < 100_000; i++) taken.add(seq.next(BizNumber.ORDER)); }).isInstanceOf(RuntimeException.class);
        down.set(false);
        String next = null;
        for (long end = System.nanoTime() + Duration.ofSeconds(6).toNanos(); next == null && System.nanoTime() < end; Thread.sleep(50)) {
            try { next = seq.next(BizNumber.ORDER); } catch (RangeUnavailableException waiting) { /* 还在重试间隔里 */ }
        }
        assertThat(next).isNotNull();
        assertThat(taken).doesNotContain(next);
    }

    /** AC2：真实迁移脚本搬计数后，新号领先旧号 10 万；旧格式按天的行、别的名字不搬 */
    @Test
    void migrationCarriesCountersOver() {
        assumeTrue(MYSQL != null, "迁移脚本是 MySQL 方言，H2 版由 gen-test-schema.py 生成");
        jdbc.execute("DROP TABLE sys_number_range");
        jdbc.update("INSERT INTO sys_sequence(seq_name,next_value) VALUES('doc:OD',340),('doc:PT:20261020',9),('ord_main',50),('store_login_code',7)");
        var script = new FileSystemResource("../shop-app/src/main/resources/db/migration/V793__sys_number_range.sql");
        new ResourceDatabasePopulator(script).execute(business);
        assertThat(jdbc.queryForList("SELECT range_key FROM sys_number_range ORDER BY range_key", String.class))
                .containsExactly("shop/OD", "shop/store_login_code");
        var seq = sequences();
        assertThat(seq.next(BizNumber.ORDER)).isEqualTo("OD261214100341");
        assertThat(seq.next(BizNumber.STORE_CODE)).isEqualTo("26121007");
    }
}
