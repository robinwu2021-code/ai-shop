package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.AbnormalPayment;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.GroupOrders;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.payment.AbnormalReturns;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.service.AbnormalPaymentService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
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
        return rows(entityNo, storeNo, null, done, limit).stream()
                .map(p -> new Item(p.entityNo(), p.storeNo(), p.storeOrderNo(), p.payOrderNo(), p.reason(),
                        p.paidMinor(), p.returnMinor(), p.currency(), p.payChannel(), millis(p.receivedAt()),
                        p.refundNo(), millis(p.returnedAt()), p.returnedBy())).toList();
    }

    @Override
    public Result confirm(String entityNo, String storeNo, String payOrderNo, String operatorNo) {
        if (operatorNo == null || operatorNo.isBlank()) throw BizException.of(ErrorCode.PAY_REFUND_OPERATOR_REQUIRED);
        AbnormalPayment p = rows(entityNo, storeNo, payOrderNo, null, 1).stream().findFirst()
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
        List<String> failures = p.failedReturns() == 0 ? List.of()
                : DataScopeContext.executeWithoutScope(() -> payments.failedReturnOperators(p.recordNo()));
        var r = AbnormalReturns.send(payOrderNo, failures,
                AbnormalReturns.manual(payOrderNo, p.failedReturns(), p.reason()),
                a -> Source.ONLINE.equals(p.source())
                        ? port.refundLateOnline(p.bizType(), payOrderNo, p.returnMinor(), a.outRefundNo(), operatorNo,
                                a.reason())
                        : port.refund(p.storeNo(), operatorNo, payOrderNo, p.returnMinor(), a.reason(), a.outRefundNo()));
        if ("SUCCEEDED".equals(r.status())) record(payOrderNo, p, r, operatorNo);
        // 失败是终局：记下这一笔，下次确认换新的退款号；拿原号再发只会一直回这笔失败的
        if ("FAILED".equals(r.status())) {
            String refundNo = r.refundNo();
            DataScopeContext.executeWithoutScope(() -> payments.recordFailedReturn(p.recordNo(), p.failedReturns(), refundNo,
                    r.failCode(), operatorNo, LocalDateTime.now().toString()));
        }
        String status = "SUCCEEDED".equals(r.status()) || "FAILED".equals(r.status()) ? r.status() : "PROCESSING";
        return new Result(payOrderNo, r.refundNo(), status, p.returnMinor(), p.currency());
    }

    private void record(String payOrderNo, AbnormalPayment p, CollectionRefundPort.Result r, String operatorNo) {
        LocalDateTime at = r.succeededAt() == null ? LocalDateTime.now()
                : LocalDateTime.ofInstant(Instant.ofEpochMilli(r.succeededAt()), ZoneId.systemDefault());
        if (Source.ONLINE.equals(p.source())) {
            settlements.recordLateOnlineReturn(payOrderNo, r.refundNo(), p.returnMinor(), at, operatorNo);
        } else {
            settlements.recordCollectionReturn(payOrderNo, r.refundNo(), p.returnMinor(), at, operatorNo);
        }
    }

    /** 运营端（不带商家）按登录人的数据域给，范围取自所属订单；商家端已经限定本店 */
    private List<AbnormalPayment> rows(String entityNo, String storeNo, String payOrderNo, Boolean done, int limit) {
        if (entityNo == null) {
            return wholeGroups(payments.abnormalPayments(null, storeNo, payOrderNo, done, limit), null, null);
        }
        return DataScopeContext.executeWithoutScope(() -> wholeGroups(
                payments.abnormalPayments(entityNo, storeNo, payOrderNo, done, limit), entityNo, storeNo));
    }

    /** 去掉看不全的合并付款：那一行记的是几家店合计的钱，只看得到其中一家的人不能看、也不能退 */
    private List<AbnormalPayment> wholeGroups(List<AbnormalPayment> found, String entityNo, String storeNo) {
        var groups = found.stream().filter(p -> Source.ONLINE.equals(p.source())).map(AbnormalPayment::payGroupNo)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (groups.isEmpty()) return found;
        var visible = Set.copyOf(payments.groupOrders(groups, entityNo, storeNo));
        var hidden = DataScopeContext.executeWithoutScope(() -> payments.groupOrders(groups, null, null)).stream()
                .filter(g -> !visible.contains(g)).map(GroupOrders::payGroupNo).collect(Collectors.toSet());
        return found.stream()
                .filter(p -> !Source.ONLINE.equals(p.source()) || !hidden.contains(p.payGroupNo())).toList();
    }

    private static Long millis(LocalDateTime t) {
        return t == null ? null : t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
