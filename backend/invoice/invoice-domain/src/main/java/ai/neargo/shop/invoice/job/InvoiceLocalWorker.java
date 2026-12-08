package ai.neargo.shop.invoice.job;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

/**
 * 发票任务的本进程调度（TDD-发票中等项 §7 方案 B）：不开 {@code worker} profile 的部署（如 .81 的 {@code api,ops}）
 * 只调度发票自己的上传、期限巡检、号段巡检，不牵动别的定时器。
 *
 * <p>开关 {@code shop.invoice.local-worker=true}，各任务仍要自己的开关（{@code shop.invoice.transmission.enabled}、
 * {@code shop.invoice.range-watch.enabled}）打开才会有任务体。cron 与锁名、持锁时长与 {@code @Scheduled}/{@code @SchedulerLock}
 * 上的相同；锁用库里的 ShedLock，多实例只跑一份。{@code worker} 部署不装配本类 —— 那里 {@code @Scheduled} 已在跑，再调一遍会重复。
 * 邮件投递有自己的本地调度（{@code shop.invoice.delivery.local-worker}），不在这里。
 */
@Component
@Profile("!worker")
@ConditionalOnProperty(name = "shop.invoice.local-worker", havingValue = "true")
public class InvoiceLocalWorker {

    private static final Logger log = LoggerFactory.getLogger(InvoiceLocalWorker.class);

    /** 一个要调度的任务：名字即锁名。 */
    record Plan(String name, String cron, Duration lockAtMostFor, Runnable body) {}

    private final ObjectProvider<InvoiceTransmissionJob> transmission;
    private final ObjectProvider<InvoiceReportDeadlineJob> deadline;
    private final ObjectProvider<InvoiceRangeWatermarkJob> ranges;
    private final LockingTaskExecutor locks;
    private final Environment env;
    private ThreadPoolTaskScheduler scheduler;

    public InvoiceLocalWorker(ObjectProvider<InvoiceTransmissionJob> transmission,
            ObjectProvider<InvoiceReportDeadlineJob> deadline, ObjectProvider<InvoiceRangeWatermarkJob> ranges,
            LockingTaskExecutor locks, Environment env) {
        this.transmission = transmission;
        this.deadline = deadline;
        this.ranges = ranges;
        this.locks = locks;
        this.env = env;
    }

    /** 已开的任务（没开的任务体不存在，不调度）。 */
    List<Plan> plans() {
        var out = new ArrayList<Plan>();
        var t = transmission.getIfAvailable();
        if (t != null)
            out.add(new Plan(t.name(), env.getProperty("shop.invoice.transmission.cron", "15 * * * * *"),
                    Duration.ofMinutes(5), t::scan));
        var d = deadline.getIfAvailable();
        if (d != null)
            out.add(new Plan(d.name(), env.getProperty("shop.invoice.deadline.cron", "40 */10 * * * *"),
                    Duration.ofMinutes(5), d::scan));
        var r = ranges.getIfAvailable();
        if (r != null)
            out.add(new Plan(r.name(), env.getProperty("shop.invoice.range-watch.cron", "20 5/30 * * * *"),
                    Duration.ofMinutes(10), r::scan));
        return out;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        var plans = plans();
        if (plans.isEmpty()) {
            log.warn("INVOICE_LOCAL_WORKER_IDLE 本地调度已开，但没有打开的发票任务");
            return;
        }
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("invoice-local-");
        scheduler.setDaemon(true);
        scheduler.initialize();
        for (var p : plans) scheduler.schedule(() -> runLocked(p), new CronTrigger(p.cron()));
        log.info("INVOICE_LOCAL_WORKER_STARTED jobs={}", plans.stream().map(Plan::name).toList());
    }

    /** 拿到锁才跑；任务体自己经 JobSupport 记运行结果，这里只兜住异常，保证下一轮照常调度。 */
    void runLocked(Plan p) {
        try {
            locks.executeWithLock(p.body(),
                    new LockConfiguration(Instant.now(), p.name(), p.lockAtMostFor(), Duration.ofSeconds(10)));
        } catch (RuntimeException e) {
            log.warn("INVOICE_LOCAL_WORKER_FAILED job={} error={}", p.name(), e.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) scheduler.shutdown();
    }
}
