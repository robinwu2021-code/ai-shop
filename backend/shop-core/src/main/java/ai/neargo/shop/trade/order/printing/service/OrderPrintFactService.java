package ai.neargo.shop.trade.order.printing.service;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentLifecycleService.ConfirmedPayment;

import java.util.*;

public interface OrderPrintFactService {
    /** 子单来源出的场景：支付小票、柜台收银小票、拣货单、配送交接单。 */
    Set<String> SCENES = Set.of("ORDER_PAID", "CASHIER_RECEIPT", "PICKING", "DELIVERY_HANDOVER");

    List<PrintFactRef> referencesByOrder(PrintScope scope, String orderNo);

    List<PrintFactRef> recordPaid(String orderNo, ConfirmedPayment confirmed);

    /** 门店零售单（POS）付清时的收银小票，须在交易事务内调用。 */
    PrintFactRef recordCashierReceipt(String orderNo, String subOrderNo, long receivableMinor,
            List<ai.neargo.shop.trade.order.printing.OrderPrintFactRecorder.CashierTender> tenders,
            java.time.Instant occurredAt);

    /** 商家开始备货时的拣货单，须在交易事务内调用。 */
    PrintFactRef recordPicking(String orderNo, String subOrderNo);

    /** 商家自配送发货时的配送交接单，须在交易事务内调用。 */
    PrintFactRef recordDeliveryHandover(String orderNo, String subOrderNo, String deliveryNo);

    PrintFactRef resolveReference(PrintSourceReference reference, PrintScope scope);

    PrintFact snapshot(PrintFactRef ref);

    PrintFactPage scan(PrintFactCursor cursor, int limit);

    PrintExecutionGuard executionGuard(PrintFactRef ref);

    void recordControl(
            String orderNo,
            String subOrderNo,
            String controlType,
            String controlFactNo,
            java.time.Instant occurredAt);
}
