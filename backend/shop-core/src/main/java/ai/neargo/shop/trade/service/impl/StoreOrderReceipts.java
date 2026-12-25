package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Operation;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Payment;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Receipt;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.StoreOrderReceiptMapper;
import ai.neargo.shop.trade.mapper.StoreOrderReceiptMapper.ReceiptRow;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.AbnormalReason;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.payment.StoreReceiptStatus;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** 订单详情的全部收款（TDD-Pocket只读数据补充 §7.3）。调用方已核过这张单属于本店 */
@Component
public class StoreOrderReceipts {

    /** 整笔都不算这张单的钱 */
    static final Set<String> NOT_FOR_THIS_ORDER = Set.of(AbnormalReason.LATE, AbnormalReason.DUPLICATE);

    private final StoreOrderReceiptMapper receipts;
    private final StoreCalendars calendars;
    private final MerchantQueryPort merchants;

    public StoreOrderReceipts(StoreOrderReceiptMapper receipts, StoreCalendars calendars, MerchantQueryPort merchants) {
        this.receipts = receipts;
        this.calendars = calendars;
        this.merchants = merchants;
    }

    public List<Receipt> of(OrdSubOrder sub) {
        var rows = DataScopeContext.executeWithoutScope(
                () -> receipts.receipts(sub.getEntityNo(), sub.getStoreNo(), List.of(sub.getStoreOrderNo())));
        if (rows.isEmpty()) return List.of();
        var names = names(sub.getEntityNo(), rows.stream().map(ReceiptRow::operatorNo));
        var calendar = calendars.of(sub.getEntityNo());
        var now = Instant.now();
        boolean open = !OrdSubOrder.PAID.contains(sub.getStatus());
        return rows.stream().map(r -> {
            boolean voidable = open && r.entered() == 1 && Status.CONFIRMED.equals(r.status())
                    && OfflineRecordServiceImpl.changeable(r.createdAt(), now, calendar);
            return new Receipt(r.recordNo(), r.source(),
                    Source.OFFLINE.equals(r.source()) ? OfflineReceiptCodes.shownMethod(r.method()) : r.method(),
                    r.payChannel(), r.payEntry(), r.payOrderNo(), r.amountMinor(), r.currency(), status(r),
                    r.exceptionReason(), Status.REVERSED.equals(r.status()) ? r.amountMinor() : r.refundedMinor(),
                    r.returnedMinor(), StoreSaleDetail.paidAt(r.attemptPaidAt(), r.receivedAt(), r.createdAt()),
                    r.operatorNo(), r.operatorNo() == null ? null : names.get(r.operatorNo()), voidable, r.version());
        }).sorted(Comparator.comparing(Receipt::at)).toList();
    }

    record Named(List<Payment> payments, List<Operation> operations) { }

    /** 付款明细与操作纪录补上人的姓名，合在一起只查一次 */
    Named named(String entityNo, List<Payment> payments, List<Operation> operations) {
        var names = names(entityNo, Stream.concat(
                payments.stream().flatMap(p -> Stream.of(p.confirmedBy(), p.operatorNo()).filter(Objects::nonNull)),
                operations.stream().map(StoreOrderReceipts::staffNo)));
        return new Named(payments.stream().map(p -> p.named(names)).toList(),
                operations.stream().map(o -> staffNo(o) == null ? o : o.named(names.get(staffNo(o)))).toList());
    }

    /** 店里的人做的才有。柜台单的行没有 {@code operatorType}，都是店里做的 */
    private static String staffNo(Operation o) {
        return o.operatorType() == null || OrdStatusLog.BY_MERCHANT.equals(o.operatorType()) ? o.operatorNo() : null;
    }

    private Map<String, String> names(String entityNo, Stream<String> operatorNos) {
        var operators = operatorNos.filter(Objects::nonNull).collect(Collectors.toSet());
        return operators.isEmpty() ? Map.of() : merchants.staffDisplayNames(entityNo, operators);
    }

    private static StoreReceiptStatus status(ReceiptRow r) {
        if (Status.CANCELLED.equals(r.status())) return StoreReceiptStatus.VOIDED;
        if (Status.REVERSED.equals(r.status())) return StoreReceiptStatus.REFUNDED;
        if (StoreSaleDetail.EXCEPTIONAL.contains(Objects.requireNonNullElse(r.attemptStatus(), ""))
                || NOT_FOR_THIS_ORDER.contains(Objects.requireNonNullElse(r.exceptionReason(), ""))) {
            return r.returnedMinor() > 0 || StoreSaleDetail.RETURNED.equals(r.attemptStatus())
                    ? StoreReceiptStatus.RETURNED : StoreReceiptStatus.ABNORMAL;
        }
        if (r.refundedMinor() == 0) return StoreReceiptStatus.RECEIVED;
        return r.refundedMinor() + r.returnedMinor() < r.amountMinor() ? StoreReceiptStatus.PARTIAL_REFUNDED
                : StoreReceiptStatus.REFUNDED;
    }
}
