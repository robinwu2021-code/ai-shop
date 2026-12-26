package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.service.CollectionEntry;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Only for an already authorized STORE_SALE. Its lifecycle is recorded in the trade journal. */
@Component
public class StoreSaleDetail {
    private final OfflinePaymentMapper journal;
    private final ObjectProvider<InvoicePort> invoices;

    public StoreSaleDetail(OfflinePaymentMapper journal, ObjectProvider<InvoicePort> invoices) {
        this.journal = journal;
        this.invoices = invoices;
    }

    /** 异常收款（B5）：挂上但核对不过、或根本没挂上的终端收款 */
    static final String PAYMENT_EXCEPTION = "PAYMENT_EXCEPTION";
    /** 异常收款整笔退回顾客（B5） */
    static final String EXCEPTION_RETURNED = "EXCEPTION_RETURNED";
    /** 终端收款尝试的状态：异常收款已退回 */
    static final String RETURNED = "RETURNED";
    static final Set<String> EXCEPTIONAL = Set.of("EXCEPTION", RETURNED);

    /** 服务端本地时间的列：建单、建行、终端收款尝试表 */
    private static long local(LocalDateTime at) {
        return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    /** 流水那一行的时刻：实收时间，旧行没有的用建行时间 */
    private static long moment(LocalDateTime receivedAt, LocalDateTime createdAt) {
        return receivedAt == null ? local(createdAt) : OrderPaymentTimes.instant(receivedAt).toEpochMilli();
    }

    /** 一笔收款的付款时间：终端回查的时间优先，见 {@link OfflinePaymentMapper.SalePayment} */
    static long paidAt(LocalDateTime attemptPaidAt, LocalDateTime receivedAt, LocalDateTime createdAt) {
        return attemptPaidAt != null ? local(attemptPaidAt) : moment(receivedAt, createdAt);
    }

    public List<MerchantOrderFullVO.Operation> operations(OrdSubOrder sub) {
        var result = new ArrayList<MerchantOrderFullVO.Operation>();
        if (sub.getCreatedAt() != null) {
            result.add(operation(local(sub.getCreatedAt()), "CREATED", OrdSubOrder.WAIT_PAY, OrderLogAction.SALE_CREATED, null));
        }
        for (var line : journal.storeSaleEvents(sub.getTenantNo(), sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo())) {
            boolean refund = Purpose.REFUND.equals(line.purpose()) || line.amountMinor() < 0;
            String event;
            OrderLogAction action;
            String operatorNo = line.actor();
            if (refund && RefundKind.RETURN.equals(line.note())) {
                event = EXCEPTION_RETURNED;
                action = OrderLogAction.SALE_EXCEPTION_RETURNED;
            } else if (refund) {
                event = "REFUND_SUCCEEDED";
                action = OrderLogAction.SALE_REFUNDED;
            } else if (line.attemptStatus() != null && EXCEPTIONAL.contains(line.attemptStatus())) {
                event = PAYMENT_EXCEPTION;
                action = OrderLogAction.SALE_PAYMENT_EXCEPTION;
            } else {
                event = "PAYMENT_SUCCEEDED";
                action = OrderLogAction.SALE_PAID;
                if (operatorNo == null) operatorNo = CollectionEntry.staffOf(line.startedBy());
            }
            result.add(operation(moment(line.receivedAt(), line.createdAt()), event, null, action, operatorNo));
        }
        // 核对不过、没挂进流水的异常收款：钱不在订单上，也要列出来（B5 退回后再列一笔退回）
        for (var x : journal.storeSaleExceptions(sub.getTenantNo(), sub.getEntityNo(), sub.getStoreNo(),
                sub.getStoreOrderNo())) {
            result.add(operation(local(x.paidAt()), PAYMENT_EXCEPTION, null, OrderLogAction.SALE_PAYMENT_EXCEPTION, null));
            if (RETURNED.equals(x.status()) && x.settledAt() != null) {
                result.add(operation(local(x.settledAt()), EXCEPTION_RETURNED, null, OrderLogAction.SALE_EXCEPTION_RETURNED, null));
            }
        }
        // 收款时间只到秒、建单到毫秒：按秒比，同一秒内保持上面放进来的先后（先建单，再按流水号）
        result.sort(Comparator.comparingLong(operation -> operation.at() / 1000));
        return List.copyOf(result);
    }

    private static MerchantOrderFullVO.Operation operation(long at, String event, String status, OrderLogAction action,
                                                           String operatorNo) {
        var note = action.note();
        return new MerchantOrderFullVO.Operation(at, event, null, status, note.label(), null, operatorNo,
                action.name(), note.params(), null);
    }

    /** 付款明细：每笔已入账的收款一行；线上的给渠道与实际付款方式，线下的渠道记 OFFLINE、方式用对外的词。异常收款不算（见 {@link #operations}） */
    public List<MerchantOrderFullVO.Payment> payments(OrdSubOrder sub) {
        return journal.storeSalePayments(sub.getTenantNo(), sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo())
                .stream().map(p -> {
                    boolean offline = p.payOrderNo() == null;
                    return new MerchantOrderFullVO.Payment(offline ? "OFFLINE" : "ONLINE",
                            offline ? ai.neargo.shop.common.PayChannels.OFFLINE : p.payChannel(), p.amountMinor(),
                            paidAt(p.attemptPaidAt(), p.receivedAt(), p.createdAt()), p.channelTradeNo(),
                            sub.getStoreOrderNo(), offline ? p.actor() : null, null,
                            offline ? OfflineReceiptCodes.shownMethod(p.paymentMethod()) : p.paymentMethod(), p.payEntry(), p.refundRoute(),
                            p.operatorNo(), null);
                }).sorted(Comparator.comparing(MerchantOrderFullVO.Payment::at)).toList();
    }

    /** 顾客线上付的那一笔实际用什么付的；没记过（旧单、支付侧没给）为空 */
    String onlineMethod(OrdSubOrder sub) {
        return journal.onlineMethod(sub.getStoreOrderNo());
    }

    public MerchantOrderFullVO.Invoice invoice(OrdSubOrder sub) {
        var port = invoices.getIfAvailable();
        if (port == null) return null;
        var scope = new InvoicePort.Scope(sub.getTenantNo(), sub.getEntityNo(), sub.getStoreNo(), null);
        return port.activeOf(scope, "SUB_ORDER", sub.getStoreOrderNo())
                .map(i -> new MerchantOrderFullVO.Invoice(null, i.status(), null, null,
                        i.fiscalNumber() == null ? i.invoiceNo() : i.fiscalNumber(), null, i.totalMinor()))
                .orElse(null);
    }
}
