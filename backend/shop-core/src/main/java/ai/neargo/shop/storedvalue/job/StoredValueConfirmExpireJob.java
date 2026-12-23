package ai.neargo.shop.storedvalue.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** 顾客没在有效期内确认的储值付款作废，订单放开。 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class StoredValueConfirmExpireJob implements JobHandler {

    static final String NAME = "stored-value-confirm-expire";
    private static final int LIMIT = 200;

    private final StoredValuePaymentService payments;

    public StoredValueConfirmExpireJob(StoredValuePaymentService payments) {
        this.payments = payments;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Bean
    public JobDeclaration storedValueConfirmExpireDeclaration() {
        return new JobDeclaration(NAME, "储值付款过期", "顾客没在有效期内确认的储值付款作废，订单可以换别的方式收",
                "shop-core", "45 * * * * *", false, 50, 180, true, false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        int expired = payments.expire(Integer.parseInt(invocation.param("limit", Integer.toString(LIMIT))));
        return JobResult.ok("作废 " + expired + " 笔");
    }
}
