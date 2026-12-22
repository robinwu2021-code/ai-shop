package ai.neargo.shop.promotion.job;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.service.CouponExpiryReminderService;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 券到期提醒，每天一次。调度和租约由 JobRunner 承担。
 *
 * <p>功能开关在运行时判，不放进 {@code @ConditionalOnProperty}：排期已经进了库，
 * 关掉功能时如果连 bean 都没有，调度器会每天报一次「找不到任务」。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class CouponExpiryReminderJob implements JobHandler {

    private final CouponExpiryReminderService reminders;
    private final PromotionFeatureProperties features;

    public CouponExpiryReminderJob(CouponExpiryReminderService reminders, PromotionFeatureProperties features) {
        this.reminders = reminders;
        this.features = features;
    }

    @Override
    public String name() {
        return "coupon-expiry-reminder";
    }

    /** 生产进程是 UTC：2 点就是台北上午 10 点。这条会响手机，不能排在夜里 */
    @Bean
    public JobDeclaration couponExpiryReminderDeclaration() {
        return JobDeclaration.daily(name(), "券到期提醒", "到期前几天给持券会员发站内消息，默认关闭",
                "shop-core", "0 0 2 * * *");
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        if (!features.getCouponExpiryReminder().isEnabled()) return JobResult.ok("功能未开启");
        int tasks = DataScopeContext.executeWithoutScope(() -> reminders.remind(Instant.now()));
        return JobResult.ok(tasks == 0 ? null : "建了 " + tasks + " 个提醒任务");
    }
}
