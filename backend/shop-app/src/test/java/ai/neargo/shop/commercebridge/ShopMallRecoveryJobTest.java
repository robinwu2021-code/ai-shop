package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.neargo.commerce.api.fulfillment.MallRecoveryFacade;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.job.JobSupport;

import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** TW P0 S1d：恢复调度按游标分批、跨轮次续扫、拿不到锁就跳过、门面缺席就空转。 */
class ShopMallRecoveryJobTest {
    final DriverManagerDataSource ds = new DriverManagerDataSource("jdbc:h2:mem:mall_recovery_"
            + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
    final List<MallRecoveryFacade.Batch> batches = new ArrayList<>();

    {
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V740__mall_recovery_cursor.sql")).execute(ds);
    }

    @SuppressWarnings("unchecked")
    ShopMallRecoveryJob job(MallRecoveryFacade facade, boolean lockFree) throws Throwable {
        ObjectProvider<MallRecoveryFacade> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(facade);
        LockProvider provider2 = config -> {
            assertEquals(ShopMallRecoveryJob.NAME, config.getName());
            return lockFree ? Optional.<SimpleLock>of(() -> {}) : Optional.empty();
        };
        LockingTaskExecutor locks = new DefaultLockingTaskExecutor(provider2);
        return new ShopMallRecoveryJob(provider, locks, mock(JobSupport.class), ds, 2, 2);
    }

    long cursor() {
        return new JdbcTemplate(ds).queryForObject("SELECT after_order_id FROM mall_recovery_cursor WHERE name='mall-recovery'", Long.class);
    }

    @Test
    void scansInBatchesAndResumesFromTheSavedCursor() throws Throwable {
        MallRecoveryFacade facade = b -> {
            batches.add(b);
            return new MallRecoveryFacade.Result(b.afterOrderId() + 2, 2, 0, false);
        };
        var job = job(facade, true);
        assertEquals("mall-recovery", job.name());
        assertEquals("mall-recovery", job.mallRecoveryDeclaration().handlerName());
        assertEquals(JobStatus.SUCCESS, job.run(null).status());
        assertEquals(List.of(new MallRecoveryFacade.Batch(0, 2), new MallRecoveryFacade.Batch(2, 2)), batches);
        assertEquals(4L, cursor());

        assertEquals(JobStatus.SUCCESS, job.run(null).status());
        assertEquals(new MallRecoveryFacade.Batch(4, 2), batches.get(2), "next round resumes where the last stopped");
        assertEquals(8L, cursor());
    }

    @Test
    void endOfScanRewindsAndFailuresAreReported() throws Throwable {
        var job = job(b -> new MallRecoveryFacade.Result(9, 1, 1, true), true);
        var result = job.run(null);
        assertEquals(JobStatus.FAILED, result.status());
        assertEquals(0L, cursor(), "a finished scan starts over next round");
    }

    @Test
    void anotherInstanceHoldingTheLockOrNoFacadeMeansSkip() throws Throwable {
        MallRecoveryFacade facade = b -> fail("must not run");
        assertEquals(JobStatus.SUCCESS, job(facade, false).run(null).status());
        assertEquals(JobStatus.SUCCESS, job(null, true).run(null).status());
        assertEquals(0, new JdbcTemplate(ds).queryForObject("SELECT COUNT(*) FROM mall_recovery_cursor", Integer.class));
    }
}
