package ai.neargo.shop.beauty.job;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.beauty.service.impl.ServiceAftersaleServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;

/**
 * 零售门店订单送审的定时兜底（TDD-美业结账改走零售门店订单 规则 8、评审修订 R10）：建单中或结果不明超过 30 秒的用同一
 * {@code clientOrderNo} 重调，取消中的再取消一次，待付超过 5 分钟的向零售查一次。逐行走 {@link StoreSaleCheckout#recover}。
 * 同一轮再看售后退款还没有结果的（TDD-美业售后与按量退 规则 13）。
 */
public final class BeautyStoreSaleRecoveryJob implements JobHandler {
    private final StoreSaleCheckout checkout;
    private final ServiceAftersaleServiceImpl aftersales;

    public BeautyStoreSaleRecoveryJob(StoreSaleCheckout checkout, ServiceAftersaleServiceImpl aftersales) {
        this.checkout = checkout;
        this.aftersales = aftersales;
    }

    @Override public String name() { return "beauty-store-sale-recovery"; }

    @Override public JobResult run(JobInvocation invocation) {
        try {
            var round = checkout.recoverDue();
            var refunding = aftersales.recoverDue();
            int failed = round.failed() + refunding.failed();
            String detail = "美业门店订单送审恢复：挑到 %d，前进 %d，失败 %d；售后退款：挑到 %d，前进 %d，失败 %d"
                    .formatted(round.examined(), round.advanced(), round.failed(), refunding.examined(),
                            refunding.advanced(), refunding.failed());
            var result = failed > 0 ? JobResult.failed(detail, "STORE_SALE_RECOVERY_FAILED") : JobResult.ok(detail);
            return result.withBacklog(round.remaining() + refunding.remaining());
        } catch (RuntimeException failure) {
            return JobResult.failed("美业门店订单送审恢复暂缓", failure.getClass().getSimpleName());
        }
    }
}
