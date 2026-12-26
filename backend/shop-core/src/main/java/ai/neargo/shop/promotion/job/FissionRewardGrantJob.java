package ai.neargo.shop.promotion.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.promotion.service.FissionRewardService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** 邀请奖发放。只由任务系统按时触发；停几轮不丢，到期的邀请留在库里，下一轮补发。 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class FissionRewardGrantJob implements JobHandler {
    private static final int BATCH = 200;

    private final FissionRewardService rewards;

    public FissionRewardGrantJob(FissionRewardService rewards) {
        this.rewards = rewards;
    }

    @Override
    public String name() {
        return "fission-reward-grant";
    }

    @Bean
    public JobDeclaration fissionRewardGrantDeclaration() {
        return new JobDeclaration(name(), "邀请奖发放", "好友首单付清满期限、没有整单退掉，给双方发券；发不出的过后重试",
                "shop-core", "0 10 * * * *", true, 50, 180, true, false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        FissionRewardService.Result r = rewards.grantDue(BATCH);
        if (r.granted() + r.failed() == 0) return JobResult.ok(null);
        String detail = "发出 " + r.granted() + " 条邀请的奖励，" + r.failed() + " 条没发成、过后重试";
        return r.failed() > 0 ? JobResult.failed(detail, "FISSION_REWARD_GRANT_INCOMPLETE") : JobResult.ok(detail);
    }
}
