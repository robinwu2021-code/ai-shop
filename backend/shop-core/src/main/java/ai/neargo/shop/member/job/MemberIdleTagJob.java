package ai.neargo.shop.member.job;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.member.service.MemberIdleTagService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** 每天按「多少天没来」给会员打标签、去标签。时间本身就会让人变成沉睡，没有事件能触发，只能每天跑。 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class MemberIdleTagJob implements JobHandler {

    private final MemberIdleTagService idleTags;

    public MemberIdleTagJob(MemberIdleTagService idleTags) {
        this.idleTags = idleTags;
    }

    @Override
    public String name() {
        return "member-idle-tag";
    }

    @Bean
    public JobDeclaration memberIdleTagDeclaration() {
        return new JobDeclaration(name(), "沉睡会员自动打标签", "按每个标签设的天数，给太久没来的会员打上，来过的去掉",
                "shop-core", "0 30 3 * * *", true, 1500, 1800, true, false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        int tags = DataScopeContext.executeWithoutScope(idleTags::applyAll);
        return JobResult.ok(tags == 0 ? null : "已执行 " + tags + " 个标签");
    }
}
