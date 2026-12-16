package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.AbnormalPayment;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.service.AbnormalPaymentService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** {@link AbnormalPaymentService}：待办直接从付款记录算，没有自己的表；退回那一行（note RETURN）就是完成标记。 */
@Service
public class AbnormalPaymentServiceImpl implements AbnormalPaymentService {

    private final OfflinePaymentMapper payments;
    private final StoreOrderRefundMapper orderRefunds;
    private final StoreOrderSettlementService settlements;
    private final ObjectProvider<CollectionRefundPort> refunds;

    public AbnormalPaymentServiceImpl(OfflinePaymentMapper payments, StoreOrderRefundMapper orderRefunds,
            StoreOrderSettlementService settlements, ObjectProvider<CollectionRefundPort> refunds) {
        this.payments = payments;
        this.orderRefunds = orderRefunds;
        this.settlements = settlements;
        this.refunds = refunds;
    }

    @Override
    public List<Item> list(String entityNo, String storeNo, boolean done, int limit) {
        return DataScopeContext.executeWithoutScope(() -> payments.abnormalPayments(entityNo, storeNo, null, done, limit))
                .stream().map(p -> new Item(p.entityNo(), p.storeNo(), p.storeOrderNo(), p.payOrderNo(), p.reason(),
                        p.paidMinor(), p.returnMinor(), p.currency(), p.payChannel(), millis(p.receivedAt()),
                        p.refundNo(), millis(p.returnedAt()), p.returnedBy())).toList();
    }

    @Override
    public Result confirm(String entityNo, String storeNo, String payOrderNo, String operatorNo) {
        if (operatorNo == null || operatorNo.isBlank()) throw BizException.of(ErrorCode.PAY_REFUND_OPERATOR_REQUIRED);
        AbnormalPayment p = DataScopeContext.executeWithoutScope(
                () -> payments.abnormalPayments(entityNo, storeNo, payOrderNo, null, 1)).stream().findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        if (p.refundNo() != null) {
            return new Result(payOrderNo, p.refundNo(), "SUCCEEDED", p.returnMinor(), p.currency());
        }
        // 多收的那笔正被订单退款占着：等它有结果，否则分不清回来的是哪一笔
        if (p.returnMinor() <= 0 || DataScopeContext.executeWithoutScope(() -> orderRefunds.inFlight(p.recordNo())) > 0) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        var port = refunds.getIfAvailable();
        if (port == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        var r = port.refund(p.storeNo(), operatorNo, payOrderNo, p.returnMinor(), p.reason(), outRefundNo(payOrderNo));
        if ("SUCCEEDED".equals(r.status())) {
            settlements.recordCollectionReturn(payOrderNo, r.refundNo(), p.returnMinor(), r.succeededAt() == null
                    ? LocalDateTime.now()
                    : LocalDateTime.ofInstant(Instant.ofEpochMilli(r.succeededAt()), ZoneId.systemDefault()), operatorNo);
        }
        String status = "SUCCEEDED".equals(r.status()) || "FAILED".equals(r.status()) ? r.status() : "PROCESSING";
        return new Result(payOrderNo, r.refundNo(), status, p.returnMinor(), p.currency());
    }

    static String outRefundNo(String payOrderNo) {
        return "ABR" + IdempotencyScope.requestHash("ABNORMAL_RETURN_V1", payOrderNo).substring(0, 29)
                .toUpperCase(Locale.ROOT);
    }

    private static Long millis(LocalDateTime t) {
        return t == null ? null : t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
