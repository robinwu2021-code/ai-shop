package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Accept;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Scope;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Target;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Binding;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Decision;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.State;
import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import java.util.List;
import java.nio.charset.StandardCharsets;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RsvCommandCompletionTest {
    private static final String PLAN = """
            {"schemaVersion":1,"demands":[{"resourceNo":"ROOM","sourceLineRef":"LINE","quantity":1,
            "intervals":[{"startAt":"2026-12-01T02:00:00Z","endAt":"2026-12-01T02:05:00Z"}]}],"qualifications":[]}
            """;
    private static final Binding BINDING = binding("a".repeat(64));
    private static final Receipt ORIGINAL = original(BINDING);

    private JdbcTemplate jdbc;
    private RsvCommandCompletion receipts;
    private RsvCommandAcceptance acceptance;
    private DriverManagerDataSource source;

    @BeforeEach
    void schema() throws Exception {
        source = new DriverManagerDataSource("jdbc:h2:mem:rsv_command_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA trade_fixture");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_booking (
                    tenant_no VARCHAR, entity_no VARCHAR, store_no VARCHAR, source_type VARCHAR, source_no VARCHAR,
                    hold_no VARCHAR, status VARCHAR, version BIGINT, is_current INT, deleted INT,
                    execution_started_at TIMESTAMP, termination_reason VARCHAR, terminated_at TIMESTAMP,
                    replaced_by_hold_no VARCHAR
                )
                """);
        jdbc.execute("""
                CREATE TABLE sys_idempotent (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY, idem_key VARCHAR(128), endpoint VARCHAR(128),
                    user_no VARCHAR(64), result_json TEXT, created_at TIMESTAMP, expire_at TIMESTAMP,
                    request_hash VARCHAR(64), UNIQUE(idem_key, endpoint)
                )
                """);
        configureReceipts();
    }

    private void configureReceipts() throws Exception {
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(SysIdempotentMapper.class);
        var sessions = new MybatisSqlSessionFactoryBean();
        sessions.setDataSource(source);
        sessions.setConfiguration(config);
        var mapper = new SqlSessionTemplate(sessions.getObject()).getMapper(SysIdempotentMapper.class);
        var transactionManager = new DataSourceTransactionManager(source);
        var port = new RequestIdempotencyPortImpl(mapper, JsonMapper.builder().build());
        receipts = new RsvCommandCompletion(source, transactionManager, port);
        acceptance = new RsvCommandAcceptance(transactionManager, port);
    }

    @Test
    void acceptsOneOriginalCommandAndRejectsChangedInputUnderItsKey() {
        var scope = new Scope("MAIN", "ENTITY", "STORE");
        var request = new Accept(scope, "RESERVE", "same-key", "APPOINTMENT", "APT", 0, 1, null, PLAN);
        var first = acceptance.accept(request);
        assertEquals("ACCEPTED", first.status());
        assertEquals(first, acceptance.accept(request));
        acceptance.requireAccepted(first);
        assertThrows(BizException.class, () -> acceptance.accept(
                new Accept(scope, "RESERVE", "same-key", "APPOINTMENT", "APT2", 0, 1, null, PLAN)));
        var forged = new Receipt(binding("b".repeat(64)), first.ownerNo(), "ACCEPTED", first.revision(),
                first.expectedOwnerVersion(), first.target(), first.frozenPayload(), null, null);
        assertThrows(BizException.class, () -> acceptance.requireAccepted(forged));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class));
        assertFalse(jdbc.queryForObject("SELECT result_json FROM sys_idempotent", String.class)
                .contains("schemaVersion"));
    }

    @Test
    void commitAndReplayTheOriginalTerminalReceipt() {
        var first = receipts.complete(ORIGINAL, this::reserve);
        assertEquals(first, receipts.find(ORIGINAL).orElseThrow());
        assertEquals(first, receipts.complete(ORIGINAL, () -> fail("must not reapply resource changes")));
        assertThrows(BizException.class, () -> receipts.find(original(binding("b".repeat(64)))));
        assertEquals(1, bookings());
        String stored = jdbc.queryForObject("SELECT result_json FROM sys_idempotent", String.class);
        assertNotNull(stored);
        assertFalse(stored.contains("frozenPayload"), stored);
        assertFalse(stored.contains("schemaVersion"), stored);
    }

    @Test
    void readCanonicalHoldOnlyAgainstThePersistedOriginalOutcome() {
        var terminal = receipts.complete(ORIGINAL, this::reserve);
        var lookup = new RsvHoldLookup(source, receipts, JsonMapper.builder().build(), "trade_fixture");
        var hold = lookup.find(terminal, "HOLD");
        assertEquals("HELD", hold.status());
        assertEquals(1, hold.version());
        assertEquals(1, hold.ownerVersion());
        assertEquals(BINDING.planHash(), hold.planHash());
        assertThrows(BizException.class, () -> lookup.find(terminal, "OTHER_HOLD"));

        jdbc.update("UPDATE trade_fixture.rsv_booking SET version=2 WHERE hold_no='HOLD'");
        assertThrows(BizException.class, () -> lookup.find(terminal, "HOLD"));
        jdbc.update("UPDATE trade_fixture.rsv_booking SET version=1,store_no='WRONG' WHERE hold_no='HOLD'");
        assertThrows(BizException.class, () -> lookup.find(terminal, "HOLD"));
    }

    @Test
    void aPlausibleHoldWithoutItsCommittedCommandCannotBeRead() {
        var terminal = reserve();
        var lookup = new RsvHoldLookup(source, receipts, JsonMapper.builder().build(), "trade_fixture");
        assertThrows(BizException.class, () -> lookup.find(terminal, "HOLD"));
    }

    @Test
    void reservesThenConfirmsTheOriginalHoldWithCanonicalRowsAndReceipt() {
        newBookingFixture();
        var writer = newBookingWriter(true);
        var reserve = newCommand("RESERVE", "APT", "r1", 0, 1, null);
        var held = writer.execute(reserve, null, permission(reserve));
        assertEquals("SUCCEEDED", held.status());
        var json = JsonMapper.builder().build();
        String holdNo = json.readTree(held.resultPayload()).path("holdNo").asString();
        var hold = new RsvHoldLookup(source, receipts, json, "trade_fixture").find(held, holdNo);
        assertEquals("HELD", hold.status());
        assertEquals(1, jdbc.queryForObject("SELECT held_qty FROM trade_fixture.rsv_resource_bucket", Integer.class));
        var compete = newCommand("RESERVE", "OTHER", "r2", 0, 1, null);
        assertEquals("CAPACITY_UNAVAILABLE", writer.execute(compete, null, permission(compete)).rejectionCode());
        assertEquals(1, bookings());
        var confirm = newCommand("CONFIRM", "APT", "c1", hold.ownerVersion(), 2,
                new Target(holdNo, hold.version(), hold.leaseRevision()));
        var confirmed = writer.execute(confirm, held, permission(confirm));
        assertEquals("SUCCEEDED", confirmed.status());
        assertEquals("CONFIRMED", new RsvHoldLookup(source, receipts, json, "trade_fixture").find(confirmed, holdNo)
                .status());
        assertEquals(0, jdbc.queryForObject("SELECT held_qty FROM trade_fixture.rsv_resource_bucket", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT confirmed_qty FROM trade_fixture.rsv_resource_bucket",
                Integer.class));
        assertEquals(confirmed, writer.execute(confirm, held, permission(confirm)));
    }

    @Test
    void actualStartAndEndMoveTheSameHoldAndReplayTheOriginalReceipts() {
        newBookingFixture();
        jdbc.execute("ALTER TABLE trade_fixture.rsv_booking ADD ended_at TIMESTAMP");
        for (String field : List.of("segment_no VARCHAR", "logical_demand_no VARCHAR", "previous_segment_no VARCHAR", "personnel_no VARCHAR",
                "source_group_ref VARCHAR", "role_slot VARCHAR", "qualification_json VARCHAR",
                "expected_end_at TIMESTAMP", "version BIGINT DEFAULT 0")) {
            jdbc.execute("ALTER TABLE trade_fixture.rsv_booking_segment ADD " + field);
        }
        var writer = newBookingWriter(true);
        var reserve = newCommand("RESERVE", "APT", "r1", 0, 1, null);
        var held = writer.execute(reserve, null, permission(reserve));
        var json = JsonMapper.builder().build();
        String holdNo = json.readTree(held.resultPayload()).path("holdNo").asString();
        var confirm = newCommand("CONFIRM", "APT", "c1", 1, 2, new Target(holdNo, 1, 1));
        var confirmed = writer.execute(confirm, held, permission(confirm));
        var start = newCommand("START", "APT", "s1", 2, 3, new Target(holdNo, 2, 1));
        var started = writer.execute(start, confirmed, permission(start));
        assertEquals("SUCCEEDED", started.status());
        assertEquals("IN_USE", jdbc.queryForObject("SELECT status FROM trade_fixture.rsv_booking", String.class));
        assertEquals("CONSUMED", jdbc.queryForObject("SELECT status FROM trade_fixture.rsv_booking_unit", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT confirmed_qty FROM trade_fixture.rsv_resource_bucket", Integer.class));
        var finish = newCommand("END", "APT", "e1", 3, 4, new Target(holdNo, 3, 1));
        var ended = writer.execute(finish, started, permission(finish));
        assertEquals("SUCCEEDED", ended.status());
        assertEquals(started, writer.execute(start, confirmed, null));
        assertEquals(ended, writer.execute(finish, started, null));
        assertEquals("FINISHED", jdbc.queryForObject("SELECT status FROM trade_fixture.rsv_booking", String.class));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM trade_fixture.rsv_booking_segment WHERE actual_end_at IS NOT NULL
                """, Integer.class));
    }

    @Test
    @EnabledIfSystemProperty(named = "resource-booking.test.admin-url", matches = "jdbc:mysql://127\\.0\\.0\\.1:.*")
    void commitsOrRollsBackActualEffectsAndTheirReceiptsAcrossTheNativeSchemas() throws Exception {
        String url = System.getProperty("resource-booking.test.admin-url");
        var admin = new JdbcTemplate(new DriverManagerDataSource(url, "root", ""));
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String platform = "rsv_platform_" + suffix;
        String trade = "rsv_trade_" + suffix;
        admin.execute("CREATE DATABASE " + platform);
        try {
            admin.execute("CREATE DATABASE " + trade);
            try {
                nativeActualLifecycle(url, platform, trade);
            } finally {
                admin.execute("DROP DATABASE " + trade);
            }
        } finally {
            admin.execute("DROP DATABASE " + platform);
        }
    }

    private void nativeActualLifecycle(String url, String platform, String trade) throws Exception {
        source = new DriverManagerDataSource(url.replace("/mysql?", "/" + platform + "?"), "root", "");
        jdbc = new JdbcTemplate(source);
        var tradeDdl = new ClassPathResource("db/n_trade/V1__trade_design.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        for (String table : List.of("rsv_resource", "rsv_resource_bucket", "rsv_booking",
                "rsv_booking_unit", "rsv_booking_segment")) {
            var statement = Pattern.compile("(?ms)^CREATE TABLE `" + table + "` \\(.*?^\\) ENGINE=[^\\n]*;")
                    .matcher(tradeDdl);
            assertTrue(statement.find(), table);
            jdbc.execute(statement.group().replace("CREATE TABLE `", "CREATE TABLE " + trade + ".`"));
        }
        var platformDdl = new ClassPathResource("platform-write-fixture.sql").getContentAsString(StandardCharsets.UTF_8);
        jdbc.execute(platformDdl.substring(0, platformDdl.indexOf(';')));
        jdbc.execute("ALTER TABLE sys_idempotent ADD COLUMN request_hash VARCHAR(64)");
        configureReceipts();
        jdbc.execute("INSERT INTO " + trade + ".rsv_resource "
                + "(tenant_no,entity_no,store_no,resource_no,resource_type,name,capacity,status) "
                + "VALUES ('MAIN','ENTITY','STORE','ROOM','ROOM','QA room',1,'ACTIVE')");
        var writer = newBookingWriter(true, trade);
        var reserve = newCommand("RESERVE", "APT", "r1", 0, 1, null);
        var held = writer.execute(reserve, null, permission(reserve));
        String hold = JsonMapper.builder().build().readTree(held.resultPayload()).path("holdNo").asString();
        var confirm = newCommand("CONFIRM", "APT", "c1", 1, 2, new Target(hold, 1, 1));
        var confirmed = writer.execute(confirm, held, permission(confirm));
        verifyStartAfterLockWait(trade, hold, confirmed);
        var start = newCommand("START", "APT", "s1", 2, 3, new Target(hold, 2, 1));
        jdbc.execute("CREATE TRIGGER " + trade + ".reject_segment BEFORE INSERT ON " + trade
                + ".rsv_booking_segment FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture rollback'");
        assertThrows(RuntimeException.class, () -> writer.execute(start, confirmed, permission(start)));
        assertTrue(receipts.find(start).isEmpty());
        assertEquals(1, jdbc.queryForObject("SELECT confirmed_qty FROM " + trade + ".rsv_resource_bucket", Integer.class));
        assertEquals("CONFIRMED", jdbc.queryForObject("SELECT status FROM " + trade + ".rsv_booking_unit", String.class));
        jdbc.execute("DROP TRIGGER " + trade + ".reject_segment");
        var started = writer.execute(start, confirmed, permission(start));
        assertEquals("SUCCEEDED", started.status());
        assertEquals(0, jdbc.queryForObject("SELECT confirmed_qty FROM " + trade + ".rsv_resource_bucket", Integer.class));
        jdbc.update("INSERT INTO " + trade + ".rsv_resource "
                + "(tenant_no,entity_no,store_no,resource_no,resource_type,name,capacity,status) "
                + "VALUES ('MAIN','ENTITY','STORE','ROOM2','ROOM','Successor room',1,'ACTIVE')");
        jdbc.update("UPDATE " + trade + ".rsv_booking_segment SET actual_end_at=actual_start_at");
        jdbc.update("""
                INSERT INTO %1$s.rsv_booking_segment (tenant_no,entity_no,occupation_no,segment_no,logical_demand_no,
                    previous_segment_no,resource_no,source_group_ref,role_slot,qty,qualification_json,
                    actual_start_at,expected_end_at)
                SELECT tenant_no,entity_no,occupation_no,'SUCCESSOR',logical_demand_no,segment_no,'ROOM2',
                    source_group_ref,role_slot,qty,qualification_json,actual_end_at,expected_end_at
                FROM %1$s.rsv_booking_segment WHERE occupation_no=?
                """.formatted(trade), hold);
        var end = newCommand("END", "APT", "e1", 3, 4, new Target(hold, 3, 1));
        var finished = writer.execute(end, started, permission(end));
        assertEquals("SUCCEEDED", finished.status());
        assertEquals(started, writer.execute(start, confirmed, null));
        assertEquals(finished, writer.execute(end, started, null));
        assertEquals("FINISHED", jdbc.queryForObject("SELECT status FROM " + trade + ".rsv_booking", String.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM " + trade
                + ".rsv_booking_segment WHERE actual_end_at IS NOT NULL", Integer.class));
    }

    private void verifyStartAfterLockWait(String trade, String hold, Receipt confirmed) throws Exception {
        var time = new AtomicReference<>(Instant.parse("2026-12-01T02:00:00Z"));
        var clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(ignored -> time.get());
        var writer = newBookingWriter(true, trade, clock);
        var start = newCommand("START", "APT", "lock-wait", 2, 3, new Target(hold, 2, 1));
        var permit = new Decision(start.binding(), State.AUTHORIZED, "D", "F", 1L,
                Instant.parse("2026-12-01T01:59:30Z"), Instant.parse("2026-12-01T02:10:00Z"), null);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Future<Receipt> pending;
            try (var lock = source.getConnection()) {
                lock.setAutoCommit(false);
                try (var statement = lock.createStatement()) {
                    statement.executeQuery("SELECT hold_no FROM " + trade + ".rsv_booking FOR UPDATE").close();
                }
                pending = pool.submit(() -> writer.execute(start, confirmed, permit));
                try {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    boolean waiting = false;
                    while (System.nanoTime() < deadline && !pending.isDone()) {
                        int waiters = jdbc.queryForObject("""
                                SELECT COUNT(*) FROM information_schema.INNODB_TRX
                                WHERE TRX_STATE='LOCK WAIT' AND TRX_QUERY LIKE ?
                                """, Integer.class, "%SELECT hold_no FROM%" + trade + "%rsv_booking%");
                        if (waiters == 1) {
                            waiting = true;
                            break;
                        }
                        Thread.sleep(100);
                    }
                    assertTrue(waiting, "start must wait for the actual booking root lock");
                    time.set(Instant.parse("2026-12-01T02:05:00Z"));
                } finally {
                    lock.rollback();
                }
            }
            assertEquals("ACTUAL_OUTSIDE_BOOKING", pending.get(5, TimeUnit.SECONDS).rejectionCode());
        }
        assertEquals("CONFIRMED", jdbc.queryForObject("SELECT status FROM " + trade + ".rsv_booking", String.class));
    }

    @Test
    void concurrentReservationsCannotBothUseTheLastCanonicalBucket() throws Exception {
        newBookingFixture();
        var writer = newBookingWriter(true);
        var left = newCommand("RESERVE", "APT1", "r1", 0, 1, null);
        var right = newCommand("RESERVE", "APT2", "r2", 0, 1, null);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> {
                await(start);
                return writer.execute(left, null, permission(left));
            });
            var second = pool.submit(() -> {
                await(start);
                return writer.execute(right, null, permission(right));
            });
            start.countDown();
            var states = List.of(first.get(5, TimeUnit.SECONDS).status(), second.get(5, TimeUnit.SECONDS).status());
            assertTrue(states.containsAll(List.of("SUCCEEDED", "REJECTED")), states.toString());
        }
        assertEquals(1, bookings());
    }

    @Test
    void oneSourceCannotReserveTwoDifferentAvailableRooms() {
        newBookingFixture();
        jdbc.execute("INSERT INTO trade_fixture.rsv_resource VALUES "
                + "('MAIN','ENTITY','STORE','ROOM2','ROOM',NULL,'Second Room',1,'ACTIVE',NULL,0)");
        var writer = newBookingWriter(true);
        var original = newCommand("RESERVE", "APT", "first", 0, 1, null);
        assertEquals("SUCCEEDED", writer.execute(original, null, permission(original)).status());
        var second = acceptance.accept(new Accept(new Scope("MAIN", "ENTITY", "STORE"), "RESERVE", "second",
                "APPOINTMENT", "APT", 0, 1, null, PLAN.replace("\"ROOM\"", "\"ROOM2\"")));
        assertEquals("CURRENT_HOLD_EXISTS", writer.execute(second, null, permission(second)).rejectionCode());
        assertEquals(1, bookings());
    }

    @Test
    void canonicalStaffReservationRequiresAnEffectiveVerifiedQualification() {
        newBookingFixture();
        jdbc.update("UPDATE trade_fixture.rsv_resource SET resource_type='STAFF',store_no=NULL,personnel_no='P'");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_personnel_skill (tenant_no VARCHAR, entity_no VARCHAR,
                    personnel_no VARCHAR, store_no VARCHAR, goods_no VARCHAR, sku_no VARCHAR, status VARCHAR,
                    valid_from TIMESTAMP, valid_to TIMESTAMP, deleted INT)
                """);
        jdbc.execute("INSERT INTO trade_fixture.rsv_personnel_skill VALUES "
                + "('MAIN','ENTITY','P','STORE','G','SKU','REVOKED','2026-11-01',NULL,0)");
        var plan = PLAN.replace("\"qualifications\":[]", """
                "qualifications":[{"resourceNo":"ROOM","sourceLineRef":"LINE","goodsNo":"G","skuNo":"SKU",
                "required":true}]
                """.strip());
        var writer = newBookingWriter(true);
        var scope = new Scope("MAIN", "ENTITY", "STORE");
        var rejected = acceptance.accept(new Accept(scope, "RESERVE", "revoked", "APPOINTMENT", "APT",
                0, 1, null, plan));
        assertEquals("RESOURCE_UNAVAILABLE", writer.execute(rejected, null, permission(rejected)).rejectionCode());
        assertEquals(0, bookings());
        jdbc.update("UPDATE trade_fixture.rsv_personnel_skill SET status='VERIFIED'");
        var eligible = acceptance.accept(new Accept(scope, "RESERVE", "verified", "APPOINTMENT", "APT",
                0, 1, null, plan));
        assertEquals("SUCCEEDED", writer.execute(eligible, null, permission(eligible)).status());
    }

    @Test
    void unstaffedScheduleDoesNotWriteAnyReservationRows() {
        newBookingFixture();
        var command = newCommand("RESERVE", "APT", "no-window", 0, 1, null);
        assertEquals("RESOURCE_UNAVAILABLE",
                newBookingWriter(false).execute(command, null, permission(command)).rejectionCode());
        assertEquals(0, bookings());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM trade_fixture.rsv_booking_unit", Integer.class));
    }

    private Receipt newCommand(String action, String appointmentNo, String key, long ownerVersion,
            long sourceVersion, Target target) {
        return acceptance.accept(new Accept(new Scope("MAIN", "ENTITY", "STORE"), action, key, "APPOINTMENT",
                appointmentNo, ownerVersion, sourceVersion, target, PLAN));
    }

    private RsvCreateOrConfirm newBookingWriter(boolean open) {
        return newBookingWriter(open, "trade_fixture");
    }

    private RsvCreateOrConfirm newBookingWriter(boolean open, String schema) {
        return newBookingWriter(open, schema, Clock.fixed(Instant.parse("2026-12-01T02:00:00Z"), ZoneOffset.UTC));
    }

    private RsvCreateOrConfirm newBookingWriter(boolean open, String schema, Clock clock) {
        var json = JsonMapper.builder().build();
        ScheduleWindowsPort schedules = q -> open ? q.resourceNos().stream().map(resource ->
                new ScheduleWindowsPort.Window(resource, "STORE", "ACTIVE_ASSIGNMENT", q.startAt(), q.endAt(), List.of("weekly")))
                .toList() : List.of();
        var lookup = new RsvHoldLookup(source, receipts, json, schema);
        var releases = new RsvHoldRelease(source, receipts, lookup, json, clock, schema);
        return new RsvCreateOrConfirm(source, receipts, lookup, releases, schedules, json, clock, schema);
    }

    private void newBookingFixture() {
        jdbc.execute("ALTER TABLE trade_fixture.rsv_booking ADD expires_at TIMESTAMP");
        jdbc.execute("ALTER TABLE trade_fixture.rsv_booking ADD replaces_hold_no VARCHAR");
        jdbc.execute("ALTER TABLE trade_fixture.rsv_booking ADD expiration_policy VARCHAR");
        jdbc.execute("ALTER TABLE trade_fixture.rsv_booking ADD UNIQUE (tenant_no,entity_no,hold_no)");
        jdbc.execute("ALTER TABLE trade_fixture.rsv_booking ADD current_key VARCHAR GENERATED ALWAYS AS "
                + "(CASE WHEN is_current=1 THEN source_no ELSE NULL END)");
        jdbc.execute("ALTER TABLE trade_fixture.rsv_booking ADD UNIQUE(entity_no,store_no,source_type,current_key)");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource (tenant_no VARCHAR, entity_no VARCHAR, store_no VARCHAR,
                    resource_no VARCHAR, resource_type VARCHAR, personnel_no VARCHAR, name VARCHAR, capacity INT,
                    status VARCHAR, open_occupation_no VARCHAR, deleted INT)
                """);
        jdbc.execute("INSERT INTO trade_fixture.rsv_resource VALUES "
                + "('MAIN','ENTITY','STORE','ROOM','ROOM',NULL,'Test Room',1,'ACTIVE',NULL,0)");
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource_bucket (tenant_no VARCHAR, entity_no VARCHAR,
                    store_no VARCHAR, resource_no VARCHAR, bucket_no VARCHAR, start_at TIMESTAMP, end_at TIMESTAMP,
                    capacity INT, held_qty INT DEFAULT 0, confirmed_qty INT DEFAULT 0, occupied_qty INT DEFAULT 0,
                    cleaning_qty INT DEFAULT 0, status VARCHAR, unit VARCHAR, version BIGINT DEFAULT 0,
                    deleted INT DEFAULT 0, UNIQUE(tenant_no,entity_no,resource_no,start_at))
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_booking_unit (tenant_no VARCHAR, entity_no VARCHAR, store_no VARCHAR,
                    resource_no VARCHAR, bucket_no VARCHAR, hold_no VARCHAR, unit_no VARCHAR, start_at TIMESTAMP,
                    end_at TIMESTAMP, qty INT, status VARCHAR, source_line_ref VARCHAR, released_at TIMESTAMP,
                    consumed_at TIMESTAMP, version BIGINT DEFAULT 0, deleted INT DEFAULT 0)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_booking_segment (tenant_no VARCHAR, entity_no VARCHAR, resource_no VARCHAR,
                    occupation_no VARCHAR, actual_start_at TIMESTAMP, actual_end_at TIMESTAMP, cleaning_from TIMESTAMP,
                    cleaning_completed_at TIMESTAMP, qty INT, deleted INT)
                """);
    }

    @Test
    void releaseWritesCanonicalHoldUnitsBucketsAndReplaysTheSameOutcome() {
        var prior = receipts.complete(ORIGINAL, this::reserve);
        releaseFixture(2);
        var command = releaseCommand();
        var writer = releaseWriter();

        var terminal = writer.execute(command, prior, permission(command));
        assertEquals("SUCCEEDED", terminal.status());
        assertEquals("RELEASED", new RsvHoldLookup(source, receipts, JsonMapper.builder().build(),
                "trade_fixture").find(terminal, "HOLD").status());
        assertEquals(1, jdbc.queryForObject("SELECT held_qty FROM trade_fixture.rsv_resource_bucket", Integer.class));
        assertEquals("RELEASED", jdbc.queryForObject("SELECT status FROM trade_fixture.rsv_booking_unit "
                + "WHERE hold_no='HOLD'", String.class));
        assertEquals(terminal, writer.execute(command, prior, permission(command)));
        assertEquals(1, jdbc.queryForObject("SELECT held_qty FROM trade_fixture.rsv_resource_bucket", Integer.class));
    }

    @Test
    void releaseWithBrokenBucketEvidenceRollsBackAndKeepsTheOriginalHold() {
        var prior = receipts.complete(ORIGINAL, this::reserve);
        releaseFixture(1);
        var command = releaseCommand();

        assertThrows(BizException.class, () -> releaseWriter().execute(command, prior, permission(command)));
        assertTrue(receipts.find(command).isEmpty());
        assertEquals("HELD", jdbc.queryForObject("SELECT status FROM trade_fixture.rsv_booking WHERE hold_no='HOLD'",
                String.class));
        assertEquals(1, jdbc.queryForObject("SELECT held_qty FROM trade_fixture.rsv_resource_bucket", Integer.class));
    }

    @Test
    void releaseRollsBackIfSourcePermissionExpiresBeforeTheCommit() {
        var prior = receipts.complete(ORIGINAL, this::reserve);
        releaseFixture(2);
        var command = releaseCommand();
        var now = Instant.parse("2026-12-01T02:00:00Z");
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(now, now, now.plusSeconds(30));
        var json = JsonMapper.builder().build();
        var writer = new RsvHoldRelease(source, receipts, new RsvHoldLookup(source, receipts, json, "trade_fixture"),
                json, clock, "trade_fixture");

        assertThrows(BizException.class, () -> writer.execute(command, prior, permission(command)));
        assertTrue(receipts.find(command).isEmpty());
        assertEquals(2, jdbc.queryForObject("SELECT held_qty FROM trade_fixture.rsv_resource_bucket", Integer.class));
        assertEquals("HELD", jdbc.queryForObject("SELECT status FROM trade_fixture.rsv_booking WHERE hold_no='HOLD'",
                String.class));
    }

    private RsvHoldRelease releaseWriter() {
        var json = JsonMapper.builder().build();
        return new RsvHoldRelease(source, receipts, new RsvHoldLookup(source, receipts, json, "trade_fixture"), json,
                Clock.fixed(Instant.parse("2026-12-01T02:00:00Z"), ZoneOffset.UTC), "trade_fixture");
    }

    private static Receipt releaseCommand() {
        var release = new Binding("MAIN", "ENTITY", "STORE", "RELEASE", "APPOINTMENT", "APT", 2, "RELEASE",
                "c".repeat(64), BINDING.planHash());
        return new Receipt(release, "OWNER", "ACCEPTED", 1, 1, new Target("HOLD", 1, 1), PLAN, null, null);
    }

    private static Decision permission(Receipt command) {
        return new Decision(command.binding(), State.AUTHORIZED, "DECISION", "APT", 2L,
                Instant.parse("2026-12-01T01:59:30Z"), Instant.parse("2026-12-01T02:00:30Z"), null);
    }

    private void releaseFixture(int held) {
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource (tenant_no VARCHAR, entity_no VARCHAR,
                    store_no VARCHAR, resource_no VARCHAR, resource_type VARCHAR, deleted INT)
                """);
        jdbc.execute("INSERT INTO trade_fixture.rsv_resource VALUES ('MAIN','ENTITY',NULL,'ROOM','STAFF',0)");
        jdbc.execute("INSERT INTO trade_fixture.rsv_booking VALUES ('MAIN','ENTITY','OTHER','APPOINTMENT','OTHER_APT',"
                + "'OTHER','HELD',1,1,0,NULL,NULL,NULL,NULL)");

        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_booking_unit (
                    tenant_no VARCHAR, entity_no VARCHAR, store_no VARCHAR, hold_no VARCHAR, resource_no VARCHAR,
                    bucket_no VARCHAR, qty INT, status VARCHAR, released_at TIMESTAMP, consumed_at TIMESTAMP,
                    version BIGINT, deleted INT)
                """);
        jdbc.execute("""
                INSERT INTO trade_fixture.rsv_booking_unit VALUES
                    ('MAIN','ENTITY','STORE','HOLD','ROOM','BUCKET',1,'HELD',NULL,NULL,0,0),
                    ('MAIN','ENTITY','OTHER','OTHER','ROOM','BUCKET',1,'HELD',NULL,NULL,0,0)
                """);
        jdbc.execute("""
                CREATE TABLE trade_fixture.rsv_resource_bucket (tenant_no VARCHAR, entity_no VARCHAR,
                    resource_no VARCHAR, bucket_no VARCHAR, held_qty INT, confirmed_qty INT, version BIGINT, deleted INT)
                """);
        jdbc.update("INSERT INTO trade_fixture.rsv_resource_bucket VALUES ('MAIN','ENTITY','ROOM','BUCKET',?,0,0,0)",
                held);
    }

    @Test
    void terminalRejectionKeepsTheReceiptAndRollsBackAttemptedEffects() {
        var rejected = receipts.complete(ORIGINAL, () -> {
            reserve();
            return new Receipt(BINDING, "OWNER", "REJECTED", 2, 0, null, PLAN,
                    "{\"code\":\"CAPACITY_UNAVAILABLE\"}", "CAPACITY_UNAVAILABLE");
        });
        assertEquals("REJECTED", rejected.status());
        assertEquals(0, bookings());
        assertEquals(rejected, receipts.complete(ORIGINAL, () -> fail("must replay the original rejection")));
    }

    @Test
    void rollBackBothEffectsWhenExecutionFails() {
        assertThrows(IllegalStateException.class, () -> receipts.complete(ORIGINAL, () -> {
            reserve();
            throw new IllegalStateException("before terminal receipt");
        }));
        assertTrue(receipts.find(ORIGINAL).isEmpty());
        assertEquals(0, bookings());
        assertEquals("SUCCEEDED", receipts.complete(ORIGINAL, this::reserve).status());
    }

    @Test
    void rollBackEffectsWhenTheReceiptWriteFails() {
        jdbc.execute("ALTER TABLE sys_idempotent ADD CHECK (result_json IS NULL)");
        assertThrows(RuntimeException.class, () -> receipts.complete(ORIGINAL, this::reserve));
        assertTrue(receipts.find(ORIGINAL).isEmpty());
        assertEquals(0, bookings());
    }

    @Test
    void rollBackEffectsIfTheUnifiedStoreDoesNotPersistTheReceipt() {
        var incomplete = new RequestIdempotencyPort() {
            @Override
            public <T> T execute(String key, String endpoint, String owner, Class<T> type, Supplier<T> apply) {
                return apply.get();
            }

            @Override
            public <T> T execute(String key, String endpoint, String owner, String hash,
                    Class<T> type, Supplier<T> apply) {
                return apply.get();
            }

            @Override
            public <T> Optional<T> findCompleted(String key, String endpoint, String owner,
                    String hash, Class<T> type) {
                return Optional.empty();
            }
        };
        var completion = new RsvCommandCompletion(source, new DataSourceTransactionManager(source), incomplete);
        assertThrows(IllegalStateException.class, () -> completion.complete(ORIGINAL, this::reserve));
        assertEquals(0, bookings());
    }

    @Test
    void rejectATerminalReceiptForADifferentOriginalBinding() {
        assertThrows(IllegalArgumentException.class, () -> receipts.complete(ORIGINAL, () -> {
            var result = reserve();
            return new Receipt(binding("b".repeat(64)), result.ownerNo(), result.status(), result.revision(),
                    result.expectedOwnerVersion(), result.target(), result.frozenPayload(), result.resultPayload(), null);
        }));
        assertTrue(receipts.find(ORIGINAL).isEmpty());
        assertEquals(0, bookings());
    }

    @Test
    void concurrentRetryDoesNotExecuteOriginalCommandAgain() throws Exception {
        var started = new CountDownLatch(1);
        var secondEntered = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var winner = pool.submit(() -> receipts.complete(ORIGINAL, () -> {
                started.countDown();
                await(secondEntered);
                return reserve();
            }));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            var retry = pool.submit(() -> {
                secondEntered.countDown();
                return receipts.complete(ORIGINAL, () -> fail("only the original applies effects"));
            });
            assertEquals(winner.get(5, TimeUnit.SECONDS), retry.get(5, TimeUnit.SECONDS));
        }
        assertEquals(1, bookings());
    }

    private Receipt reserve() {
        jdbc.update("INSERT INTO trade_fixture.rsv_booking VALUES ('MAIN','ENTITY','STORE','APPOINTMENT','APT',"
                + "'HOLD','HELD',1,1,0,NULL,NULL,NULL,NULL)");
        return new Receipt(BINDING, "OWNER", "SUCCEEDED", 2, 0, null, PLAN, """
                {"holdNo":"HOLD","status":"HELD","holdVersion":1,"leaseRevision":1,"ownerRevision":1}
                """, null);
    }

    private int bookings() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM trade_fixture.rsv_booking", Integer.class);
    }

    private static Receipt original(Binding binding) {
        return new Receipt(binding, "OWNER", "ACCEPTED", 1, 0, null, PLAN, null, null);
    }

    private static Binding binding(String hash) {
        return new Binding("MAIN", "ENTITY", "STORE", "COMMAND", "APPOINTMENT", "APT", 1, "RESERVE",
                hash, ResourcePlanContract.hash(PLAN));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }
}
