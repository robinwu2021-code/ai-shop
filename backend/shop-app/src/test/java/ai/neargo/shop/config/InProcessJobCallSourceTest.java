package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.job.api.JobStatus;
import ai.neargo.job.api.TriggerType;
import ai.neargo.job.engine.InvokeOutcome;
import ai.neargo.job.engine.JobInvoker;
import ai.neargo.shop.job.JobHandlerRegistry;
import ai.neargo.shop.spi.pay.CallSource;
import ai.neargo.shop.spi.pay.CallSources;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 业务实例内调度：任务里调支付，来源记成这个任务（开发计划 M2.1；M2.7 按来源端 JOB 抽样查单靠它）；
 * 上一轮没跑完时不重入。
 */
class InProcessJobCallSourceTest {

    @Test
    @DisplayName("★★★ 任务体里取到的来源：来源端 JOB、上游接口 = handler 名、操作人 SYSTEM；跑完解绑")
    void jobSeesJobOrigin() {
        List<CallSource> seen = new ArrayList<>();
        JobHandler handler = new JobHandler() {
            @Override
            public String name() {
                return "pay-order-compensation";
            }

            @Override
            public JobResult run(JobInvocation invocation) {
                seen.add(CallSources.current());
                return JobResult.ok("ok");
            }
        };

        new InProcessJobConfig().localJobInvoker(new JobHandlerRegistry(List.of(handler), List.of()),
                        new DefaultLockingTaskExecutor(c -> Optional.of((SimpleLock) () -> { })))
                .invoke("LOCAL", "pay-order-compensation", new JobInvocation("run-1", TriggerType.MANUAL, null, Map.of()), 10);

        assertThat(seen).singleElement().satisfies(s -> {
            assertThat(s.originClient()).isEqualTo(CallSources.JOB);
            assertThat(s.originApi()).isEqualTo("pay-order-compensation");
            assertThat(s.operatorNo()).isEqualTo(CallSources.SYSTEM);
        });
        assertThat(CallSources.current().originClient()).isEqualTo(CallSources.UNKNOWN);
    }

    @Test
    @DisplayName("★★★ 上一轮还没跑完又触发：记 SKIPPED，任务体只跑一次；跑完后可以再触发")
    void overlappingTriggerIsSkipped() {
        AtomicBoolean held = new AtomicBoolean();
        LockProvider provider = c -> held.compareAndSet(false, true)
                ? Optional.of((SimpleLock) () -> held.set(false)) : Optional.empty();
        List<InvokeOutcome> nested = new ArrayList<>();
        AtomicReference<JobInvoker> invoker = new AtomicReference<>();
        JobInvocation invocation = new JobInvocation("run-1", TriggerType.MANUAL, null, Map.of());
        JobHandler handler = new JobHandler() {
            @Override
            public String name() {
                return "group-expire";
            }

            @Override
            public JobResult run(JobInvocation in) {
                // 第二次触发放到另一条线程：ShedLock 对同一线程里同名的锁可重入（LockAssert.alreadyLockedBy），
                // 同线程套着调会直接再跑任务体、无限递归；真实的重叠也总是另一条线程或另一个实例
                nested.add(CompletableFuture.supplyAsync(() -> invoker.get().invoke("LOCAL", name(), in, 10)).join());
                return JobResult.ok("ok");
            }
        };
        invoker.set(new InProcessJobConfig().localJobInvoker(
                new JobHandlerRegistry(List.of(handler), List.of()), new DefaultLockingTaskExecutor(provider)));

        InvokeOutcome first = invoker.get().invoke("LOCAL", "group-expire", invocation, 10);

        assertThat(first.status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(nested).singleElement().satisfies(o -> assertThat(o.status()).isEqualTo(JobStatus.SKIPPED));
        assertThat(held).isFalse();
    }
}
