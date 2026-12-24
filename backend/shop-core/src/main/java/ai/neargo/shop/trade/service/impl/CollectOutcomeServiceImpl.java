package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.payment.OfflineReceipt;
import ai.neargo.shop.trade.service.CollectOutcomeService;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.OfflineRecordService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService;
import java.util.List;
import org.springframework.stereotype.Service;

/** {@link CollectOutcomeService} 的实现：记录与单各用现成的读法，这里只拼。 */
@Service
public class CollectOutcomeServiceImpl implements CollectOutcomeService {

    private final OfflineRecordService records;
    private final StoreOrderService orders;

    public CollectOutcomeServiceImpl(OfflineRecordService records, StoreOrderService orders) {
        this.records = records;
        this.orders = orders;
    }

    @Override
    public Outcome outcome(Scope scope, String idempotencyKey, String storeOrderNo) {
        // 先读单、再查键：回「没记上」时，单的已收里不会已经含着这一笔
        OrderNow asked = order(scope, storeOrderNo);
        var found = records.byKey(scope, idempotencyKey).orElse(null);
        if (found == null) {
            if (storeOrderNo != null && asked == null) throw BizException.of(ErrorCode.NOT_FOUND);
            return new Outcome(State.NOT_RECORDED, null, asked);
        }
        var row = found.record();
        return new Outcome(OfflineReceipt.VOIDED.equals(row.status()) ? State.VOIDED : State.RECORDED,
                new Recorded(row.recordNo(), row.orderNo(), found.splitShareNo(), row.amountMinor(), row.currency(),
                        row.method(), row.receivedAt(), row.recordedAt(), row.status()),
                order(scope, row.orderNo()));
    }

    /** 本店的门店订单；没给单号、不是本店的、不归门店收款的都是空 */
    private OrderNow order(Scope scope, String storeOrderNo) {
        if (storeOrderNo == null) return null;
        return orders.amounts(List.of(storeOrderNo)).stream()
                .filter(o -> scope.entityNo().equals(o.entityNo()) && scope.storeNo().equals(o.storeNo()))
                .findFirst()
                .map(o -> new OrderNow(o.storeOrderNo(), o.status(), o.currency(), o.totalMinor(), o.paidMinor(),
                        o.refundedMinor()))
                .orElse(null);
    }
}
