package ai.neargo.shop.trade.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.trade.service.IndustryFulfillmentService;
import ai.neargo.shop.trade.service.IndustryOrderAmendmentService;
import java.util.function.IntUnaryOperator;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Replays only durable original fulfillment and unpaid receivable intents. */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class IndustryNonPaymentRecoveryJob implements JobHandler {
    private static final String NAME = "industry-non-payment-recovery";
    private static final int LIMIT = 100;
    private final IndustryFulfillmentService fulfillment;
    private final IndustryOrderAmendmentService amendments;
    private final JobSupport jobs;

    public IndustryNonPaymentRecoveryJob(IndustryFulfillmentService fulfillment,
            IndustryOrderAmendmentService amendments, JobSupport jobs) {
        this.fulfillment = fulfillment;
        this.amendments = amendments;
        this.jobs = jobs;
    }

    @Scheduled(cron = "${shop.job.industry-non-payment-recovery.cron:*/15 * * * * *}")
    @SchedulerLock(name = NAME, lockAtMostFor = "PT2M")
    public void scan() {
        jobs.run(NAME, () -> run(null).detail());
    }

    @Override
    public String name() {
        return NAME;
    }

    /** 两类补做互不牵连：一类整体失败，另一类照做，本轮记失败。 */
    @Override
    public JobResult run(JobInvocation invocation) {
        int fulfilled = recover("履约", fulfillment::recover);
        int amended = recover("改应收", amendments::recover);
        String detail = "履约补完 " + shown(fulfilled) + "，改应收补完 " + shown(amended);
        return fulfilled < 0 || amended < 0 ? JobResult.failed(detail, "INDUSTRY_NON_PAYMENT_RECOVERY")
                : JobResult.ok(detail);
    }

    @Bean
    public JobDeclaration industryNonPaymentRecoveryDeclaration() {
        return new JobDeclaration(NAME, "行业订单履约与改应收补做",
                "把做到一半的行业订单履约和未付款改应收按原指令做完；不发起收款，不新建订单",
                "shop-core", "*/15 * * * * *", true, 60, 120, true, false);
    }

    private static int recover(String kind, IntUnaryOperator owner) {
        try {
            return owner.applyAsInt(LIMIT);
        } catch (RuntimeException unavailable) {
            LoggerFactory.getLogger(IndustryNonPaymentRecoveryJob.class).warn("{}补做没跑成", kind, unavailable);
            return -1;
        }
    }

    private static String shown(int completed) {
        return completed < 0 ? "没跑成" : completed + " 笔";
    }
}
