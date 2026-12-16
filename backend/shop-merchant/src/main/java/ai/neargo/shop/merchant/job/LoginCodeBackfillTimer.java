package ai.neargo.shop.merchant.job;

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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 门店代码与员工编号两个补偿任务的触发器，每 5 分钟一次（19 号方案 §2.4、§12.7）。
 *
 * <p><b>自带单线程定时器，不用 {@code @Scheduled} / 作业平台</b>：{@code @EnableScheduling} 只在 worker profile 生效，
 * 而 UME（.81）只跑 api,ops、{@code SHOP_JOB_ENABLED=false} —— 挂在那两条路上的任务在生产根本不会跑，
 * 而上线顺序第 3 步就靠它给现有门店发码。做法与 {@code StoreSyncPublisher} 相同：每次触发进分布式锁，多实例同时开也只有一个在扫。
 * 默认开；测试配置里关掉，由用例直接调 {@code runOnce}。
 */
@Component
@ConditionalOnProperty(name = "shop.store-login.backfill.enabled", havingValue = "true", matchIfMissing = true)
public class LoginCodeBackfillTimer {

    private static final Logger log = LoggerFactory.getLogger(LoginCodeBackfillTimer.class);
    static final String LOCK = "store-login-backfill";
    static final Duration INTERVAL = Duration.ofMinutes(5);

    private final StoreLoginCodeBackfillJob stores;
    private final EmployeeCodeBackfillJob employees;
    private final LockingTaskExecutor locks;
    private ScheduledExecutorService timer;

    public LoginCodeBackfillTimer(StoreLoginCodeBackfillJob stores, EmployeeCodeBackfillJob employees,
                                  ObjectProvider<LockingTaskExecutor> locks) {
        this.stores = stores;
        this.employees = employees;
        this.locks = locks.getIfAvailable();
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, LOCK);
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(() -> {
            try {
                tick();
            } catch (RuntimeException e) {
                log.warn("[store-login-backfill] 本轮失败：{}", e.toString());
            }
        }, 60, INTERVAL.toSeconds(), TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        if (timer != null) timer.shutdownNow();
    }

    /** 拿得到锁才跑；锁最长持有时间短于间隔，进程崩了下一轮也能接手。 */
    void tick() {
        Runnable both = () -> {
            stores.runOnce();
            employees.runOnce();
        };
        if (locks == null) {
            both.run();
            return;
        }
        locks.executeWithLock(both, new LockConfiguration(Instant.now(), LOCK, INTERVAL.minusSeconds(30), Duration.ZERO));
    }
}
