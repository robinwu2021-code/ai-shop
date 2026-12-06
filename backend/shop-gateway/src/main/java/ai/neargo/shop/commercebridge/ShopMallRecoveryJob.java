package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.fulfillment.MallRecoveryFacade;
import ai.neargo.commerce.core.fulfillment.MallRecoveryScheduler;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.job.JobSupport;

import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

import javax.sql.DataSource;

/**
 * 商城恢复调度（台湾 P0 S1d）：0 元方案单在下单请求里刷新失败、付费单回调丢失、退款在途等，
 * 都靠它按 {@code mall_order.id} 游标分批调 {@link MallRecoveryFacade} 补做。
 *
 * <p>两条触发路径（worker 的 {@code @Scheduled}、独立调度器的 {@code /internal/job/mall-recovery/run}）
 * 都经 {@link #locked} 拿同一把 ShedLock：游标是全局唯一的位置，两个实例同时推进会互相覆盖。
 * 门面要求在事务外调用，本类不开事务；游标单行 upsert，存在 {@code mall_recovery_cursor}（V740）。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class ShopMallRecoveryJob implements JobHandler {
    static final String NAME = "mall-recovery";
    private static final String CRON = "15 * * * * *";

    private final ObjectProvider<MallRecoveryFacade> recovery;
    private final LockingTaskExecutor locks;
    private final JobSupport jobs;
    private final JdbcTemplate db;
    private final int limit;
    private final int maxBatches;

    public ShopMallRecoveryJob(
            ObjectProvider<MallRecoveryFacade> recovery,
            LockingTaskExecutor locks,
            JobSupport jobs,
            DataSource ds,
            @Value("${shop.job.mall-recovery.limit:200}") int limit,
            @Value("${shop.job.mall-recovery.max-batches:5}") int maxBatches) {
        this.recovery = recovery;
        this.locks = locks;
        this.jobs = jobs;
        this.db = new JdbcTemplate(ds);
        this.limit = limit;
        this.maxBatches = maxBatches;
    }

    @Override
    public String name() {
        return NAME;
    }

    /** worker 形态的触发器；生产由独立调度器按声明里的 cron 打 {@link #run}。 */
    @Scheduled(cron = "${shop.job.mall-recovery.cron:" + CRON + "}")
    public void tick() {
        jobs.run(NAME, () -> locked().detail());
    }

    @Bean
    public JobDeclaration mallRecoveryDeclaration() {
        return new JobDeclaration(NAME, "商城订单恢复",
                "按游标补做商城单的付款刷新、履约与退款在途；0 元方案单开通失败也由它补", "shop-app",
                CRON, true, 120, 120, true, true);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        try {
            var result = locked();
            return result.failed() > 0
                    ? JobResult.failed(result.detail(), "MALL_RECOVERY_PENDING")
                    : JobResult.ok(result.detail());
        } catch (RuntimeException failure) {
            return JobResult.failed(failure.getClass().getSimpleName() + ": " + failure.getMessage(), "UNEXPECTED");
        }
    }

    record Outcome(String detail, int failed) {}

    synchronized Outcome locked() {
        var facade = recovery.getIfAvailable();
        if (facade == null) return new Outcome("商城支付未启用，跳过", 0);
        try {
            var tick = locks.executeWithLock(
                    () -> new MallRecoveryScheduler(facade, cursor(), limit, maxBatches).tick(),
                    new LockConfiguration(Instant.now(), NAME, Duration.ofMinutes(2), Duration.ZERO));
            if (!tick.wasExecuted()) return new Outcome("其他实例在跑，跳过", 0);
            var t = tick.getResult();
            return new Outcome(
                    "批次%d，订单%d，失败%d，游标%d%s".formatted(
                            t.batches(), t.visited(), t.failed(), t.afterOrderId(), t.wrapped() ? "（已扫到底）" : ""),
                    t.failed());
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    MallRecoveryScheduler.Cursor cursor() {
        return new MallRecoveryScheduler.Cursor() {
            public long load() {
                return db.query("SELECT after_order_id FROM mall_recovery_cursor WHERE name=?",
                                (rs, n) -> rs.getLong(1), NAME)
                        .stream().findFirst().orElse(0L);
            }

            public void save(long afterOrderId) {
                db.update("INSERT INTO mall_recovery_cursor(name,after_order_id,updated_at) VALUES(?,?,NOW(3))"
                                + " ON DUPLICATE KEY UPDATE after_order_id=VALUES(after_order_id),updated_at=VALUES(updated_at)",
                        NAME, afterOrderId);
            }
        };
    }
}
