package ai.neargo.shop.promotion.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.promotion.service.GroupSettleService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 到期未成团的团置为失败（TDD-营销-活动统一模型与集单 §1.3 ①）。
 *
 * <p><b>此前这个任务不存在</b>：{@code pmt_group.end_at} 只在建团时被写，
 * 全仓没有任何东西读它 —— 凑不齐的团永远停在 OPEN，C 端一直显示「还差 N 人」。
 *
 * <p>只有任务体：排期、启停和租约由任务系统管，它调 {@code /internal/job/group-expire/run}。
 */
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
@Component
public class GroupExpireJob implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(GroupExpireJob.class);

    private final GroupSettleService settleService;

    public GroupExpireJob(GroupSettleService settleService) {
        this.settleService = settleService;
    }

    @Override
    public String name() {
        return "group-expire";
    }

    @Bean
    public JobDeclaration groupexpireDeclaration() {
        return new JobDeclaration("group-expire", "拼团到期置失败",
                "把过了截止时间仍未成团的团置为失败。不跑的话凑不齐的团永远显示「还差 N 人」",
                "shop-core", "15 * * * * *", true,
                50, 180,
                true,
                false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        var round = settleService.expireOverdue(System.currentTimeMillis());
        int n = round.done();
        if (n > 0) {
            log.info("[group] 到期未成团 {} 个，已置失败", n);
        }
        String expired = n == 0 ? null : n + " 个团到期未成团，已置失败";
        if (round.failed() > 0) {
            // 只写数量，团号在处理那一步的日志里
            return JobResult.failed((expired == null ? "" : expired + "；") + round.failed() + " 个团没处理完，下一轮再试",
                    "GROUP_EXPIRE_INCOMPLETE");
        }
        return JobResult.ok(expired);
    }
}
