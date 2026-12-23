package ai.neargo.shop.storedvalue.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.Recovered;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** 把停在中间的储值业务做完：收了钱没入账的、撤销没冲正收款的、顾客确认了还没扣完的。 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class StoredValueRecoveryJob implements JobHandler {

    static final String NAME = "stored-value-recovery";
    private static final int LIMIT = 100;

    private final StoredValueRechargeService recharges;
    private final StoredValuePaymentService payments;

    public StoredValueRecoveryJob(StoredValueRechargeService recharges, StoredValuePaymentService payments) {
        this.recharges = recharges;
        this.payments = payments;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Bean
    public JobDeclaration storedValueRecoveryDeclaration() {
        return new JobDeclaration(NAME, "储值中断恢复",
                "收了钱没入账、撤销没做完、顾客确认了没扣完的接着做完；超过 10 分钟没做完的报失败",
                "shop-core", "0/30 * * * * *", false, 60, 120, true, false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        int limit = Integer.parseInt(invocation.param("limit", Integer.toString(LIMIT)));
        Recovered r = recharges.recover(limit), p = payments.recover(limit);
        String detail = "充值做完 %d 笔、没做成 %d 笔、超过 10 分钟 %d 笔；付款做完 %d 笔、没做成 %d 笔、超过 10 分钟 %d 笔"
                .formatted(r.done(), r.failed(), r.stuck(), p.done(), p.failed(), p.stuck());
        return r.stuck() + p.stuck() > 0 ? JobResult.failed(detail, "STORED_VALUE_STUCK") : JobResult.ok(detail);
    }
}
