package ai.neargo.shop.paybridge;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.trade.service.StoreOrderService;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 没付款的快捷支付单自动取消（TDD-统一订单-订单类型与快捷支付 N3）。收款码、链接过期由终端收款补查任务向 near-pay 确认后收尾，
 * 收尾前算进行中，这里不动；之后闲置满 {@code idle-minutes} 才取消，给店员留出换付款方式的时间。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class QuickPayAutoCancelJob implements JobHandler {

    static final String NAME = "quick-pay-auto-cancel";

    private final StoreOrderService orders;
    private final int idleMinutes;
    private final int limit;

    public QuickPayAutoCancelJob(StoreOrderService orders,
            @Value("${shop.job.quick-pay-auto-cancel.idle-minutes:30}") int idleMinutes,
            @Value("${shop.job.quick-pay-auto-cancel.limit:200}") int limit) {
        this.orders = orders;
        this.idleMinutes = idleMinutes;
        this.limit = limit;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Bean
    public JobDeclaration quickPayAutoCancelDeclaration() {
        return new JobDeclaration(NAME, "快捷支付超时取消",
                "没付款、没有进行中收款、闲置满 30 分钟的快捷支付单自动取消；作废不了收款码的留到下一轮",
                "shop-app", "15 */5 * * * *", true,
                240, 300, true, true);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        return JobResult.ok("取消 %d 张".formatted(
                orders.cancelAbandonedQuickPay(Duration.ofMinutes(idleMinutes), limit)));
    }
}
