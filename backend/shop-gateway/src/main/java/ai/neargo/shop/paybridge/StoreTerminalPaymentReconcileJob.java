package ai.neargo.shop.paybridge;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 门店销售单指定终端收款的补偿（TDD-门店销售单指定终端收款 AC9）：推送丢了、建单结果不明、撤回时支付服务不可达，
 * 都靠这里按尝试号回查 near-pay 收尾 —— 已付就入账，已关 / 过期就释放子单。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class StoreTerminalPaymentReconcileJob implements JobHandler {
    static final String NAME = "store-terminal-payment-recon";

    @Value("${shop.store-terminal-payment.reconcile.limit:200}")
    private int limit;
    /** 默认开；只在 acquiring.mode=v2 有意义（别的模式没有终端收款尝试，扫到 0 笔） */
    @Value("${shop.store-terminal-payment.reconcile.enabled:true}")
    private boolean enabled;

    private final StoreTerminalPaymentResultPort payments;

    public StoreTerminalPaymentReconcileJob(StoreTerminalPaymentResultPort payments) {
        this.payments = payments;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Bean
    public JobDeclaration storeTerminalPaymentReconDeclaration() {
        return new JobDeclaration(NAME, "门店销售单终端收款未决补查",
                "扫建单中 / 待刷卡 / 结果不明 / 撤回中超过 60 秒的尝试，逐笔按尝试号向 near-pay 回查："
                        + "已付入账，已关或过期释放子单",
                "shop-app", "30 * * * * *", true,
                50, 60, true, true);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        if (!enabled) return JobResult.ok("已关闭（shop.store-terminal-payment.reconcile.enabled=false）");
        int done = payments.reconcile(limit);
        return JobResult.ok("本次收尾 %d 笔".formatted(done));
    }
}
