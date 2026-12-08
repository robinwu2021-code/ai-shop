package ai.neargo.shop.invoice.job;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.mock.env.MockEnvironment;

/** TDD-发票中等项 §7 方案 B：发票任务在不开 worker 的部署上自己调度，持同名锁，不重复、不连带别的定时器。 */
class InvoiceLocalWorkerTest {

    @SuppressWarnings("unchecked")
    static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(bean);
        return p;
    }

    final LockingTaskExecutor locks = mock(LockingTaskExecutor.class);
    final InvoiceTransmissionJob transmission = mock(InvoiceTransmissionJob.class);
    final InvoiceRangeWatermarkJob ranges = mock(InvoiceRangeWatermarkJob.class);

    InvoiceLocalWorker worker(MockEnvironment env) {
        when(transmission.name()).thenReturn("invoice-transmission");
        when(ranges.name()).thenReturn("invoice-range-watermark");
        return new InvoiceLocalWorker(provider(transmission), provider(null), provider(ranges), locks, env);
    }

    @Test
    @DisplayName("只调度已打开的任务；cron 与 @Scheduled 读同一个配置、同样的默认值")
    void plansOnlyEnabledJobsWithTheirConfiguredCron() {
        var plans = worker(new MockEnvironment().withProperty("shop.invoice.transmission.cron", "0 * * * * *")).plans();
        assertEquals(List.of("invoice-transmission", "invoice-range-watermark"),
                plans.stream().map(InvoiceLocalWorker.Plan::name).toList(), "期限巡检没开，不调度");
        assertEquals("0 * * * * *", plans.get(0).cron());
        assertEquals("20 5/30 * * * *", plans.get(1).cron());
    }

    @Test
    @DisplayName("每轮经 ShedLock 按任务名加锁再跑；任务体出错不抛出，下一轮照常")
    void runsUnderTheJobsLockAndSurvivesFailures() {
        var plan = worker(new MockEnvironment()).plans().get(0);
        var lock = ArgumentCaptor.forClass(LockConfiguration.class);
        worker(new MockEnvironment()).runLocked(plan);
        verify(locks).executeWithLock(any(Runnable.class), lock.capture());
        assertEquals("invoice-transmission", lock.getValue().getName());
        assertEquals(Duration.ofMinutes(5), lock.getValue().getLockAtMostFor());

        doThrow(new IllegalStateException("db down")).when(locks).executeWithLock(any(Runnable.class), any());
        worker(new MockEnvironment()).runLocked(plan);
    }

    @Test
    @DisplayName("worker 部署不装配：那里 @Scheduled 已在跑")
    void notActiveOnWorkerDeployments() {
        assertArrayEquals(new String[] {"!worker"}, InvoiceLocalWorker.class.getAnnotation(Profile.class).value());
    }
}
