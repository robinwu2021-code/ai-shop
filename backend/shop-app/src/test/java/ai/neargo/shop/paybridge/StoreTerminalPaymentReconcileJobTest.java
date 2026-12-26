package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.job.RecoveryBatch.Tally;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 补偿任务的装配与调度（P3 刷卡任务书 S-3）：只看自己的开关、不看 {@code shop.job.enabled}；每轮进同名分布式锁、
 * 每批按 {@code limit}（默认 200）。回查后的业务结果（已付入账、CLOSING 收尾、批量上限）在
 * {@code StoreOrderMysqlTest#terminalReconcile*} 里对真库验。
 */
class StoreTerminalPaymentReconcileJobTest {

    static final class Recording implements StoreTerminalPaymentResultPort {
        final List<Integer> limits = new ArrayList<>();

        @Override
        public Outcome apply(String attemptNo, String eventId, PaidFacts pushed) {
            return Outcome.IGNORED;
        }

        @Override
        public Outcome refunded(String attemptNo, String eventId, RefundFacts facts) {
            return Outcome.IGNORED;
        }

        @Override
        public Tally reconcile(int limit) {
            limits.add(limit);
            return new Tally(3, 1, 0);
        }
    }

    final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(Recording.class, Recording::new)
            .withUserConfiguration(StoreTerminalPaymentReconcileJob.class);

    @Test
    void assembledWithoutTheJobEngineAndOffOnlyByItsOwnSwitch() {
        context.withPropertyValues("shop.job.enabled=false")
                .run(ctx -> assertThat(ctx).hasSingleBean(StoreTerminalPaymentReconcileJob.class));
        context.run(ctx -> assertThat(ctx).hasSingleBean(StoreTerminalPaymentReconcileJob.class));
        context.withPropertyValues("shop.store-terminal-payment.reconcile.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(StoreTerminalPaymentReconcileJob.class));
        context.run(ctx -> {
            ctx.getBean(StoreTerminalPaymentReconcileJob.class).tick();
            assertThat(ctx.getBean(Recording.class).limits).containsExactly(200);
        });
    }

    @Test
    void localWorkerOffLeavesOnlyTheJobEngineTrigger() {
        var port = new Recording();
        var job = new StoreTerminalPaymentReconcileJob(port, (LockingTaskExecutor) null, 50, 30, false);
        job.start();
        try {
            assertThat(ReflectionTestUtils.getField(job, "timer")).isNull();
            assertThat(job.run(null).status()).isEqualTo(JobStatus.SUCCESS);
            assertThat(port.limits).containsExactly(50);
        } finally {
            job.stop();
        }
    }

    @Test
    void eachTickRunsUnderTheSameLockAsTheJobEngine() {
        var port = new Recording();
        var held = new ArrayList<String>();
        var free = new boolean[] {true};
        LockProvider provider = (LockConfiguration c) -> {
            held.add(c.getName());
            if (!free[0]) return Optional.empty();
            return Optional.of((SimpleLock) () -> { });
        };
        var job = new StoreTerminalPaymentReconcileJob(port, new DefaultLockingTaskExecutor(provider), 50, 30,
                true);

        assertThat(job.tick()).isEqualTo(3);
        free[0] = false;
        assertThat(job.tick()).as("另一实例 / 独立调度器正持锁：本轮跳过").isEqualTo(-1);
        assertThat(held).containsExactly(StoreTerminalPaymentReconcileJob.NAME, StoreTerminalPaymentReconcileJob.NAME);
        assertThat(job.name()).isEqualTo(StoreTerminalPaymentReconcileJob.NAME);
        assertThat(port.limits).containsExactly(50);
    }
}
