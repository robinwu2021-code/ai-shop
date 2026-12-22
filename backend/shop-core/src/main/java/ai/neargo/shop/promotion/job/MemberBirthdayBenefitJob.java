package ai.neargo.shop.promotion.job;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.promotion.dto.AutoCouponTrigger;
import ai.neargo.shop.promotion.service.AutoCouponService;
import java.time.Instant;
import java.util.EnumSet;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** 生日送券，由任务系统触发，默认停用。只有商家自己开了规则才会发。 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class MemberBirthdayBenefitJob implements JobHandler {

    private final AutoCouponService coupons;

    public MemberBirthdayBenefitJob(AutoCouponService coupons) {
        this.coupons = coupons;
    }

    @Override
    public String name() {
        return "member-birthday-benefit";
    }

    /** 1 点（UTC）就是台北上午 9 点 */
    @Bean
    public JobDeclaration memberBirthdayBenefitDeclaration() {
        return new JobDeclaration(name(), "会员生日送券", "给生日当天的会员发商家配好的券，并发站内消息；漏跑的三天内补上",
                "shop-core", "0 0 1 * * *", false, 900, 1200, true, true);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        return DataScopeContext.executeWithoutScope(() -> AutoCouponRun.result(
                coupons.issueDue(EnumSet.of(AutoCouponTrigger.BIRTHDAY), Instant.now())));
    }
}
