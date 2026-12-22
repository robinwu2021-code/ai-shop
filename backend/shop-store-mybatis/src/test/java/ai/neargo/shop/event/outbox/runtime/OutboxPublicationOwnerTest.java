package ai.neargo.shop.event.outbox.runtime;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.RetryPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 业务表在另一个库（物流在服务库）时，它的事务也能作废旧投递，且与业务同提交、同回滚。 */
class OutboxPublicationOwnerTest {
    private final Instant now = Instant.parse("2026-12-22T00:00:00Z");
    private JdbcTemplate jdbc;
    private TransactionTemplate platformTx;
    private TransactionTemplate ownerTx;
    private TransactionTemplate strangerTx;
    private JdbcOutboxStore store;

    @BeforeEach
    void setup() {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        var platform = new DriverManagerDataSource(url, "sa", "");
        var owner = new DriverManagerDataSource(url, "sa", "");
        jdbc = new JdbcTemplate(platform);
        jdbc.execute("CREATE TABLE sys_outbox (id BIGINT AUTO_INCREMENT PRIMARY KEY,event_no VARCHAR(64) UNIQUE,"
                + "aggregate_type VARCHAR(32),aggregate_id VARCHAR(64),event_type VARCHAR(64),payload TEXT,"
                + "status VARCHAR(16),retry_count INT DEFAULT 0,next_retry_at TIMESTAMP,last_error VARCHAR(512),"
                + "created_at TIMESTAMP,sent_at TIMESTAMP)");
        new ResourceDatabasePopulator(new FileSystemResource(
                "../shop-app/src/main/resources/db/migration/V471__outbox_delivery.sql")).execute(platform);
        platformTx = tx(platform);
        ownerTx = tx(owner);
        strangerTx = tx(new DriverManagerDataSource(url, "sa", ""));
        store = new JdbcOutboxStore(JdbcOutboxStore.Source.PLATFORM, platform, platformTx.getTransactionManager(),
                new ObjectMapper(), "", List.of(owner));
        platformTx.executeWithoutResult(s -> store.append(new OutboxEnvelope("OLD", "PLATFORM", "OLD", "WAYBILL", "SH1",
                "LGS_WX_FOLLOW_REQUESTED", 1, "WAYBILL:SH1", 0, "{}", now), Map.of("a", true), false));
        var claim = store.tryClaim(store.findDue(now, 1).getFirst(), "w", now, Duration.ofSeconds(120)).orElseThrow();
        store.complete(claim, DeliveryResult.failed("REJECTED", "no"), now, RetryPolicy.defaults());
    }

    @Test
    void ownerTransactionSupersedesAtomically() {
        ownerTx.executeWithoutResult(s -> {
            supersede();
            s.setRollbackOnly();
        });
        assertThat(store.counts()).containsEntry("FAILED", 1L);

        ownerTx.executeWithoutResult(s -> supersede());
        assertThat(store.counts()).containsEntry("SKIPPED", 1L).doesNotContainKey("FAILED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_outbox_operation", Long.class)).isEqualTo(1);
    }

    @Test
    void unregisteredTransactionIsStillRejected() {
        assertThatThrownBy(() -> strangerTx.executeWithoutResult(s -> supersede()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("requires source transaction");
        assertThat(store.counts()).containsEntry("FAILED", 1L);
    }

    private void supersede() {
        store.supersedeFailed("WAYBILL", "SH1", Set.of("a"), "OPS1", "WAYBILL_REPLACED", now);
    }

    private static TransactionTemplate tx(DriverManagerDataSource source) {
        var manager = new DataSourceTransactionManager(source);
        OutboxTransactions.register(manager);
        return new TransactionTemplate(manager);
    }
}
