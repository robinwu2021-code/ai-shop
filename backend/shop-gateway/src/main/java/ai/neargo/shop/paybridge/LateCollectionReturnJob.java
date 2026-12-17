package ai.neargo.shop.paybridge;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.pay.client.RemoteRefundOutcome;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 晚到的付款自动退（订单改造 K6，状态机 §10 第 4 条）：门店订单取消（含逾期取消）之后才付成功的收款码 / 付款链接，挂上时已记为
 * 异常 {@code LATE}；本任务逐笔向 near-pay 原路退全额（外部退款号由支付单号算出，重发幂等），退成功记一行退回抵掉。
 * 退款结果也可能先由 {@code REFUND_SUCCEEDED} 事件记上，两边同一个退款号只记一次。终端单（刷卡、钱包码、扫码）的晚到收款不在本任务里：取数时已排除，由终端异常单「退回」到原终端执行。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class LateCollectionReturnJob implements JobHandler {
    private static final Logger log = LoggerFactory.getLogger(LateCollectionReturnJob.class);
    static final String NAME = "store-order-late-collection-return";
    static final String REASON = "LATE_PAYMENT";

    @Value("${shop.job.store-order-late-collection-return.limit:100}")
    int limit = 100;

    private final OfflinePaymentMapper payments;
    private final StoreOrderSettlementService settlements;
    private final CollectionRefundPort refunds;
    private final Clock clock;
    /** 订单改造 C7：线上晚到付款的退回；没装为空 */
    private ai.neargo.shop.trade.payment.OnlinePaymentService online;

    @Autowired(required = false)
    public void setOnline(ai.neargo.shop.trade.payment.OnlinePaymentService online) {
        this.online = online;
    }

    @Autowired
    public LateCollectionReturnJob(OfflinePaymentMapper payments, StoreOrderSettlementService settlements,
                                   ObjectProvider<CollectionRefundPort> refunds) {
        this(payments, settlements, refunds.getIfAvailable(), Clock.systemDefaultZone());
    }

    public LateCollectionReturnJob(OfflinePaymentMapper payments, StoreOrderSettlementService settlements,
                            CollectionRefundPort refunds, Clock clock) {
        this.payments = payments;
        this.settlements = settlements;
        this.refunds = refunds;
        this.clock = clock;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Bean
    public JobDeclaration lateCollectionReturnDeclaration() {
        return new JobDeclaration(NAME, "取消后到账的收款自动退回",
                "门店订单取消后才付成功的收款码 / 付款链接（异常 LATE），逐笔向 near-pay 原路退全额；退成功记一行退回（幂等）",
                "shop-app", "45 */5 * * * *", true,
                110, 120, true, true);
    }

    /** 外部退款号：LTR + 支付单号摘要，同一笔晚到收款永远是同一个 */
    public static String outRefundNo(String payOrderNo) {
        return "LTR" + IdempotencyScope.requestHash("LATE_RETURN_V1", payOrderNo).substring(0, 29).toUpperCase(Locale.ROOT);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        if (refunds == null && online == null) return JobResult.ok("没有接独立支付服务，跳过");
        var late = refunds == null ? java.util.List.<java.util.Map<String, Object>>of()
                : DataScopeContext.executeWithoutScope(() -> payments.lateCollections(Math.max(1, limit)));
        int returned = 0, pending = 0, failed = 0;
        for (var row : late) {
            String payOrderNo = (String) col(row, "pay_order_no");
            long amount = ((Number) col(row, "amount_minor")).longValue();
            try {
                var r = refunds.refund((String) col(row, "store_no"), StoreOrderCollectionLookup.OPERATOR, payOrderNo,
                        amount, REASON, outRefundNo(payOrderNo));
                if ("SUCCEEDED".equals(r.status())) {
                    LocalDateTime at = r.succeededAt() == null ? LocalDateTime.now(clock)
                            : LocalDateTime.ofInstant(Instant.ofEpochMilli(r.succeededAt()), clock.getZone());
                    settlements.recordCollectionRefund(payOrderNo, r.refundNo(), amount, at, null);
                    returned++;
                } else if ("FAILED".equals(r.status())) {
                    failed++;
                    log.warn("[{}] {} 原路退回失败（near-pay 退款单 {}），待人工", NAME, payOrderNo, r.refundNo());
                } else {
                    pending++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("[{}] {} 退回失败：{}", NAME, payOrderNo, e.toString());
            }
        }
        // 订单改造 C7 / G4：线上单关了之后才付成功的，按 near-pay 业务类型原路退
        var lateOnline = online == null ? java.util.List.<java.util.Map<String, Object>>of()
                : DataScopeContext.executeWithoutScope(() -> payments.lateOnlinePayments(Math.max(1, limit)));
        for (var row : lateOnline) {
            String payOrderNo = (String) col(row, "pay_order_no");
            long amount = ((Number) col(row, "amount_minor")).longValue();
            try {
                var r = online.refundLate((String) col(row, "biz_type"), payOrderNo, amount, outRefundNo(payOrderNo),
                        StoreOrderCollectionLookup.OPERATOR, REASON);
                var outcome = r == null ? RemoteRefundOutcome.FAILED : RemoteRefundOutcome.of(r.status());
                if (outcome == RemoteRefundOutcome.SUCCEEDED) {
                    settlements.recordLateOnlineReturn(payOrderNo, r.payRefundNo(), amount, LocalDateTime.now(clock));
                    returned++;
                } else if (outcome == RemoteRefundOutcome.FAILED) {
                    failed++;
                    log.warn("[{}] 线上 {} 原路退回失败（{}），待人工", NAME, payOrderNo, r == null ? "no port" : r.errorCode());
                } else {
                    pending++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("[{}] 线上 {} 退回失败：{}", NAME, payOrderNo, e.toString());
            }
        }
        String detail = "晚到收款 %d 笔：已退回 %d、处理中 %d、失败 %d".formatted(late.size() + lateOnline.size(), returned,
                pending, failed);
        return failed > 0 ? JobResult.failed(detail, "near-pay 不可达或退款失败，下一轮会再试；一直失败的转人工")
                : JobResult.ok(detail);
    }

    private static Object col(java.util.Map<String, Object> row, String name) {
        Object v = row.get(name);
        return v != null ? v : row.get(name.toUpperCase(Locale.ROOT));
    }
}
