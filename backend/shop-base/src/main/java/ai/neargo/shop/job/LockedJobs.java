package ai.neargo.shop.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.spi.pay.CallSources;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 任务系统触发任务的唯一执行入口：独立调度器走 HTTP、业务实例内调度走进程内，都经过这里拿锁。
 * 任务自己不用加锁；上一轮没跑完时返回 SKIPPED，不碰任务体。
 *
 * <p>锁名就是任务名，与还没去掉的 {@code @SchedulerLock} 同名，两种触发方式抢的是 {@code shedlock} 里同一行。
 * 持锁上限取任务声明里的值。最短持锁给 0：调度方只有一个，给非零会让手动触发在刚跑完时被无谓拒掉。
 */
public final class LockedJobs {

    private static final Logger EXEC = LoggerFactory.getLogger("job.exec");
    private static final Duration DEFAULT_LOCK = Duration.ofMinutes(30);

    private final JobHandlerRegistry handlers;
    private final LockingTaskExecutor locks;

    public LockedJobs(JobHandlerRegistry handlers, LockingTaskExecutor locks) {
        this.handlers = handlers;
        this.locks = locks;
    }

    /** 每轮写一行 {@code job.exec}（TDD-美业准入兼容与监控）：告警按它判断任务慢了、错了、停了、积压了。不写 detail。 */
    public JobResult run(JobHandler handler, JobInvocation in) {
        long start = System.nanoTime();
        JobResult result = null;
        try {
            result = locked(handler, in);
            return result;
        } finally {
            EXEC.info("job n={} st={} ms={}{} run={}", handler.name(),
                    result == null ? JobStatus.FAILED : result.status(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                    result == null || result.backlog() == null ? "" : " left=" + result.backlog(), in.runId());
        }
    }

    private JobResult locked(JobHandler handler, JobInvocation in) {
        String name = handler.name();
        Duration lockAtMost = handlers.declarations().stream()
                .filter(d -> d.handlerName().equals(name))
                .findFirst()
                .map(JobDeclaration::lockAtMostSec)
                .map(Duration::ofSeconds)
                .orElse(DEFAULT_LOCK);
        try {
            // 任务里调支付，来源记成这个任务（CallSources.JOB）
            LockingTaskExecutor.TaskResult<JobResult> res = locks.executeWithLock(
                    (LockingTaskExecutor.TaskWithResult<JobResult>) () ->
                            CallSources.asJob(name, in.runId(), () -> handler.run(in)),
                    new LockConfiguration(Instant.now(), name, lockAtMost, Duration.ZERO));
            return res.wasExecuted() ? res.getResult() : JobResult.skipped();
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
