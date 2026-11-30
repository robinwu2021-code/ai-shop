package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Binding;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class RsvCommandCompletionTest {
    private static final String PLAN = """
            {"schemaVersion":1,"demands":[{"resourceNo":"ROOM","sourceLineRef":"LINE","quantity":1,
            "intervals":[{"startAt":"2026-12-01T02:00:00Z","endAt":"2026-12-01T02:05:00Z"}]}],"qualifications":[]}
            """;
    private static final Binding BINDING = binding("a".repeat(64));
    private static final Receipt ORIGINAL = original(BINDING);

    private JdbcTemplate jdbc;
    private RsvCommandCompletion receipts;
    private DriverManagerDataSource source;

    @BeforeEach
    void schema() throws Exception {
        source = new DriverManagerDataSource("jdbc:h2:mem:rsv_command_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA trade_fixture");
        jdbc.execute("CREATE TABLE trade_fixture.rsv_booking (hold_no VARCHAR(32), status VARCHAR(10))");
        jdbc.execute("""
                CREATE TABLE sys_idempotent (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY, idem_key VARCHAR(128), endpoint VARCHAR(128),
                    user_no VARCHAR(64), result_json TEXT, created_at TIMESTAMP, expire_at TIMESTAMP,
                    request_hash VARCHAR(64), UNIQUE(idem_key, endpoint)
                )
                """);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(SysIdempotentMapper.class);
        var sessions = new MybatisSqlSessionFactoryBean();
        sessions.setDataSource(source);
        sessions.setConfiguration(config);
        var mapper = new SqlSessionTemplate(sessions.getObject()).getMapper(SysIdempotentMapper.class);
        receipts = new RsvCommandCompletion(source, new DataSourceTransactionManager(source),
                new RequestIdempotencyPortImpl(mapper, JsonMapper.builder().build()));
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
        jdbc.update("INSERT INTO trade_fixture.rsv_booking VALUES ('HOLD','HELD')");
        return new Receipt(BINDING, "OWNER", "SUCCEEDED", 2, 0, null, PLAN, "{\"holdNo\":\"HOLD\"}", null);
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
