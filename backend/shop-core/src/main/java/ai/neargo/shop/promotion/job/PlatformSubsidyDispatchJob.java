package ai.neargo.shop.promotion.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.service.PlatformSubsidyService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 把平台补贴明细送给支付服务，由任务系统触发，默认停用。
 *
 * <p>功能开关在运行时判：排期已经进了库，关掉功能时连 bean 都没有的话，调度器会一直报「找不到任务」。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class PlatformSubsidyDispatchJob implements JobHandler {

    private static final int BATCH = 200;

    private final PlatformSubsidyService subsidies;
    private final PromotionFeatureProperties features;

    public PlatformSubsidyDispatchJob(PlatformSubsidyService subsidies, PromotionFeatureProperties features) {
        this.subsidies = subsidies;
        this.features = features;
    }

    @Override
    public String name() {
        return "platform-subsidy-dispatch";
    }

    @Bean
    public JobDeclaration platformSubsidyDispatchDeclaration() {
        return new JobDeclaration(name(), "平台补贴送结算", "把平台出资的优惠送给支付服务进结算单；没送成的下一轮重试",
                "shop-core", "0 */10 * * * *", false, 300, 600, true, false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        if (!features.getPlatformSubsidySettlement().isEnabled()) {
            return JobResult.ok("功能未开启");
        }
        var done = subsidies.dispatch(BATCH);
        if (done.failed() > 0) {
            return JobResult.failed("送成 " + done.sent() + " 条，没送成 " + done.failed() + " 条，下一轮重试",
                    "PLATFORM_SUBSIDY_INCOMPLETE");
        }
        return JobResult.ok(done.sent() == 0 ? null : "送成 " + done.sent() + " 条");
    }
}
