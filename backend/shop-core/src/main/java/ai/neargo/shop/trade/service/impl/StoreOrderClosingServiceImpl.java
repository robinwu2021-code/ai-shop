package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Actor;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Closing;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Receipt;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.StoreOrderReceiptMapper;
import ai.neargo.shop.trade.mapper.StoreOrderReceiptMapper.ReceiptRow;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.transition.Aggregate;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.StoreOrderClosingService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** 见 {@link StoreOrderClosingService}。付清、取消看状态流水；流水的付清那行只记系统，收款的人从收款行取。 */
@Service
public class StoreOrderClosingServiceImpl implements StoreOrderClosingService {

    private static final List<String> PAID_EVENTS = List.of(OrderEvent.PAID.name(), OrderEvent.PAY_CONFIRMED.name());
    /** 现金整笔退过的原行是 {@code REVERSED}，钱收过，也算 */
    private static final Set<String> COUNTED = Set.of(Status.CONFIRMED, Status.REVERSED);
    private static final String OF_STORE = "SELECT 1 FROM ord_store_order o WHERE o.tenant_no=ord_status_log.tenant_no"
            + " AND o.store_order_no=ord_status_log.sub_order_no AND o.entity_no={0} AND o.store_no={1}";

    private final OrderStatusLogMapper logs;
    private final StoreOrderReceiptMapper payments;

    public StoreOrderClosingServiceImpl(OrderStatusLogMapper logs, StoreOrderReceiptMapper payments) {
        this.logs = logs;
        this.payments = payments;
    }

    @Override
    public List<Closing> closings(String entityNo, String storeNo, List<String> storeOrderNos) {
        if (storeOrderNos == null || storeOrderNos.isEmpty()) return List.of();
        if (storeOrderNos.size() > IndustryStoreOrderPort.CLOSINGS_MAX) throw BizException.of(ErrorCode.BAD_REQUEST);
        return DataScopeContext.executeWithoutScope(() -> {
            var ends = ends(entityNo, storeNo, storeOrderNos);
            var paid = ends.stream().filter(StoreOrderClosingServiceImpl::paid).map(OrdStatusLog::getSubOrderNo).toList();
            var receipts = paid.isEmpty() ? Map.<String, List<Receipt>>of() : receipts(entityNo, storeNo, paid);
            return ends.stream().map(end -> closing(end, receipts.getOrDefault(end.getSubOrderNo(), List.of())))
                    .toList();
        });
    }

    /** 每张单第一次付清或取消的那行：付清后再退单、拒单的，仍算付清 */
    private Collection<OrdStatusLog> ends(String entityNo, String storeNo, List<String> storeOrderNos) {
        var first = new LinkedHashMap<String, OrdStatusLog>();
        logs.selectList(Wrappers.<OrdStatusLog>lambdaQuery().in(OrdStatusLog::getSubOrderNo, storeOrderNos)
                .eq(OrdStatusLog::getAggregateType, Aggregate.ORDER.name())
                .and(w -> w.in(OrdStatusLog::getEvent, PAID_EVENTS).or()
                        .eq(OrdStatusLog::getStatus, OrdSubOrder.CANCELLED))
                .exists(OF_STORE, entityNo, storeNo).orderByAsc(OrdStatusLog::getId))
                .forEach(row -> first.putIfAbsent(row.getSubOrderNo(), row));
        return first.values();
    }

    private Map<String, List<Receipt>> receipts(String entityNo, String storeNo, List<String> storeOrderNos) {
        return Stream.concat(payments.receipts(entityNo, storeNo, storeOrderNos).stream(),
                        payments.groupReceipts(entityNo, storeNo, storeOrderNos).stream())
                .filter(StoreOrderClosingServiceImpl::counted)
                .sorted(Comparator.comparing(StoreOrderClosingServiceImpl::at).thenComparing(ReceiptRow::createdAt))
                .collect(Collectors.groupingBy(ReceiptRow::storeOrderNo,
                        Collectors.mapping(StoreOrderClosingServiceImpl::receipt, Collectors.toList())));
    }

    /** 算进这张单的钱：作废的、没记进订单的、整笔重复或晚到的不算；没有请求摘要的线下行不算，其中线上单的当面收款另查 */
    private static boolean counted(ReceiptRow row) {
        return row.recordNo() != null && COUNTED.contains(row.status())
                && !StoreOrderReceipts.NOT_FOR_THIS_ORDER.contains(Objects.requireNonNullElse(row.exceptionReason(), ""))
                && (!Source.OFFLINE.equals(row.source()) || row.entered() == 1);
    }

    private static long at(ReceiptRow row) {
        return StoreSaleDetail.paidAt(row.attemptPaidAt(), row.receivedAt(), row.createdAt());
    }

    private static Closing closing(OrdStatusLog end, List<Receipt> receipts) {
        if (paid(end)) {
            return new Closing(end.getSubOrderNo(), Closing.PAID, end.getAt(),
                    receipts.isEmpty() ? null : receipts.getLast().actor(), null, receipts);
        }
        return new Closing(end.getSubOrderNo(), Closing.CANCELLED, end.getAt(), canceller(end), end.getLabel(),
                List.of());
    }

    private static boolean paid(OrdStatusLog end) {
        return PAID_EVENTS.contains(end.getEvent());
    }

    private static Actor canceller(OrdStatusLog end) {
        return switch (end.getOperatorType()) {
            case OrdStatusLog.BY_MERCHANT -> staff(end.getOperatorNo());
            case OrdStatusLog.BY_USER -> new Actor(Actor.CUSTOMER, null);
            case OrdStatusLog.BY_SYSTEM -> new Actor(Actor.SYSTEM, null);
            default -> null;
        };
    }

    private static Receipt receipt(ReceiptRow row) {
        boolean offline = Source.OFFLINE.equals(row.source());
        String method = row.method() == null || row.method().isBlank() ? row.payChannel() : row.method();
        return new Receipt(offline ? OfflineReceiptCodes.shownMethod(method) : method, row.amountMinor(), row.currency(),
                at(row), collector(row));
    }

    private static Actor collector(ReceiptRow row) {
        boolean byCustomer = Source.ONLINE.equals(row.source()) || CollectionEntry.COLLECT_STANDEE.equals(row.payEntry());
        return byCustomer ? new Actor(Actor.CUSTOMER, null) : staff(row.operatorNo());
    }

    /** 行业的定时任务也走店员入口，操作人写 {@code SYSTEM} */
    private static Actor staff(String no) {
        if (no == null || no.isBlank()) return null;
        return Actor.SYSTEM.equals(no) ? new Actor(Actor.SYSTEM, null) : new Actor(Actor.STAFF, no);
    }
}
