package ai.neargo.shop.promotion.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.promotion.service.TimesCardIssueService;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** 次卡补发：付清、退款事件丢了的，按订单现状补发或收回。由任务系统触发，默认停用。 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class TimesCardReissueJob implements JobHandler {

    private static final int BATCH = 200;
    /** 参数 {@code days}：往回看几天付清的单。停久了再开，手动跑一次给大一点 */
    private static final String DAYS = "days";
    private static final String DEFAULT_DAYS = "7";
    /** 刚付清的留给事件去发 */
    private static final Duration EVENT_GRACE = Duration.ofMinutes(5);

    private final TimesCardIssueService cards;

    public TimesCardReissueJob(TimesCardIssueService cards) {
        this.cards = cards;
    }

    @Override
    public String name() {
        return "times-card-reissue";
    }

    @Bean
    public JobDeclaration timesCardReissueDeclaration() {
        return new JobDeclaration(name(), "次卡补发", "找出付清了却没发卡、退款了却没收卡的订单，按订单现状补上；重复跑不多发",
                "shop-core", "0 20 * * * *", false, 600, 900, true, false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        Instant now = Instant.now();
        var done = cards.reissue(now.minus(Duration.ofDays(Long.parseLong(invocation.param(DAYS, DEFAULT_DAYS)))),
                now.minus(EVENT_GRACE), BATCH);
        if (done.failed() > 0) {
            return JobResult.failed("处理 " + done.tried() + " 单，出错 " + done.failed() + " 单，下一轮再试",
                    "TIMES_CARD_REISSUE_INCOMPLETE");
        }
        return JobResult.ok(done.tried() == 0 ? null : "处理 " + done.tried() + " 单");
    }
}
