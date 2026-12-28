package ai.neargo.shop.beauty.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.neargo.shop.beauty.booking.BeautyBooking.Outcome;
import ai.neargo.shop.beauty.booking.BeautyBooking.Scope;
import ai.neargo.shop.beauty.booking.BeautyBooking.Source;
import ai.neargo.shop.beauty.booking.BeautyBooking.Target;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.policy.RsvPlatformJoin;
import ai.neargo.shop.beauty.booking.service.impl.BeautyBookingServiceImpl;
import ai.neargo.shop.beauty.scenario.BeautyIndustryDatabaseIT;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.mysql.cj.jdbc.MysqlDataSource;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.ParameterMapping;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 美业资源预约引擎在新建行业库（db/n_industry V1、V2）上的端到端行为：占用→确认→开始→结束、并发不超卖、
 * 一来源一条当前占用、改约、拒绝码、过期、跨店 STAFF、清洁段占容量。
 * 需要本机 MySQL（{@code -Dbeauty.test.admin-url=jdbc:mysql://127.0.0.1:3306/mysql?...}）。
 */
class BeautyBookingIT {
    static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final Instant DAY = Instant.parse("2026-12-08T00:00:00Z");
    static final Scope S = new Scope("MAIN", "E", "S");
    private static final Scope T = new Scope("MAIN", "E", "T");

    private MysqlDataSource admin;
    private String database;
    private JdbcTemplate sql;
    private TransactionTemplate tx;
    private BeautyBooking booking;
    private final BucketTrace trace = new BucketTrace();

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static final class BucketTrace implements Interceptor {
        int calls;
        int unitWrites;
        ParameterMapping bucketBinding;
        ParameterMapping unitBinding;
        final java.util.Map<String, ParameterMapping> writes = new java.util.HashMap<>();
        int rereads;
        int skillReads;
        int startWrites;
        int joinedWrites;
        int bucketUpdatesById;
        int rangeWrites;
        int statementClocks;
        int reusedCreationTimes;
        int segmentReads;
        String usageSql;
        int fixedWindows;
        int fixedExceptions;
        String rosterSql;
        boolean boundedUnits;
        boolean scopedExceptions;

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var handler = (StatementHandler) invocation.getTarget();
            if (handler.getBoundSql().getSql().contains("rsv_resource_bucket")) calls++;
            var statement = handler.getBoundSql().getSql().strip();
            if (statement.contains("FROM rsv_schedule_rule w")) rosterSql = statement;
            if (statement.contains("FROM rsv_schedule_rule") && statement.contains("rule_type IN")) {
                scopedExceptions = statement.contains("resource_no IS NULL OR resource_no IN");
            }
            if (statement.contains("FROM rsv_booking_segment s")) {
                segmentReads++;
                usageSql = statement;
            }
            if (statement.startsWith("SELECT") && handler.getBoundSql().getParameterMappings().stream()
                    .anyMatch(mapping -> mapping.getProperty().equals("resources[0]"))) {
                if (statement.contains("rule_type IN")) fixedExceptions++;
                else fixedWindows++;
            }
            if (statement.contains("FROM rsv_booking_unit u LEFT JOIN rsv_booking h")) {
                boundedUnits = statement.contains("u.start_at >");
            }
            if (statement.contains("FROM rsv_personnel_skill")) skillReads++;
            if (statement.startsWith("INSERT") || statement.startsWith("UPDATE")) startWrites++;
            if (statement.startsWith("UPDATE") || statement.startsWith("INSERT INTO rsv_booking (")) {
                writes.put(statement, handler.getBoundSql().getParameterMappings().getFirst());
            }
            if (statement.startsWith("UPDATE") && statement.contains(" JOIN ")) joinedWrites++;
            boolean range = statement.startsWith("UPDATE") && statement.contains("id BETWEEN");
            if (range) rangeWrites++;
            if (statement.startsWith("INSERT") && statement.contains("CURRENT_TIMESTAMP(3),created_at")) {
                reusedCreationTimes++;
            }
            if (statement.startsWith("UPDATE") && statement.contains("SELECT MAX(CURRENT_TIMESTAMP(3))")) {
                statementClocks++;
            }
            if (statement.startsWith("UPDATE rsv_resource_bucket") && (statement.contains("id IN") || range)) {
                bucketUpdatesById++;
            }
            if (statement.startsWith("INSERT INTO rsv_resource_bucket")) {
                bucketBinding = handler.getBoundSql().getParameterMappings().getFirst();
            }
            if (statement.startsWith("INSERT INTO rsv_booking_unit")) {
                unitWrites++;
                unitBinding = handler.getBoundSql().getParameterMappings().getFirst();
            }
            if (statement.startsWith("SELECT * FROM rsv_booking") && !statement.contains("FOR UPDATE")
                    && statement.matches("(?s)SELECT \\* FROM rsv_booking\\s.*")) rereads++;
            return invocation.proceed();
        }
    }
    private final MutableClock clock = new MutableClock(NOW);

    static final String SESSION_OPTIONS =
            "&useLocalSessionState=true&cachePrepStmts=true&prepStmtCacheSqlLimit=2048";

    @BeforeEach
    void industryDatabase() throws Exception {
        industryDatabase("");
    }

    void industryDatabase(String options) throws Exception {
        String url = System.getProperty("beauty.test.admin-url");
        assertNotNull(url, "Set -Dbeauty.test.admin-url to a disposable local MySQL");
        assertTrue(url.startsWith("jdbc:mysql://127.0.0.1:"));
        admin = new MysqlDataSource();
        admin.setUrl(url);
        admin.setUser("root");
        admin.setPassword(System.getenv().getOrDefault("BEAUTY_NATIVE_MYSQL_PASSWORD", ""));
        database = "industry_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(admin).execute("CREATE DATABASE `" + database
                + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        var source = new MysqlDataSource();
        source.setUrl(url.replace("/mysql?", "/" + database + "?") + options);
        source.setUser("root");
        source.setPassword(admin.getPassword());
        sql = new JdbcTemplate(source);
        for (String statement : BeautyIndustryDatabaseIT.statements("db/n_industry/V1__industry_design.sql"))
            sql.execute(statement);
        seed();

        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addInterceptor(trace);
        for (Class<?> mapper : BookingMappers.class.getDeclaredClasses()) configuration.addMapper(mapper);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        var template = new SqlSessionTemplate(factory.getObject());
        var manager = new DataSourceTransactionManager(source);
        tx = new TransactionTemplate(manager);
        booking = new BeautyBookingServiceImpl(new BeautyBookingServiceImpl.BookingTables(
                template.getMapper(BookingMappers.ResourceMapper.class),
                template.getMapper(BookingMappers.ScheduleRuleMapper.class),
                template.getMapper(BookingMappers.PersonnelSkillMapper.class),
                template.getMapper(BookingMappers.BucketMapper.class),
                template.getMapper(BookingMappers.BookingMapper.class),
                template.getMapper(BookingMappers.UnitMapper.class),
                template.getMapper(BookingMappers.SegmentMapper.class)),
                new RsvPlatformJoin(new FakePlatform()), source, manager, new JsonMapper(), clock);
    }

    @AfterEach
    void drop() {
        new JdbcTemplate(admin).execute("DROP DATABASE IF EXISTS `" + database + "`");
    }

    /** ROOM1、ROOM2 归 S 店全天可约；STAFF1（P1）上午在 S、下午在 T，有 G1 的技能。 */
    private void seed() {
        resource("ROOM1", "S", "ROOM", null, 1);
        resource("ROOM2", "S", "ROOM", null, 1);
        resource("STAFF1", null, "STAFF", "P1", 1);
        rule("W1", "ROOM1", "S", 0, 0, 1);
        rule("W2", "ROOM2", "S", 0, 0, 1);
        rule("W3", "STAFF1", "S", 0, 720, 0);
        rule("W4", "STAFF1", "T", 720, 0, 1);
        sql.update("INSERT INTO rsv_personnel_skill (tenant_no,entity_no,skill_no,personnel_no,goods_no,valid_from,status)"
                + " VALUES ('MAIN','E','SK1','P1','G1','2026-01-01 00:00:00','VERIFIED')");
    }

    @Test
    void equalBatchesReuseMappingsButBindCurrentReservation() {
        assertThat(write(() -> booking.reserve(S, src("A"), "A", room("ROOM1", 600, 660))).succeeded()).isTrue();
        var bucket = trace.bucketBinding;
        var unit = trace.unitBinding;
        assertThat(write(() -> booking.reserve(S, src("B"), "B", room("ROOM2", 720, 780))).succeeded()).isTrue();
        assertThat(sql.queryForObject("""
                SELECT COUNT(*) FROM rsv_booking_unit u JOIN rsv_resource_bucket b
                  ON b.tenant_no=u.tenant_no AND b.entity_no=u.entity_no AND b.bucket_no=u.bucket_no
                WHERE u.hold_no='B' AND u.resource_no='ROOM2' AND b.resource_no='ROOM2'
                  AND b.held_qty=1 AND u.start_at=b.start_at AND b.start_at>=? AND b.end_at<=?
                """, Integer.class, local(720), local(780))).isEqualTo(12);
        assertThat(trace.bucketBinding).isNotNull().isSameAs(bucket);
        assertThat(trace.unitBinding).isNotNull().isSameAs(unit).isNotSameAs(bucket);
    }

    @Test
    void failureAfter128UnitsRollsBackAllReservationWrites() {
        sql.execute("ALTER TABLE rsv_booking_unit ADD CHECK (start_at < '2026-12-08 20:40:00')");
        var plan = room("ROOM1", 600, 1260);
        assertThrows(DataAccessException.class, () -> write(() -> booking.reserve(S, src("ROLL"), "ROLL", plan)));
        assertThat(trace.unitWrites).isEqualTo(2);
        for (String table : List.of("rsv_booking", "rsv_resource_bucket", "rsv_booking_unit")) {
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isZero();
        }
    }

    @Test
    void missingLastSlotOrInsufficientHoldCannotPartiallyConfirm() {
        var plan = room("ROOM1", 600, 1260);
        var target = new Target("PART", 1);
        assertThat(write(() -> booking.reserve(S, src("PART"), "PART", plan)).rejection()).isNull();
        String slot = " WHERE resource_no='ROOM1' AND start_at=?";
        sql.update("UPDATE rsv_resource_bucket SET held_qty=0" + slot, local(1255));
        assertThrows(BizException.class, () -> write(() -> booking.confirm(S, src("PART"), target, plan)));
        assertThat(counter("ROOM1", 600, "held_qty")).isOne();
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isZero();
        sql.update("DELETE FROM rsv_resource_bucket" + slot, local(1255));
        // 有占用却缺容量桶属于数据损坏，容量投影应在写入前拒绝。
        var missing = assertThrows(BizException.class, () -> write(() -> booking.confirm(S, src("PART"), target, plan)));
        assertEquals(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE, missing.errorCode());
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking_unit WHERE status='HELD'",
                Integer.class)).isEqualTo(132);
    }

    @Test
    void closedLastSlotOrInsufficientCapacityCannotPartiallyConsume() {
        // 刻意跨过 128 个时段的批次边界，失败点落在第二批。
        var plan = room("ROOM1", 600, 1260);
        var target = confirmed("PART", plan);
        clock.set(at(610));
        String slot = " WHERE resource_no='ROOM1' AND start_at=?";
        sql.update("UPDATE rsv_resource_bucket SET status='CLOSED'" + slot, local(1255));
        assertThat(write(() -> booking.start(S, src("PART"), target, plan, "L1")).rejection())
                .isEqualTo("CAPACITY_UNAVAILABLE");
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isOne();
        sql.update("UPDATE rsv_resource_bucket SET status='OPEN',confirmed_qty=0" + slot, local(1255));
        assertThrows(BizException.class, () -> write(() -> booking.start(S, src("PART"), target, plan, "L1")));
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isOne();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking_unit WHERE consumed_at IS NOT NULL",
                Integer.class)).isZero();
    }

    @Test
    void cachedSessionResetsIsolationAndReadOnlyOnReuse() {
        checkConnectionReuse(SESSION_OPTIONS, false);
    }

    @Test
    void serverPreparedStatementsRebindAndRestoreSession() {
        checkConnectionReuse(SESSION_OPTIONS + "&useServerPrepStmts=true", true);
    }

    private void checkConnectionReuse(String options, boolean server) {
        var connector = new MysqlDataSource();
        connector.setUrl(admin.getUrl().replace("/mysql?", "/" + database + "?") + options);
        connector.setUser("root");
        connector.setPassword(admin.getPassword());
        try (var pool = new com.zaxxer.hikari.HikariDataSource()) {
            pool.setDataSource(connector);
            pool.setMaximumPoolSize(1);
            var db = new JdbcTemplate(pool);
            var manager = new DataSourceTransactionManager(pool);
            var reader = new TransactionTemplate(manager);
            reader.setIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
            reader.setReadOnly(true);
            var writer = new TransactionTemplate(manager);
            writer.setIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
            var connection = db.queryForObject("SELECT CONNECTION_ID()", Long.class);
            String prepares = "SHOW SESSION STATUS LIKE 'Com_stmt_prepare'";
            int before = Integer.parseInt(db.queryForMap(prepares).get("Value").toString());
            String lookup = "SELECT COUNT(*) FROM rsv_resource WHERE resource_no=?";
            assertThat(db.queryForObject(lookup, Integer.class, "ROOM1")).isOne();
            assertThat(db.queryForObject(lookup, Integer.class, "ABSENT")).isZero();
            int after = Integer.parseInt(db.queryForMap(prepares).get("Value").toString());
            assertThat(after - before).isEqualTo(server ? 1 : 0);
            String state = "SELECT CONCAT(@@session.transaction_isolation, '/', @@session.transaction_read_only)";
            String capacity = "SELECT capacity FROM rsv_resource WHERE resource_no='ROOM1'";
            for (int round = 0; round < 2; round++) {
                reader.executeWithoutResult(status -> {
                    assertThat(db.queryForObject(state, String.class)).isEqualTo("REPEATABLE-READ/1");
                    assertThat(db.queryForObject(capacity, Integer.class)).isOne();
                });
                boolean rollback = round == 0;
                writer.executeWithoutResult(status -> {
                    assertThat(db.queryForObject(state, String.class)).isEqualTo("READ-COMMITTED/0");
                    assertThat(db.update("UPDATE rsv_resource SET capacity=2 WHERE resource_no='ROOM1'")).isOne();
                    if (rollback) status.setRollbackOnly();
                });
                assertThat(db.queryForObject("SELECT CONNECTION_ID()", Long.class)).isEqualTo(connection);
                assertThat(db.queryForObject(state, String.class)).isEqualTo("REPEATABLE-READ/0");
                assertThat(sql.queryForObject(capacity, Integer.class)).isEqualTo(rollback ? 1 : 2);
            }
        }
    }

    @Test
    void batchAuditTimesFollowMysqlStatementClock() {
        var plan = room("ROOM1", 600, 660);
        var source = src("AUDIT");
        // 每个事务固定不同的数据库时间，业务时钟仍按预约计划推进。
        checkAuditTime(0, () -> booking.reserve(S, source, "AUDIT", plan));
        checkAuditTime(1, () -> booking.confirm(S, source, new Target("AUDIT", 1), plan));
        clock.set(at(610));
        checkAuditTime(2, () -> booking.start(S, source, new Target("AUDIT", 2), plan, "L1"));
    }

    private void checkAuditTime(int step, Supplier<Outcome> action) {
        tx.executeWithoutResult(status -> {
            sql.execute("SET time_zone = '+05:30'");
            sql.execute("SET timestamp = " + (1800000000 + step) + ".375");
            assertThat(action.get().succeeded()).isTrue();
            for (String table : List.of("rsv_resource_bucket", "rsv_booking_unit")) {
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table
                        + " WHERE resource_no='ROOM1' AND created_at=FROM_UNIXTIME(1800000000.375)"
                        + " AND updated_at=CURRENT_TIMESTAMP(3)", Integer.class)).as(table).isEqualTo(12);
            }
        });
    }

    @Test
    void reserveConfirmStartEnd() {
        clock.set(NOW.plusNanos(123_999_999));
        var held = write(() -> booking.reserve(S, src("A1"), "H1", room("ROOM1", 600, 660)));
        assertThat(trace.rereads).as("预留复用已插入的占用").isZero();
        assertThat(held.hold()).isEqualTo(booking.hold(S, "H1").orElseThrow());
        assertThat(trace.calls).as("预留复用容量核验读到的桶，只读一次并批量写入").isEqualTo(2);
        assertThat(trace.reusedCreationTimes).as("桶和单元复用本行创建时间").isEqualTo(2);
        assertThat(trace.unitWrites).as("十二格预约一次写入").isOne();
        assertThat(held.rejection()).isNull();
        assertThat(held.hold().status()).isEqualTo("HELD");
        assertThat(held.hold().version()).isEqualTo(1);
        assertThat(held.hold().expiresAt()).isEqualTo(NOW.plusSeconds(900).plusMillis(123));
        assertThat(used(S, "ROOM1", 600)).isEqualTo(1);

        trace.calls = 0;
        trace.rereads = 0;
        var confirmed = write(() -> booking.confirm(S, src("A1"), new Target("H1", 1), room("ROOM1", 600, 660)));
        assertThat(trace.statementClocks).as("确认的桶和单元各取一次数据库时间").isEqualTo(2);
        assertThat(trace.rangeWrites).as("确认仅对连续的桶使用一次区间更新").isOne();
        assertThat(trace.bucketUpdatesById).as("确认按已核验的桶主键写入").isOne();
        assertThat(trace.calls).as("确认复用准入的桶和单元，只读一次、更新一次").isEqualTo(2);
        assertThat(trace.rereads).as("确认复用占用锁的状态").isZero();
        assertThat(confirmed.hold()).isEqualTo(booking.hold(S, "H1").orElseThrow());
        assertThat(confirmed.hold().status()).isEqualTo("CONFIRMED");
        assertThat(confirmed.hold().version()).isEqualTo(2);
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isEqualTo(1);
        assertThat(counter("ROOM1", 600, "held_qty")).isZero();

        clock.set(at(610));
        trace.calls = 0;
        trace.rereads = 0;
        trace.rangeWrites = 0;
        trace.startWrites = 0;
        var started = write(() -> booking.start(S, src("A1"), new Target("H1", 2), room("ROOM1", 600, 660), "L1"));
        assertThat(trace.calls).as("一个资源的十二个时段应批量检查和扣减").isEqualTo(2);
        assertThat(trace.statementClocks).as("开工的桶和单元也各取一次数据库时间").isEqualTo(4);
        assertThat(trace.joinedWrites).as("确认和开工都不做多表更新").isZero();
        assertThat(trace.bucketUpdatesById).as("开工沿用桶主键").isEqualTo(2);
        assertThat(trace.rangeWrites).as("连续桶和单一来源单元各使用一次主键区间").isEqualTo(2);
        assertThat(trace.startWrites).as("容量、单元、占用、使用段各写一次").isEqualTo(4);
        assertThat(trace.rereads).as("开工后复用已上锁的占用").isZero();
        assertThat(started.hold().version()).isEqualTo(3);
        assertThat(started.hold().status()).isEqualTo("IN_USE");
        assertThat(started.hold().startedAt()).isEqualTo(at(610));
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isZero();
        assertThat(sql.queryForList("SELECT DISTINCT status FROM rsv_booking_unit WHERE hold_no='H1'", String.class))
                .containsExactly("CONSUMED");
        // 确认量消耗后由开着的实际段计入容量
        assertThat(used(S, "ROOM1", 640)).isEqualTo(1);

        clock.set(at(650));
        trace.rereads = 0;
        var closed = write(() -> booking.end(S, src("A1"), new Target("H1", 3), room("ROOM1", 600, 660), "L1"));
        assertThat(trace.rereads).as("关段不改变占用头").isZero();
        assertThat(closed.hold()).isEqualTo(started.hold()).isEqualTo(booking.hold(S, "H1").orElseThrow());
        var ended = write(() -> booking.finish(S, src("A1"), new Target("H1", 3)));
        assertThat(ended.hold().status()).isEqualTo("FINISHED");
        assertThat(ended.hold().current()).isFalse();
        assertThat(ended.hold().endedAt()).isEqualTo(at(650));
        assertThat(used(S, "ROOM1", 650)).isZero();
        assertThat(booking.hold(S, "H1")).get().extracting(BeautyBooking.Hold::version).isEqualTo(4L);
    }

    /** 同一技师先后做两项，还没开工：早于第一段不行；落在哪一段里都行。被拒的什么都不留下。 */
    @Test
    void firstItemCannotStartBeforeTheBooking() {
        // 每轮换一个时段：上一轮的实际使用段仍占着它那一格
        for (int shift : List.of(0, 60)) {
            int minute = shift == 0 ? 121 : 211;
            String plan = twoItems(shift);
            clock.set(NOW);
            var target = confirmed("IN" + minute, plan);
            clock.set(at(minute));
            var started = write(() -> booking.start(S, src(target.holdNo()), target, plan, "I1"));
            assertThat(started.rejection()).as("minute %s", minute).isNull();
            assertThat(started.hold().status()).isEqualTo("IN_USE");
            clock.set(at(minute + 1));
            var live = target(started);
            write(() -> booking.end(S, src(target.holdNo()), live, plan, "I1"));
            assertThat(write(() -> booking.finish(S, src(target.holdNo()), live)).hold().status())
                    .isEqualTo("FINISHED");
        }

        clock.set(NOW);
        String later = twoItems(120);
        var target = confirmed("OUT", later);
        clock.set(at(239));
        assertThat(write(() -> booking.start(S, src("OUT"), target, later, "I1")).rejection())
                .isEqualTo("ACTUAL_OUTSIDE_BOOKING");
        assertThat(booking.hold(S, "OUT")).get().extracting(BeautyBooking.Hold::status).isEqualTo("CONFIRMED");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking_segment WHERE occupation_no='OUT'",
                Integer.class)).isZero();
    }

    /** 晚了仍能开工（TDD-美业全店排程与超时 Q1）：两段之间、整个预约过后都行，预计结束从此刻按原时长算。 */
    @Test
    void firstItemStartsAfterItsWindow() {
        for (int minute : List.of(260, 265, 290)) {
            clock.set(NOW);
            String no = "LATE" + minute;
            String plan = twoItems(120);
            var target = confirmed(no, plan);
            clock.set(at(minute));
            var started = write(() -> booking.start(S, src(no), target, plan, "I1"));
            assertThat(started.rejection()).as("minute %s", minute).isNull();
            var live = target(started);
            assertThat(sql.queryForObject("SELECT expected_end_at FROM rsv_booking_segment WHERE occupation_no=?",
                    LocalDateTime.class, no)).isEqualTo(local(minute + 20));
            write(() -> booking.end(S, src(no), live, plan, "I1"));
            write(() -> booking.releaseItem(S, src(no), live, "I2"));
            assertThat(write(() -> booking.finish(S, src(no), live)).hold().status())
                    .isEqualTo("FINISHED");
        }
        // 此刻还有别人在用，晚了也开不了
        clock.set(NOW);
        var a = confirmed("A", room("ROOM1", 600, 630));
        var b = confirmed("B", room("ROOM1", 630, 660));
        clock.set(at(601));
        write(() -> booking.start(S, src("A"), a, room("ROOM1", 600, 630), "L1"));
        clock.set(at(670));
        assertThat(write(() -> booking.start(S, src("B"), b, room("ROOM1", 630, 660), "L1")).rejection())
                .isEqualTo("CAPACITY_UNAVAILABLE");
    }

    /** 开始一个项目只用它自己的资源：后一项的房间在自己时段之前仍归约好的别人。 */
    @Test
    void startingOneItemLeavesTheOtherItemsResourceToItsOwnWindow() {
        String two = rooms(600, 630, 630, 660);
        var a = confirmed("A", two);
        var b = confirmed("B", room("ROOM2", 600, 630));
        clock.set(at(601));
        var started = target(write(() -> booking.start(S, src("A"), a, two, "I1")));
        assertThat(counter("ROOM2", 630, "confirmed_qty")).isEqualTo(1);
        assertThat(used(S, "ROOM2", 630)).isEqualTo(1);
        assertThat(used(S, "ROOM2", 660)).isZero();

        var other = write(() -> booking.start(S, src("B"), b, room("ROOM2", 600, 630), "L1"));
        assertThat(other.rejection()).isNull();
        clock.set(at(629));
        write(() -> booking.end(S, src("B"), target(other), room("ROOM2", 600, 630), "L1"));
        write(() -> booking.end(S, src("A"), started, two, "I1"));
        assertThat(booking.hold(S, "A")).get().extracting(BeautyBooking.Hold::status).isEqualTo("IN_USE");

        clock.set(at(631));
        assertThat(write(() -> booking.start(S, src("A"), started, two, "I2")).rejection()).isNull();
        clock.set(at(655));
        write(() -> booking.end(S, src("A"), started, two, "I2"));
        assertThat(write(() -> booking.finish(S, src("A"), started)).hold().status()).isEqualTo("FINISHED");
    }

    /** 使用中的资源占到预计结束；超时占到此刻这一格。更晚的时段照常可约。 */
    @Test
    void resourceInUseIsStillBookableForLater() {
        var a = confirmed("A", room("ROOM1", 600, 660));
        clock.set(at(601));
        write(() -> booking.start(S, src("A"), a, room("ROOM1", 600, 660), "L1"));
        assertThat(write(() -> booking.reserve(S, src("B"), "B", room("ROOM1", 655, 700))).rejection())
                .isEqualTo("CAPACITY_UNAVAILABLE");
        assertThat(write(() -> booking.reserve(S, src("C"), "C", room("ROOM1", 1200, 1230))).rejection()).isNull();
        clock.set(at(671));
        assertThat(used(S, "ROOM1", 670)).isEqualTo(1);
        assertThat(used(S, "ROOM1", 675)).isZero();
    }

    /** 前一位超时：没结束前下一位开不了，一结束就能开（哪怕还在同一个五分钟格里）。 */
    @Test
    void nextBookingStartsAsSoonAsAnOverrunEnds() {
        var a = confirmed("A", room("ROOM1", 600, 630));
        var b = confirmed("B", room("ROOM1", 630, 660));
        clock.set(at(601));
        var running = target(write(() -> booking.start(S, src("A"), a, room("ROOM1", 600, 630), "L1")));
        clock.set(at(632));
        assertThat(write(() -> booking.start(S, src("B"), b, room("ROOM1", 630, 660), "L1")).rejection())
                .isEqualTo("CAPACITY_UNAVAILABLE");
        write(() -> booking.end(S, src("A"), running, room("ROOM1", 600, 630), "L1"));
        assertThat(write(() -> booking.start(S, src("B"), b, room("ROOM1", 630, 660), "L1")).rejection()).isNull();
    }

    /** 前一项超时，后一项晚于自己的时段照常开始，预计结束按时长顺延。 */
    @Test
    void laterItemStartsAfterItsWindowAndExtends() {
        String plan = twoItems(0);
        var hold = confirmed("A", plan);
        clock.set(at(130));
        var running = target(write(() -> booking.start(S, src("A"), hold, plan, "I1")));
        clock.set(at(175));
        write(() -> booking.end(S, src("A"), running, plan, "I1"));
        assertThat(write(() -> booking.start(S, src("A"), running, plan, "I2")).rejection()).isNull();
        assertThat(used(S, "STAFF1", 190)).isEqualTo(1);
        assertThat(used(S, "STAFF1", 195)).isZero();
    }

    /** 提前做后一项：别人约好的时段不能占，空着就可以。 */
    @Test
    void earlyItemCannotTakeAnotherBookingsSlot() {
        String two = rooms(600, 630, 630, 660);
        var a = confirmed("A", two);
        var b = confirmed("B", room("ROOM2", 600, 630));
        clock.set(at(601));
        assertThat(write(() -> booking.start(S, src("A"), a, two, "I2")).rejection())
                .isEqualTo("CAPACITY_UNAVAILABLE");
        write(() -> booking.release(S, src("B"), b, "CANCELLED"));
        assertThat(write(() -> booking.start(S, src("A"), a, two, "I2")).rejection()).isNull();
    }

    /** 作废一项立即放掉它的时段，重复放不重复扣；其他项目照常开工，已开始的项目不受影响。 */
    @Test
    void releasingOneItemFreesItsWindowAtOnce() {
        String two = rooms(600, 630, 630, 660);
        // 还没开工：放掉第一项，第二项照常
        var a = confirmed("A", two);
        for (int again = 0; again < 2; again++) {
            var released = write(() -> booking.releaseItem(S, src("A"), a, "I1"));
            assertThat(released.hold().status()).isEqualTo("CONFIRMED");
            assertThat(counter("ROOM1", 600, "confirmed_qty")).isZero();
            assertThat(counter("ROOM2", 630, "confirmed_qty")).isEqualTo(1);
        }
        assertThat(write(() -> booking.reserve(S, src("B"), "B", room("ROOM1", 600, 630))).rejection()).isNull();
        clock.set(at(631));
        var running = target(write(() -> booking.start(S, src("A"), a, two, "I2")));
        // 已开始的项目放不掉
        write(() -> booking.releaseItem(S, src("A"), running, "I2"));
        assertThat(used(S, "ROOM2", 640)).isEqualTo(1);
        write(() -> booking.end(S, src("A"), running, two, "I2"));
        assertThat(write(() -> booking.finish(S, src("A"), running)).hold().status()).isEqualTo("FINISHED");

        // 第一项做着时放掉第二项：别的顾客马上能约、能开工
        clock.set(NOW);
        String later = rooms(700, 730, 730, 760);
        var c = confirmed("C", later);
        clock.set(at(701));
        var serving = target(write(() -> booking.start(S, src("C"), c, later, "I1")));
        write(() -> booking.releaseItem(S, src("C"), serving, "I2"));
        var d = confirmed("D", room("ROOM2", 730, 760));
        // 整单收掉时不再碰已经放掉的单元：D 刚约进同一批桶，确认量还在
        clock.set(at(720));
        write(() -> booking.end(S, src("C"), serving, later, "I1"));
        assertThat(write(() -> booking.finish(S, src("C"), serving)).hold().status()).isEqualTo("FINISHED");
        assertThat(counter("ROOM2", 730, "confirmed_qty")).isEqualTo(1);
        clock.set(at(731));
        assertThat(write(() -> booking.start(S, src("D"), d, room("ROOM2", 730, 760), "L1")).rejection()).isNull();
    }

    /** 放掉一项之后整单取消：只释放剩下的，桶不多扣。 */
    @Test
    void wholeReleaseAfterOneItemWasReleased() {
        String two = rooms(600, 630, 630, 660);
        var a = confirmed("A", two);
        write(() -> booking.releaseItem(S, src("A"), a, "I1"));
        assertThat(write(() -> booking.release(S, src("A"), a, "CANCELLED")).hold().status()).isEqualTo("RELEASED");
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isZero();
        assertThat(counter("ROOM2", 630, "confirmed_qty")).isZero();
        assertThat(sql.queryForList("SELECT DISTINCT status FROM rsv_booking_unit WHERE hold_no='A'", String.class))
                .containsExactly("RELEASED");
    }

    /** 整单做完时放掉没开始过的项目；它没放掉之前，同一格里别的占用照样能取消。 */
    @Test
    void finishReleasesItemsThatNeverStarted() {
        sql.update("UPDATE rsv_resource SET capacity=2 WHERE resource_no='ROOM2'");
        String two = rooms(600, 630, 630, 660);
        var a = confirmed("A", two);
        var b = confirmed("B", room("ROOM2", 630, 660));
        clock.set(at(601));
        var running = target(write(() -> booking.start(S, src("A"), a, two, "I1")));
        assertThrows(BizException.class, () -> write(() -> booking.finish(S, src("A"), running)));
        assertThat(write(() -> booking.release(S, src("B"), b, "CANCELLED")).hold().status()).isEqualTo("RELEASED");
        assertThat(used(S, "ROOM2", 640)).isEqualTo(1);

        clock.set(at(620));
        write(() -> booking.end(S, src("A"), running, two, "I1"));
        assertThat(write(() -> booking.finish(S, src("A"), running)).hold().status()).isEqualTo("FINISHED");
        assertThat(used(S, "ROOM2", 640)).isZero();
        assertThat(counter("ROOM2", 640, "confirmed_qty")).isZero();
        assertThat(sql.queryForList("SELECT DISTINCT status FROM rsv_booking_unit WHERE hold_no='A'"
                + " AND resource_no='ROOM2'", String.class)).containsExactly("RELEASED");
    }

    @Test
    void concurrentReservationsOnOneSlotAdmitOnlyOne() throws Exception {
        var start = new CountDownLatch(1);
        List<CompletableFuture<Outcome>> racers = new ArrayList<>();
        for (String no : List.of("A1", "A2")) {
            racers.add(CompletableFuture.supplyAsync(() -> {
                await(start);
                return write(() -> booking.reserve(S, src(no), "H" + no, room("ROOM1", 600, 660)));
            }));
        }
        start.countDown();
        var outcomes = racers.stream().map(CompletableFuture::join).toList();
        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).filteredOn(o -> !o.succeeded()).extracting(Outcome::rejection)
                .containsExactly("CAPACITY_UNAVAILABLE");
        assertThat(counter("ROOM1", 600, "held_qty")).isEqualTo(1);
    }

    /** 调用方在加锁前读过 rsv_*（可重复读的旧快照）：桶计数的条件更新兜底，宁可失败也不超卖。 */
    @Test
    void staleSnapshotBeforeTheLockCannotOverbook() throws Exception {
        // 先让桶存在（占用后释放），后面两方都走「已有桶」的条件更新
        write(() -> booking.reserve(S, src("A0"), "H0", room("ROOM1", 600, 660)));
        write(() -> booking.release(S, src("A0"), new Target("H0", 1), "CANCELLED"));
        var firstHolds = new CountDownLatch(1);
        var secondRead = new CountDownLatch(1);
        var first = CompletableFuture.supplyAsync(() -> write(() -> {
            var outcome = booking.reserve(S, src("A1"), "H1", room("ROOM1", 600, 660));
            firstHolds.countDown();
            await(secondRead);
            sleep(300); // 让第二方先卡在资源根锁上
            return outcome;
        }));
        var second = CompletableFuture.<Object>supplyAsync(() -> {
            await(firstHolds);
            try {
                return write(() -> {
                    sql.queryForObject("SELECT COUNT(*) FROM rsv_booking_unit", Integer.class); // 建立快照
                    secondRead.countDown();
                    return booking.reserve(S, src("A2"), "H2", room("ROOM1", 600, 660));
                });
            } catch (RuntimeException failure) {
                return failure;
            }
        });
        assertThat(first.get(30, TimeUnit.SECONDS).succeeded()).isTrue();
        var result = second.get(30, TimeUnit.SECONDS);
        assertThat(result).isNotInstanceOf(Outcome.class).isInstanceOf(BizException.class);
        assertThat(counter("ROOM1", 600, "held_qty")).isEqualTo(1);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking WHERE hold_no='H2'", Integer.class)).isZero();
    }

    @Test
    void oneSourceHasOneCurrentHold() {
        assertThat(write(() -> booking.reserve(S, src("A1"), "H1", room("ROOM1", 600, 660))).succeeded()).isTrue();
        var second = write(() -> booking.reserve(S, src("A1"), "H2", room("ROOM1", 720, 780)));
        assertThat(second.rejection()).isEqualTo("CURRENT_HOLD_EXISTS");
        assertThat(booking.hold(S, "H2")).isEmpty();
        assertThat(booking.hold(S, "H1")).get().extracting(BeautyBooking.Hold::current).isEqualTo(true);
        assertThat(counter("ROOM1", 720, "held_qty")).isNull();
    }

    @Test
    void replaceReleasesTheOldHoldAsRescheduledAndReusesItsOwnCapacity() {
        write(() -> booking.reserve(S, src("A1"), "H1", room("ROOM1", 600, 660)));
        write(() -> booking.confirm(S, src("A1"), new Target("H1", 1), room("ROOM1", 600, 660)));
        // 与旧时段重叠：只有把旧占用记回才放得下
        var replaced = write(() -> booking.replace(S, src("A1"), new Target("H1", 2), "H2", room("ROOM1", 630, 690)));
        assertThat(replaced.rejection()).isNull();
        assertThat(replaced.hold().status()).isEqualTo("CONFIRMED");
        assertThat(replaced.hold().expiresAt()).isNull();
        assertThat(replaced.hold()).isEqualTo(booking.hold(S, "H2").orElseThrow());
        var old = sql.queryForMap("SELECT status,is_current,termination_reason,replaced_by_hold_no,version"
                + " FROM rsv_booking WHERE hold_no='H1'");
        assertThat(old).containsEntry("status", "RELEASED").containsEntry("termination_reason", "RESCHEDULED")
                .containsEntry("replaced_by_hold_no", "H2");
        assertThat(((Number) old.get("is_current")).intValue()).isZero();
        assertThat(sql.queryForObject("SELECT replaces_hold_no FROM rsv_booking WHERE hold_no='H2'", String.class))
                .isEqualTo("H1");
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isZero();
        assertThat(counter("ROOM1", 630, "confirmed_qty")).isEqualTo(1);
        assertThat(counter("ROOM1", 685, "confirmed_qty")).isEqualTo(1);

        // 被拒时一行不写：旧占用仍是当前
        write(() -> booking.reserve(S, src("B1"), "HB", room("ROOM1", 720, 780)));
        var rejected = write(() -> booking.replace(S, src("A1"), new Target("H2", 1), "H3", room("ROOM1", 720, 780)));
        assertThat(rejected.rejection()).isEqualTo("CAPACITY_UNAVAILABLE");
        assertThat(booking.hold(S, "H2")).get().extracting(BeautyBooking.Hold::status).isEqualTo("CONFIRMED");
        assertThat(booking.hold(S, "H3")).isEmpty();
        assertThat(counter("ROOM1", 630, "confirmed_qty")).isEqualTo(1);
    }

    @Test
    void rejectionCodes() {
        write(() -> booking.reserve(S, src("A1"), "H1", room("ROOM1", 600, 660)));
        assertThat(write(() -> booking.reserve(S, src("A2"), "H2", room("ROOM1", 630, 690))).rejection())
                .isEqualTo("CAPACITY_UNAVAILABLE");
        var past = ResourcePlanContract.encode(List.of(demand("ROOM1", NOW.minusSeconds(300), NOW.plusSeconds(300))),
                List.of());
        assertThat(write(() -> booking.reserve(S, src("A3"), "H3", past)).rejection()).isEqualTo("PLAN_START_IN_PAST");
        sql.update("UPDATE rsv_resource SET status='DISABLED' WHERE resource_no='ROOM2'");
        assertThat(write(() -> booking.reserve(S, src("A4"), "H4", room("ROOM2", 600, 660))).rejection())
                .isEqualTo("RESOURCE_UNAVAILABLE");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking", Integer.class)).isEqualTo(1);
        // 目标版本不符是数据矛盾，不是业务拒绝
        var stale = assertThrows(BizException.class,
                () -> write(() -> booking.confirm(S, src("A1"), new Target("H1", 7), room("ROOM1", 600, 660))));
        assertEquals(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE, stale.errorCode());
        // 没有行业事务不许写
        assertThrows(IllegalStateException.class, () -> booking.reserve(S, src("A5"), "H5", room("ROOM1", 900, 960)));
    }

    @Test
    void lapsedHoldCannotBeConfirmedButItsReleaseFreesCapacity() {
        write(() -> booking.reserve(S, src("A1"), "H1", room("ROOM1", 600, 660)));

        clock.set(NOW.plusSeconds(900));
        assertThat(write(() -> booking.confirm(S, src("A1"), new Target("H1", 1), room("ROOM1", 600, 660)))
                .rejection()).isEqualTo("HOLD_NOT_LIVE");
        var released = write(() -> booking.release(S, src("A1"), new Target("H1", 1), "CONFIRM_REJECTED"));
        assertThat(released.hold().status()).isEqualTo("RELEASED");
        assertThat(released.hold().current()).isFalse();
        assertThat(counter("ROOM1", 600, "held_qty")).isZero();
        assertThat(used(S, "ROOM1", 600)).isZero();
    }

    @Test
    void releaseRecordsTheCallerReasonAndFreesCapacity() {
        write(() -> booking.reserve(S, src("A1"), "H1", room("ROOM1", 600, 660)));
        write(() -> booking.confirm(S, src("A1"), new Target("H1", 1), room("ROOM1", 600, 660)));
        var released = write(() -> booking.release(S, src("A1"), new Target("H1", 2), "NO_SHOW"));
        assertThat(released.hold().status()).isEqualTo("RELEASED");
        assertThat(sql.queryForObject("SELECT termination_reason FROM rsv_booking WHERE hold_no='H1'", String.class))
                .isEqualTo("NO_SHOW");
        assertThat(used(S, "ROOM1", 600)).isZero();
        assertThat(write(() -> booking.reserve(S, src("A1"), "H2", room("ROOM1", 600, 660))).succeeded()).isTrue();
    }

    @Test
    void singleResourcePlanPreservesMultipleResourcesAndFreshReads() {
        assertThat(used(S, "ROOM1", 600)).isZero();
        assertThat(trace.fixedWindows).as("单资源的桶、单元和使用段").isEqualTo(3);
        assertThat(write(() -> booking.reserve(S, src("ONE"), "ONE", room("ROOM1", 600, 660))).succeeded()).isTrue();
        assertThat(used(S, "ROOM1", 600)).isOne();
        assertThat(used(S, "ROOM2", 600)).isZero();
        trace.fixedWindows = 0;
        var slots = booking.capacity(S, Set.of("ROOM1", "ROOM2"), at(600), at(605), null);
        assertThat(slots).hasSize(2).allMatch(slot -> slot.used() == (slot.resourceNo().equals("ROOM1") ? 1 : 0));
        assertThat(trace.fixedWindows).isZero();
    }

    @Test
    void capacityReadsSegmentsOnceAndRestrictsUnitWindow() {
        var plan = room("ROOM1", 600, 660);
        var target = confirmed("WINDOW", plan);
        clock.set(at(610));
        assertThat(write(() -> booking.start(S, src("WINDOW"), target, plan, "L1")).succeeded()).isTrue();
        trace.segmentReads = 0;
        trace.boundedUnits = false;
        var slots = booking.capacity(S, Set.of("ROOM1"), at(611), at(621), null);
        assertThat(slots).hasSize(3).allMatch(slot -> slot.used() == 1);
        assertThat(trace.segmentReads).isOne();
        assertThat(trace.boundedUnits).isTrue();
        assertThat(booking.facts(S, Set.of("ROOM1"), at(611)).getFirst().actualUsed()).isOne();
    }

    @Test
    void confirmChecksSourceAndRollsBackExtraUnitsOutsideWindow() {
        var plan = room("ROOM1", 600, 660);
        var target = new Target("EXTRA", 1);
        write(() -> booking.reserve(S, src("EXTRA"), "EXTRA", plan));
        String change = "UPDATE rsv_booking_unit SET source_line_ref=? WHERE hold_no='EXTRA' AND start_at=?";
        String original = sql.queryForObject("SELECT source_line_ref FROM rsv_booking_unit WHERE hold_no='EXTRA'"
                + " AND start_at=?", String.class, local(655));
        sql.update(change, "WRONG", local(655));
        trace.startWrites = 0;
        assertThrows(BizException.class, () -> write(() -> booking.confirm(S, src("EXTRA"), target, plan)));
        assertThat(trace.startWrites).isZero();
        sql.update(change, original, local(655));
        sql.update("""
                INSERT INTO rsv_booking_unit (tenant_no,entity_no,store_no,hold_no,unit_no,resource_no,
                  bucket_no,start_at,end_at,qty,status,source_line_ref)
                VALUES ('MAIN','E','S','EXTRA','STRAY','ROOM1','STRAY',?,?,1,'HELD','L1')
                """, local(660), local(665));
        assertThrows(BizException.class, () -> write(() -> booking.confirm(S, src("EXTRA"), target, plan)));
        assertThat(counter("ROOM1", 600, "held_qty")).isOne();
        assertThat(counter("ROOM1", 655, "confirmed_qty")).isZero();
        assertThat(booking.hold(S, "EXTRA").orElseThrow().version()).isOne();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking_unit WHERE status='HELD'", Integer.class))
                .isEqualTo(13);
    }

    @Test
    void sparseBucketIdsCannotConfirmAnInterleavedBooking() {
        var plan = room("ROOM1", 600, 660);
        assertThat(write(() -> booking.reserve(S, src("FIRST"), "FIRST", plan)).succeeded()).isTrue();
        assertThat(write(() -> booking.reserve(S, src("NEXT"), "NEXT", room("ROOM1", 660, 720))).succeeded()).isTrue();
        sql.update("UPDATE rsv_resource_bucket SET id=id+1000 WHERE start_at=?", local(625));
        assertThat(write(() -> booking.confirm(S, src("FIRST"), new Target("FIRST", 1), plan)).succeeded()).isTrue();
        assertThat(trace.rangeWrites).isZero();
        assertThat(counter("ROOM1", 625, "confirmed_qty")).isOne();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_resource_bucket WHERE held_qty=1"
                + " AND confirmed_qty=0 AND start_at>=?", Integer.class, local(660))).isEqualTo(12);
    }

    @Test
    void sparseIdsCannotConsumeAnInterleavedBooking() {
        var plan = room("ROOM1", 600, 660);
        var target = confirmed("FIRST", plan);
        confirmed("OTHER", room("ROOM1", 660, 720));
        for (String table : List.of("rsv_resource_bucket", "rsv_booking_unit")) {
            sql.update("UPDATE " + table + " SET id=id+1000 WHERE start_at=?", local(625));
        }
        clock.set(at(610));
        trace.rangeWrites = 0;
        assertThat(write(() -> booking.start(S, src("FIRST"), target, plan, "L1")).succeeded()).isTrue();
        assertThat(trace.rangeWrites).as("中间混有其他预约时须回退").isZero();
        assertThat(counter("ROOM1", 625, "confirmed_qty")).isZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_resource_bucket WHERE confirmed_qty=1"
                + " AND start_at>=?", Integer.class, local(660))).isEqualTo(12);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking_unit WHERE hold_no='OTHER'"
                + " AND status='CONFIRMED' AND consumed_at IS NULL AND version=1", Integer.class)).isEqualTo(12);
    }

    @Test
    void switchedBucketReferenceCannotConsumeAnotherSlot() {
        var plan = room("ROOM1", 600, 660);
        var target = confirmed("SWAP", plan);
        clock.set(at(610));
        sql.update("""
                UPDATE rsv_booking_unit SET bucket_no=(
                  SELECT bucket_no FROM rsv_resource_bucket WHERE resource_no='ROOM1' AND start_at=?
                ) WHERE hold_no='SWAP' AND start_at=?
                """, local(600), local(655));
        trace.startWrites = 0;
        assertThrows(BizException.class, () -> write(() -> booking.start(S, src("SWAP"), target, plan, "L1")));
        assertThat(trace.startWrites).as("桶号错配时写前失败").isZero();
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isOne();
        assertThat(counter("ROOM1", 655, "confirmed_qty")).isOne();
        assertThat(booking.hold(S, "SWAP").orElseThrow().version()).isEqualTo(2);
    }

    @Test
    void shortLineCannotPartiallyConsumeOnLostBucket() {
        var plan = room("ROOM1", 600, 660);
        var target = confirmed("SHORT", plan);
        clock.set(at(610));
        sql.update("UPDATE rsv_resource_bucket SET confirmed_qty=0 WHERE resource_no='ROOM1' AND start_at=?",
                local(655));
        assertThrows(BizException.class, () -> write(() -> booking.start(S, src("SHORT"), target, plan, "L1")));
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isOne();
        assertThat(sql.queryForObject("""
                SELECT COUNT(*) FROM rsv_booking_unit WHERE status='CONFIRMED' AND consumed_at IS NULL AND version=1
                """, Integer.class)).isEqualTo(12);
        assertThat(booking.hold(S, "SHORT").orElseThrow().version()).isEqualTo(2);
    }

    @Test
    void twoSourcesOnOneSlotDeductTheirTotalOnlyOnce() {
        sql.update("UPDATE rsv_resource SET capacity=2 WHERE resource_no='ROOM1'");
        var span = List.of(new ResourcePlanContract.Interval(at(600), at(660)));
        var plan = ResourcePlanContract.encode(List.of(
                new ResourcePlanContract.Demand("ROOM1", "L1:R:0", 1, span),
                new ResourcePlanContract.Demand("ROOM1", "L1:R:1", 1, span)), List.of());
        var target = confirmed("DOUBLE", plan);
        clock.set(at(610));
        assertThat(write(() -> booking.start(S, src("DOUBLE"), target, plan, "L1")).succeeded()).isTrue();
        assertThat(counter("ROOM1", 600, "confirmed_qty")).isZero();
        assertThat(used(S, "ROOM1", 615)).isEqualTo(2);
    }

    @Test
    void skillCoverageIsLocalToOneDecision() {
        var plan = staff(120, 180, "G1");
        var source = src("SK");
        assertThat(write(() -> booking.reserve(S, source, "SK", plan)).succeeded()).isTrue();
        assertThat(trace.skillReads).isOne();
        trace.skillReads = 0;
        assertThat(write(() -> booking.confirm(S, source, new Target("SK", 1), plan)).succeeded()).isTrue();
        assertThat(trace.skillReads).isOne();
        clock.set(at(121));
        var target = new Target("SK", 2);
        for (String invalid : List.of("status='REVOKED'", "store_no='T'", "sku_no='OTHER'", "deleted=1")) {
            sql.update("UPDATE rsv_personnel_skill SET " + invalid);
            assertThat(write(() -> booking.start(S, source, target, plan, "L1")).rejection())
                    .isEqualTo("RESOURCE_UNAVAILABLE");
            assertThat(counter("STAFF1", 120, "confirmed_qty")).isOne();
            sql.update("UPDATE rsv_personnel_skill SET status='VERIFIED',store_no=NULL,sku_no=NULL,deleted=0");
        }
        trace.skillReads = 0;
        assertThat(write(() -> booking.start(S, source, target, plan, "L1")).succeeded()).isTrue();
        assertThat(trace.skillReads).isOne();
    }

    @Test
    void skillChangesAtSlotBoundary() {
        var plan = staff(120, 180, "G1");
        sql.update("UPDATE rsv_personnel_skill SET valid_to=?", local(150));
        sql.update("""
                INSERT INTO rsv_personnel_skill(entity_no,skill_no,personnel_no,goods_no,store_no,valid_from,status)
                VALUES('E','NEXT','P1','G1','S',?,'VERIFIED')
                """, local(150).plusSeconds(1));
        assertThat(write(() -> booking.reserve(S, src("GAP"), "GAP", plan)).rejection())
                .isEqualTo("RESOURCE_UNAVAILABLE");
        sql.update("UPDATE rsv_personnel_skill SET valid_from=? WHERE skill_no='NEXT'", local(150));
        trace.skillReads = 0;
        assertThat(write(() -> booking.reserve(S, src("OK"), "OK", plan)).succeeded()).isTrue();
        assertThat(trace.skillReads).isEqualTo(2);
    }

    @Test
    void rosterPlanUsesResourceIndexBeforeRuleOrdering() {
        sql.update("""
                INSERT INTO rsv_schedule_rule(tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,timezone,
                        weekday_mask,start_minute,end_minute,end_day_offset,valid_from,status)
                WITH RECURSIVE seq(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM seq WHERE i<624)
                SELECT 'MAIN','E',CONCAT('X',i),'WEEKLY',CONCAT('X',i),'S','UTC',127,0,0,1,'2026-01-01','ACTIVE'
                FROM seq
                """);
        assertThat(booking.rosterWindows(S, Set.of("ROOM1"), at(600), at(660))).hasSize(1);
        var plan = sql.queryForList("EXPLAIN FORMAT=TRADITIONAL " + trace.rosterSql,
                "MAIN", "E", "2026-12-10", "2026-12-06", "ROOM1");
        assertThat(plan).filteredOn(row -> "w".equals(row.get("table"))).singleElement()
                .satisfies(row -> assertThat(row.get("key")).isEqualTo("idx_mch_schedule_resource"));
    }

    @Test
    void singleRosterRebindsAfterScheduleChanges() {
        assertThat(booking.windows(S, Set.of("ROOM1"), at(600), at(660)))
                .singleElement().satisfies(w -> assertThat(w.resourceNo()).isEqualTo("ROOM1"));
        assertThat(trace.fixedWindows).as("单资源周排班").isOne();
        sql.update("UPDATE rsv_schedule_rule SET status='INACTIVE' WHERE resource_no='ROOM1'");
        assertThat(booking.windows(S, Set.of("ROOM1"), at(600), at(660))).isEmpty();
        assertThat(booking.windows(S, Set.of("ROOM2"), at(600), at(660)))
                .singleElement().satisfies(w -> assertThat(w.resourceNo()).isEqualTo("ROOM2"));
        assertThat(trace.fixedWindows).isEqualTo(3);
        assertThat(booking.windows(S, Set.of("ROOM1", "ROOM2"), at(600), at(660)))
                .singleElement().satisfies(w -> assertThat(w.resourceNo()).isEqualTo("ROOM2"));
        assertThat(trace.fixedWindows).isEqualTo(3);
    }

    @Test
    void exceptionScopeIncludesStoreAndTarget() {
        sql.update("""
                INSERT INTO rsv_schedule_rule(tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,timezone,
                        start_minute,end_minute,end_day_offset,valid_from,valid_to,status) VALUES
                  ('MAIN','E','LE1','LEAVE','ROOM2','S','UTC',600,660,0,'2026-12-08','2026-12-08','ACTIVE'),
                  ('MAIN','E','CL1','CLOSED',NULL,'S','UTC',660,720,0,'2026-12-08','2026-12-08','ACTIVE')
                """);
        assertThat(booking.windows(S, Set.of("ROOM1", "ROOM2"), at(600), at(720)))
                .singleElement().satisfies(window -> {
                    assertThat(window.resourceNo()).isEqualTo("ROOM1");
                    assertThat(window.endAt()).isEqualTo(at(660));
                });
        assertThat(trace.scopedExceptions).as("按资源和全店范围读例外").isTrue();
        assertThat(trace.fixedExceptions).isZero();
        assertThat(booking.windows(S, Set.of("ROOM2"), at(600), at(720))).isEmpty();
        assertThat(booking.windows(S, Set.of("ROOM1"), at(600), at(720)))
                .singleElement().satisfies(w -> assertThat(w.endAt()).isEqualTo(at(660)));
        assertThat(trace.fixedExceptions).isEqualTo(2);
    }

    @Test
    void staffIsSharedAcrossStoresAndBookableOnlyWhereScheduled() {
        var morning = staff(120, 180, "G1");
        assertThat(write(() -> booking.reserve(S, src("A1"), "H1", morning)).succeeded()).isTrue();
        // 同一人员从 T 店看也被占（桶按资源、不按店）
        assertThat(booking.capacity(T, Set.of("STAFF1"), at(120), at(125), null).getFirst().used()).isEqualTo(1);
        // T 店上午没有班表
        assertThat(write(() -> booking.reserve(T, src("A2"), "H2", morning)).rejection())
                .isEqualTo("RESOURCE_UNAVAILABLE");
        // 下午在 T 店可约
        assertThat(write(() -> booking.reserve(T, src("A3"), "H3", staff(780, 840, "G1"))).succeeded()).isTrue();
        // 没有技能
        assertThat(write(() -> booking.reserve(S, src("A4"), "H4", staff(300, 360, "G2"))).rejection())
                .isEqualTo("RESOURCE_UNAVAILABLE");
        assertThat(booking.candidates(S, true, at(120), 10)).extracting(BeautyBooking.Fact::resourceNo)
                .containsExactly("ROOM1", "ROOM2", "STAFF1");
        assertThat(booking.candidates(T, true, at(120), 10)).extracting(BeautyBooking.Fact::resourceNo)
                .containsExactly("STAFF1");
        assertThat(booking.windows(T, Set.of("STAFF1"), DAY, DAY.plusSeconds(86400)))
                .extracting(BeautyBooking.Window::startAt).containsExactly(at(720));
    }

    @Test
    void bookingWritesRebindWithoutParsingStatusConstantsAgain() {
        var first = room("ROOM1", 600, 660);
        var second = room("ROOM2", 600, 660);
        var one = confirmed("P1", first);
        var two = confirmed("P2", second);
        clock.set(at(610));
        assertThat(write(() -> booking.start(S, src("P1"), one, first, "L1")).succeeded()).isTrue();
        var shapes = java.util.Map.copyOf(trace.writes);
        assertThat(shapes).hasSize(7);
        trace.writes.clear();
        clock.set(NOW);
        confirmed("P3", room("ROOM1", 720, 780));
        clock.set(at(620));
        assertThat(write(() -> booking.start(S, src("P2"), two, second, "L1")).succeeded()).isTrue();
        assertThat(trace.writes).hasSameSizeAs(shapes);
        shapes.forEach((sqlText, binding) -> assertThat(trace.writes.get(sqlText)).as(sqlText).isSameAs(binding));
    }

    @Test
    void openCleaningOccupiesCapacity() {
        sql.update("INSERT INTO rsv_booking (tenant_no,entity_no,hold_no,store_no,source_type,source_no,is_current,"
                + "status,version,ended_at) VALUES ('MAIN','E','HF','S','APPOINTMENT','OLD',0,'FINISHED',4,?)", local(600));
        sql.update("INSERT INTO rsv_booking_segment (tenant_no,entity_no,segment_no,occupation_no,logical_demand_no,"
                + "resource_no,source_group_ref,role_slot,qty,qualification_json,actual_start_at,expected_end_at,"
                + "actual_end_at,cleaning_from) VALUES ('MAIN','E','SG1','HF','SG1','ROOM2','L','ROOM',1,'[]',?,?,?,?)",
                local(540), local(600), local(600), local(600));
        assertThat(write(() -> booking.reserve(S, src("A1"), "H1", room("ROOM2", 600, 630))).rejection())
                .isEqualTo("CAPACITY_UNAVAILABLE");
        assertThat(booking.facts(S, Set.of("ROOM2"), at(605))).extracting(BeautyBooking.Fact::actualUsed)
                .containsExactly(1L);
        var plan = sql.queryForList("EXPLAIN FORMAT=TRADITIONAL " + trace.usageSql,
                "MAIN", "E", "ROOM2", local(605), local(610), local(605), local(610), local(605));
        assertThat(plan).filteredOn(row -> "s".equals(row.get("table"))).singleElement().satisfies(row -> {
            assertThat(row.get("key")).isEqualTo("idx_rcs_busy");
            assertThat(row.get("type")).isEqualTo("range");
        });
        sql.update("UPDATE rsv_booking_segment SET cleaning_completed_at=? WHERE segment_no='SG1'",
                local(615).plusNanos(1_000_000));
        assertThat(used(S, "ROOM2", 615)).isOne();
        sql.update("UPDATE rsv_booking_segment SET cleaning_completed_at=? WHERE segment_no='SG1'", local(615));
        assertThat(used(S, "ROOM2", 615)).isZero();
        assertThat(write(() -> booking.reserve(S, src("A1"), "H1", room("ROOM2", 615, 645))).succeeded()).isTrue();
    }

    // ---------------------------------------------------------------- 夹具

    private Outcome write(Supplier<Outcome> work) {
        return tx.execute(status -> work.get());
    }

    private int used(Scope scope, String resource, int minute) {
        return booking.capacity(scope, Set.of(resource), at(minute), at(minute + 5), null).getFirst().used();
    }

    private Integer counter(String resource, int minute, String column) {
        var rows = sql.queryForList("SELECT " + column + " FROM rsv_resource_bucket WHERE resource_no=? AND start_at=?",
                Integer.class, resource, local(minute));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    static Source src(String no) {
        return new Source(BeautyBooking.SOURCE_APPOINTMENT, no);
    }

    static Instant at(int minute) {
        return DAY.plusSeconds(minute * 60L);
    }

    static LocalDateTime local(int minute) {
        return LocalDateTime.ofInstant(at(minute), ZoneOffset.UTC);
    }

    static String room(String resource, int from, int to) {
        return ResourcePlanContract.encode(List.of(demand(resource, at(from), at(to))), List.of());
    }

    static String staff(int from, int to, String goods) {
        return ResourcePlanContract.encode(List.of(demand("STAFF1", at(from), at(to))),
                List.of(new ResourcePlanContract.Qualification("STAFF1", "L1:R:0", goods, null, true)));
    }

    /** STAFF1 两项：120–140、150–170（整体后移 {@code shift} 分钟），中间空 10 分钟。 */
    private static String twoItems(int shift) {
        var first = new ResourcePlanContract.Demand("STAFF1", "I1:R:0", 1,
                List.of(new ResourcePlanContract.Interval(at(120 + shift), at(140 + shift))));
        var second = new ResourcePlanContract.Demand("STAFF1", "I2:R:0", 1,
                List.of(new ResourcePlanContract.Interval(at(150 + shift), at(170 + shift))));
        return ResourcePlanContract.encode(List.of(first, second),
                List.of(new ResourcePlanContract.Qualification("STAFF1", "I1:R:0", "G1", null, true),
                        new ResourcePlanContract.Qualification("STAFF1", "I2:R:0", "G1", null, true)));
    }

    /** 两项各用一间房：I1 用 ROOM1，I2 用 ROOM2。 */
    private static String rooms(int from1, int to1, int from2, int to2) {
        return ResourcePlanContract.encode(List.of(
                new ResourcePlanContract.Demand("ROOM1", "I1:R:0", 1,
                        List.of(new ResourcePlanContract.Interval(at(from1), at(to1)))),
                new ResourcePlanContract.Demand("ROOM2", "I2:R:0", 1,
                        List.of(new ResourcePlanContract.Interval(at(from2), at(to2))))), List.of());
    }

    private static Target target(Outcome outcome) {
        return new Target(outcome.hold().holdNo(), outcome.hold().version());
    }

    /** 占用并确认；占用号同时用作来源号。 */
    private Target confirmed(String no, String plan) {
        assertThat(write(() -> booking.reserve(S, src(no), no, plan)).rejection()).isNull();
        var hold = write(() -> booking.confirm(S, src(no), new Target(no, 1), plan)).hold();
        return new Target(no, hold.version());
    }

    private static ResourcePlanContract.Demand demand(String resource, Instant from, Instant to) {
        return new ResourcePlanContract.Demand(resource, "L1:R:0", 1, List.of(new ResourcePlanContract.Interval(from, to)));
    }

    /** 技能只认本店或不限店、已核验、在有效期内、未删除的行；平台人员事实不再带技能（G5）。 */
    @Test
    void skillsReturnOnlyVerifiedCurrentStoreOrEntityWideRows() {
        String ins = "INSERT INTO rsv_personnel_skill (tenant_no,entity_no,skill_no,personnel_no,store_no,goods_no,"
                + "sku_no,valid_from,valid_to,status,deleted) VALUES ('MAIN','E',?,?,?,?,?,?,?,?,?)";
        sql.update(ins, "SK2", "P1", "S", "G2", "SKU2", "2026-01-01 00:00:00", null, "VERIFIED", 0);
        sql.update(ins, "SK3", "P1", "T", "G3", null, "2026-01-01 00:00:00", null, "VERIFIED", 0);
        sql.update(ins, "SK4", "P1", null, "G4", null, "2026-01-01 00:00:00", null, "PENDING", 0);
        sql.update(ins, "SK5", "P1", null, "G5", null, "2026-01-01 00:00:00", "2026-06-01 00:00:00", "VERIFIED", 0);
        sql.update(ins, "SK6", "P1", null, "G6", null, "2026-01-01 00:00:00", null, "VERIFIED", 1);
        sql.update(ins, "SK7", "P2", null, "G7", null, "2026-01-01 00:00:00", null, "VERIFIED", 0);
        var found = booking.skills(S, Set.of("P1"), at(600));
        assertThat(found).extracting(BeautyBooking.Skill::goodsNo).containsExactlyInAnyOrder("G1", "G2");
        assertThat(found).filteredOn(skill -> skill.goodsNo().equals("G2")).singleElement()
                .satisfies(skill -> { assertEquals("S", skill.storeNo()); assertEquals("SKU2", skill.skuNo()); });
        assertThrows(IllegalArgumentException.class, () -> booking.skills(S, Set.of(), at(600)));
    }

    private void resource(String no, String store, String type, String personnel, int capacity) {
        sql.update("INSERT INTO rsv_resource (tenant_no,entity_no,resource_no,store_no,resource_type,personnel_no,name,"
                + "capacity,status) VALUES ('MAIN','E',?,?,?,?,?,?,'ACTIVE')", no, store, type, personnel, no, capacity);
    }

    private void rule(String no, String resource, String store, int start, int end, int offset) {
        sql.update("INSERT INTO rsv_schedule_rule (tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,timezone,"
                + "weekday_mask,start_minute,end_minute,end_day_offset,valid_from,status) VALUES ('MAIN','E',?,'WEEKLY',"
                + "?,?,'UTC',127,?,?,?,'2026-01-01','ACTIVE')", no, resource, store, start, end, offset);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(30, TimeUnit.SECONDS));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** P1 在 S、T 两店各有一条有效任职；两店都在营业。 */
    private static final class FakePlatform implements StaffEmploymentFactsPort {
        @Override
        public OwnerFacts owner(String tenantNo, String entityNo, Set<String> storeNos) {
            var stores = new java.util.HashMap<String, StoreFact>();
            for (String no : storeNos)
                if (Set.of("S", "T").contains(no)) stores.put(no, new StoreFact(no, "ACTIVE", true));
            return new OwnerFacts(true, stores);
        }

        @Override
        public List<Employment> employments(EmploymentQuery query) {
            var all = List.of(
                    new Employment("P1", "ACTIVE", "AS", "S", "ACTIVE", true, Instant.parse("2026-01-01T00:00:00Z"), null),
                    new Employment("P1", "ACTIVE", "AT", "T", "ACTIVE", true, Instant.parse("2026-01-01T00:00:00Z"), null));
            return all.stream().filter(e -> query.personnelNos().contains(e.personnelNo())
                    && query.storeNos().contains(e.storeNo())).toList();
        }
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        MutableClock(Instant now) {
            this.now = new AtomicReference<>(now);
        }

        void set(Instant value) {
            now.set(value);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
