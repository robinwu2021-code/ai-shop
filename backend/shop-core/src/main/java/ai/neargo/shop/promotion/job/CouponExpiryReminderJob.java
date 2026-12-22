package ai.neargo.shop.promotion.job;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.service.CouponExpiryReminderService;
import ai.neargo.shop.promotion.service.CouponExpiryReminderService.Progress;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 券与次卡到期提醒，由任务系统触发，默认停用。调度和租约由 JobRunner 承担。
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
        return new JobDeclaration(name(), "券与次卡到期提醒", "到期前几天给持券、持次卡的会员发站内消息；漏跑的下一轮补上",
                "shop-core", "0 0 2 * * *", false, 600, 900, true, true);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        if (!features.getCouponExpiryReminder().isEnabled()) return JobResult.ok("功能未开启");
        Progress progress = DataScopeContext.executeWithoutScope(() -> reminders.remind(Instant.now()));
        String detail = "建了 " + progress.tasks() + " 个提醒任务" + (progress.more() ? "，没处理完，下一轮接着发" : "");
        if (progress.failed() > 0) {
            return JobResult.failed(detail + "，" + progress.failed() + " 批没发成，下一轮重试",
                    "COUPON_REMINDER_INCOMPLETE");
        }
        return JobResult.ok(progress.tasks() == 0 ? null : detail);
    }
}
