package ai.neargo.shop.paybridge;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.paybridge.port.StoreOrderCollectionRefunds;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.payment.AbnormalReturns;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.function.Function;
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
 * 异常 {@code LATE}；本任务逐笔向 near-pay 原路退全额（外部退款号由支付单号与已失败次数算出，重发幂等），退成功记一行退回抵掉。
 * 店员先收过一部分、线上又付了全额的（线上那笔异常 {@code AMOUNT_MISMATCH}），只退多出的部分，其余同晚到。
 * near-pay 明确回失败才记一次失败，下一轮先拿失败过的号再问，都仍是失败才换号再退；处理中、调用出错都沿用原号。失败满
 * {@link OfflinePaymentMapper#LATE_AUTO_RETURN_LIMIT} 次不再自动退，转到异常收款待办等人处理。
 * 退款结果也可能先由 {@code REFUND_SUCCEEDED} 事件记上，两边同一个退款号只记一次。终端单（刷卡、钱包码、扫码）的晚到收款不在本任务里：取数时已排除，由终端异常单「退回」到原终端执行。
 */
@Component
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class LateCollectionReturnJob implements JobHandler {
    private static final Logger log = LoggerFactory.getLogger(LateCollectionReturnJob.class);
    static final String NAME = "store-order-late-collection-return";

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
                "门店订单取消后才付成功的收款码 / 付款链接（异常 LATE），逐笔向 near-pay 原路退全额；店员先收过一部分、线上又付全额的，只退多出的部分；退成功记一行退回（幂等），失败满次数转人工",
                "shop-app", "45 */5 * * * *", true,
                110, 120, true, true);
    }

    /** 外部退款号：LTR + 支付单号摘要；明确失败过的带上次数换新号，没失败过的与以前一样（换版时在途的退款接得上） */
    public static String outRefundNo(String payOrderNo, int failed) {
        return AbnormalReturns.auto(payOrderNo, failed).outRefundNo();
    }

    /** near-pay 明确回了失败：记一次，下一轮换号；满次数就停，转人工 */
    private void failedOnce(java.util.Map<String, Object> row, String payOrderNo, String refundNo, String failCode) {
        int before = failedReturns(row);
        DataScopeContext.executeWithoutScope(() -> payments.recordFailedReturn((String) col(row, "record_no"), before,
                refundNo, failCode, AbnormalReturns.AUTO_OPERATOR, LocalDateTime.now(clock).toString()));
        if (before + 1 >= OfflinePaymentMapper.LATE_AUTO_RETURN_LIMIT) {
            log.error("[{}] {} 原路退回失败 {} 次（near-pay 退款单 {}，{}），不再自动退，转异常收款待办", NAME, payOrderNo, before + 1,
                    refundNo, failCode);
        } else {
            log.warn("[{}] {} 原路退回第 {} 次失败（near-pay 退款单 {}，{}），下一轮换号再退", NAME, payOrderNo, before + 1,
                    refundNo, failCode);
        }
    }

    /** 失败过的号先逐个再问，都仍是失败才换新号 */
    private CollectionRefundPort.Result send(java.util.Map<String, Object> row, String payOrderNo,
            Function<AbnormalReturns.Attempt, CollectionRefundPort.Result> port) {
        int failed = failedReturns(row);
        java.util.List<String> failures = failed == 0 ? java.util.List.of() : DataScopeContext.executeWithoutScope(
                () -> payments.failedReturnOperators((String) col(row, "record_no")));
        return AbnormalReturns.send(payOrderNo, failures, AbnormalReturns.auto(payOrderNo, failed), port);
    }

    private static int failedReturns(java.util.Map<String, Object> row) {
        return ((Number) col(row, "failed_returns")).intValue();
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
                var r = send(row, payOrderNo, a -> refunds.refund((String) col(row, "store_no"),
                        AbnormalReturns.AUTO_OPERATOR, payOrderNo, amount, a.reason(), a.outRefundNo()));
                if ("SUCCEEDED".equals(r.status())) {
                    settlements.recordCollectionRefund(payOrderNo, r.refundNo(), amount,
                            OrderPaymentTimes.utc(r.succeededAt(), clock), null);
                    returned++;
                } else if ("FAILED".equals(r.status())) {
                    failed++;
                    failedOnce(row, payOrderNo, r.refundNo(), r.failCode());
                } else {
                    pending++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("[{}] {} 退回失败：{}", NAME, payOrderNo, e.toString());
            }
        }
        // 线上付的：单关了之后才付成功的退全额（订单改造 C7 / G4），店员先收过一部分的退多出的部分
        var lateOnline = online == null ? java.util.List.<java.util.Map<String, Object>>of()
                : DataScopeContext.executeWithoutScope(() -> payments.lateOnlinePayments(Math.max(1, limit)));
        for (var row : lateOnline) {
            String payOrderNo = (String) col(row, "pay_order_no");
            long amount = ((Number) col(row, "amount_minor")).longValue();
            try {
                var r = send(row, payOrderNo, a -> StoreOrderCollectionRefunds.result(online.refundLate(
                        (String) col(row, "biz_type"), payOrderNo, amount, a.outRefundNo(),
                        AbnormalReturns.AUTO_OPERATOR, a.reason())));
                if ("SUCCEEDED".equals(r.status())) {
                    settlements.recordLateOnlineReturn(payOrderNo, r.refundNo(), amount,
                            OrderPaymentTimes.utc(clock.instant()), null);
                    returned++;
                } else if ("FAILED".equals(r.status())) {
                    failed++;
                    failedOnce(row, payOrderNo, r.refundNo(), r.failCode());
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
        return failed > 0 ? JobResult.failed(detail, "near-pay 不可达或退款失败，下一轮会再试；明确失败满 "
                + OfflinePaymentMapper.LATE_AUTO_RETURN_LIMIT + " 次的转异常收款待办")
                : JobResult.ok(detail);
    }

    private static Object col(java.util.Map<String, Object> row, String name) {
        Object v = row.get(name);
        return v != null ? v : row.get(name.toUpperCase(Locale.ROOT));
    }
}
