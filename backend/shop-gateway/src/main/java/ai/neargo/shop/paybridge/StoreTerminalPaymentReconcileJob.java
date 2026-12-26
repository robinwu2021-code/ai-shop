package ai.neargo.shop.paybridge;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.spi.pay.CallSources;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 门店销售单指定终端收款的补偿（TDD-门店销售单指定终端收款 AC9）：推送丢了、建单结果不明、撤回时支付服务不可达，
 * 都靠这里按尝试号回查 near-pay 收尾 —— 已付就入账，已关 / 过期就释放子单。
 *
 * <p><b>单独开关</b> {@code shop.store-terminal-payment.reconcile.enabled}（默认 true），不跟 {@code shop.job.enabled}：
 * 那个开关管的是整个任务引擎（独立调度器的 {@code /internal/job} 入口、进程内调度器都靠它），而 .81 没开它，
 * 补偿就一次都不会跑。所以这里自带单线程定时器（同 {@code StoreSyncPublisher}：ai-shop 的 {@code @Scheduled} 只在
 * worker profile 生效），每轮进分布式锁 {@value #NAME}。任务引擎开着时，独立调度器经 {@link JobHandler} 打进来的那一路
 * 也以 handler 名 = 同一把锁执行（{@code LockedJobs}），两路不会并跑。
 *
 * <p>任务系统上线并启用本任务后，把 {@code shop.store-terminal-payment.reconcile.local-worker} 设为 false，
 * 就只剩任务系统这一条触发路。
 */
@Component
@ConditionalOnProperty(name = "shop.store-terminal-payment.reconcile.enabled", havingValue = "true",
        matchIfMissing = true)
public class StoreTerminalPaymentReconcileJob implements JobHandler {
    static final String NAME = "store-terminal-payment-recon";
    private static final Logger log = LoggerFactory.getLogger(StoreTerminalPaymentReconcileJob.class);

    private final StoreTerminalPaymentResultPort payments;
    private final LockingTaskExecutor locks;
    private final int limit;
    private final long intervalSeconds;
    private final boolean localWorker;
    private ScheduledExecutorService timer;

    @Autowired
    public StoreTerminalPaymentReconcileJob(StoreTerminalPaymentResultPort payments,
            ObjectProvider<LockingTaskExecutor> locks,
            @Value("${shop.store-terminal-payment.reconcile.limit:200}") int limit,
            @Value("${shop.store-terminal-payment.reconcile.interval-seconds:30}") long intervalSeconds,
            @Value("${shop.store-terminal-payment.reconcile.local-worker:true}") boolean localWorker) {
        this(payments, locks.getIfAvailable(), limit, intervalSeconds, localWorker);
    }

    StoreTerminalPaymentReconcileJob(StoreTerminalPaymentResultPort payments, LockingTaskExecutor locks, int limit,
            long intervalSeconds, boolean localWorker) {
        this.payments = payments;
        this.locks = locks;
        this.limit = Math.max(1, limit);
        this.intervalSeconds = Math.max(10, intervalSeconds);
        this.localWorker = localWorker;
    }

    @Override
    public String name() {
        return NAME;
    }

    /** 任务引擎开着时登记到 job_definition（独立调度器可见、可手动触发）；没开时这个 bean 没人收，不影响自带定时器 */
    @Bean
    public JobDeclaration storeTerminalPaymentReconDeclaration() {
        return new JobDeclaration(NAME, "门店销售单终端收款未决补查",
                "扫建单中 / 待刷卡 / 结果不明 / 撤回中超过 60 秒的尝试，逐笔按尝试号向 near-pay 回查："
                        + "已付入账，已关或过期释放子单",
                "shop-app", "30 * * * * *", true,
                // 与自带线程同样最多占 5 分钟：一轮最多 200 笔远程回查，60 秒锁会在没跑完时放掉
                240, 300, true, true);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!localWorker) return;
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, NAME);
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(() -> {
            try {
                tick();
            } catch (RuntimeException e) {
                log.warn("[terminal-payment] 补偿任务本轮失败: {}", e.toString());
            }
        }, intervalSeconds, intervalSeconds, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        if (timer != null) timer.shutdownNow();
    }

    /** 自带定时器的一轮：拿得到锁才扫；返回本轮收尾笔数，没拿到锁为 -1 */
    int tick() {
        if (locks == null) return reconcile();
        // 每批最多 limit 笔、每笔一次远程回查；锁给足 5 分钟，进程崩了下一轮最迟 5 分钟后接手
        LockingTaskExecutor.TaskResult<Integer> r;
        try {
            r = locks.executeWithLock((LockingTaskExecutor.TaskWithResult<Integer>) this::reconcile,
                    new LockConfiguration(Instant.now(), NAME, Duration.ofMinutes(5), Duration.ZERO));
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
        return r.wasExecuted() ? r.getResult() : -1;
    }

    private int reconcile() {
        return CallSources.asJob(NAME, () -> payments.reconcile(limit)).done();
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        // LockedJobs 已以 NAME 持锁，这里不再加锁（ShedLock 不可重入）
        var round = payments.reconcile(limit);
        String settled = "本次收尾 %d 笔".formatted(round.done());
        // 还在等顾客付款、等渠道退完的不算；只写数量，单号在逐笔的日志里
        return round.failed() == 0 ? JobResult.ok(settled)
                : JobResult.failed(settled + "，" + round.failed() + " 笔没处理成，下一轮再试", "STORE_TERMINAL_RECON_INCOMPLETE");
    }
}
