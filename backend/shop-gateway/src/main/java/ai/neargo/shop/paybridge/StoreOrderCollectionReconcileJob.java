package ai.neargo.shop.paybridge;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.Clock;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 门店订单收款补漏（订单改造 C2，Pocket 仓 {@code docs/订单开发任务-2026-12-15.md} C2「停掉 MQ 时，对帐任务也能把付款补进来」）。
 *
 * <p>扫最近还在待付款的门店零售单（及 V4 起的美业柜台单），逐张向 near-pay 取记在它名下、已收成功的收款单（出码、付款链接，{@code biz_no} ＝ 门店订单号），
 * 本地还没入账的按支付单号回查一次再交 {@link StoreOrderSettlementService#attachCollection}（同一支付单只入一次，
 * 与 MQ / HTTP 推送谁先到都一样）。终端收款另有 {@link StoreTerminalPaymentReconcileJob}，这里不管。
 *
 * <p>near-pay 的「业务单收款」口 C4 起列出 app BIZ 的收款单：门店订单出码 / 付款链接（{@code STORE_ORDER}）与「＋收款」带订单号的
 * （{@code BIZ_COLLECT}），两种都补。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class StoreOrderCollectionReconcileJob implements JobHandler {
    private static final Logger log = LoggerFactory.getLogger(StoreOrderCollectionReconcileJob.class);
    static final String NAME = "store-order-collection-recon";
    public static final java.util.Set<String> KINDS = java.util.Set.of("STORE_ORDER", "BIZ_COLLECT");

    @Value("${shop.job.store-order-collection-recon.lookback-hours:24}")
    int lookbackHours = 24;
    @Value("${shop.job.store-order-collection-recon.limit:200}")
    int limit = 200;

    private final TradeMappers.SubOrderMapper subOrders;
    private final OfflinePaymentMapper payments;
    private final StoreOrderSettlementService settlements;
    private final StoreOrderCollectionLookup collections;
    private final Clock clock;

    @Autowired
    public StoreOrderCollectionReconcileJob(TradeMappers.SubOrderMapper subOrders, OfflinePaymentMapper payments,
            StoreOrderSettlementService settlements, ObjectProvider<PayBizInternalApi> pay) {
        this(subOrders, payments, settlements,
                pay.getIfAvailable() == null ? null : new StoreOrderCollectionLookup(pay.getIfAvailable()),
                Clock.systemUTC());
    }

    StoreOrderCollectionReconcileJob(TradeMappers.SubOrderMapper subOrders, OfflinePaymentMapper payments,
            StoreOrderSettlementService settlements, StoreOrderCollectionLookup collections, Clock clock) {
        this.subOrders = subOrders;
        this.payments = payments;
        this.settlements = settlements;
        this.collections = collections;
        this.clock = clock;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Bean
    public JobDeclaration storeOrderCollectionReconDeclaration() {
        return new JobDeclaration(NAME, "门店订单收款补漏",
                "扫最近待付款的门店零售单，逐张向 near-pay 取已收成功的收款码 / 付款链接，本地没入账的回查后补入（幂等）。"
                        + "MQ 或推送停掉时由它把付款补进来",
                "shop-app", "30 */2 * * * *", true,
                110, 120, true, true);
    }

    private java.util.List<OrdSubOrder> waiting(LocalDateTime since, boolean quickPay) {
        return DataScopeContext.executeWithoutScope(() -> subOrders.selectList(new QueryWrapper<OrdSubOrder>()
                .eq("tenant_no", "MAIN").apply(ai.neargo.shop.trade.service.impl.StoreOrderGate.ATTACHABLE)
                .eq("status", OrdSubOrder.WAIT_PAY).ge("created_at", since)
                .eq(quickPay, "order_kind", ai.neargo.shop.trade.service.StoreOrderService.KIND_QUICK_PAY)
                .ne(!quickPay, "order_kind", ai.neargo.shop.trade.service.StoreOrderService.KIND_QUICK_PAY)
                .orderByDesc("id").last("LIMIT " + Math.max(1, limit))));
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        if (collections == null) return JobResult.ok("没有接独立支付服务，跳过");
        LocalDateTime since = LocalDateTime.now(clock).minusHours(lookbackHours);
        // 快捷支付单独算名额：没付的快捷支付单很多，不能挤掉业务订单（订单领域 N8）
        var waiting = new java.util.ArrayList<OrdSubOrder>(waiting(since, false));
        waiting.addAll(waiting(since, true));
        int attached = 0;
        int failed = 0;
        for (OrdSubOrder sub : waiting) {
            try {
                for (String payOrderNo : collections.paidCollectionsOf(sub.getStoreNo(), sub.getStoreOrderNo())) {
                    if (DataScopeContext.executeWithoutScope(() -> payments.countCollection(payOrderNo)) > 0) continue;
                    var paid = collections.paidAsAnyOf(sub.getStoreNo(), payOrderNo, KINDS);
                    if (paid.isPresent() && sub.getStoreOrderNo().equals(paid.get().bizNo())
                            && settlements.attachCollection(paid.get())) {
                        attached++;
                        log.info("[{}] 补入收款 {} → {}", NAME, payOrderNo, sub.getStoreOrderNo());
                    }
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("[{}] {} 补单失败：{}", NAME, sub.getStoreOrderNo(), e.toString());
            }
        }
        String detail = "扫描待付款门店订单 %d 张（回看 %d 小时），补入收款 %d 笔，失败 %d 张"
                .formatted(waiting.size(), lookbackHours, attached, failed);
        return failed > 0 ? JobResult.failed(detail, "多半是 near-pay 暂时不可达，下一轮会再试") : JobResult.ok(detail);
    }
}
