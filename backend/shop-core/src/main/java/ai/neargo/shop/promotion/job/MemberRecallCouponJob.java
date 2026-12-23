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

/** 沉睡唤醒与复购送券，由任务系统触发，默认停用。只有商家自己开了规则才会发。 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class MemberRecallCouponJob implements JobHandler {

    private final AutoCouponService coupons;

    public MemberRecallCouponJob(AutoCouponService coupons) {
        this.coupons = coupons;
    }

    @Override
    public String name() {
        return "member-recall-coupon";
    }

    /** 2 点半（UTC）就是台北上午 10 点半，与生日、到期提醒错开 */
    @Bean
    public JobDeclaration memberRecallCouponDeclaration() {
        return new JobDeclaration(name(), "沉睡唤醒与复购发券", "给太久没来的、刚满几天没复购的会员发商家配好的券，并发站内消息",
                "shop-core", "0 30 2 * * *", false, 900, 1200, true, true);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        return DataScopeContext.executeWithoutScope(() -> AutoCouponRun.result(
                coupons.issueDue(EnumSet.of(AutoCouponTrigger.IDLE, AutoCouponTrigger.REPURCHASE), Instant.now())));
    }
}
