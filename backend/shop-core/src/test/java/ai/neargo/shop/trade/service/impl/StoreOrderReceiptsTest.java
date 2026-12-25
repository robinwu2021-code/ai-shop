package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Operation;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Payment;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Receipt;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.AbnormalReason;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.payment.StoreReceiptStatus;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 一张门店订单收过的每一笔（TDD-Pocket只读数据补充 §7.3），直接跑 SQL */
class StoreOrderReceiptsTest {

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    private final QuotedSaleTables db = new QuotedSaleTables();
    private StoreOrderReceipts receipts;

    @BeforeEach
    void wire() {
        var calendars = mock(StoreCalendars.class);
        when(calendars.of("E1")).thenReturn(new BusinessCalendar(ZoneId.of("Asia/Taipei"), Clock.systemUTC()));
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.staffDisplayNames(eq("E1"), any())).thenReturn(Map.of("SF-1", "阿明"));
        receipts = new StoreOrderReceipts(db.receipts, calendars, merchants);
    }

    /** 现金、外接刷卡机、收款终端刷卡、储值各一笔：方式分得开，收款人都有 */
    @Test
    void everyReceiptSaysHowMuchHowAndByWhom() {
        offline("R1", "CASH", 100, 1);
        offline("R2", "CARD", 200, 2);
        collected("R3", "PO-3", 300, 3, "SUCCEEDED");
        row("R4", Source.STORE_COLLECT, "STORED_VALUE", "SV-1", 400, Purpose.PAY, null, null, "SF-1", 4);
        offline("X1", "CASH", 900, 1);
        db.sql.update("UPDATE ord_payment SET store_order_no='SO2' WHERE record_no='X1'");

        var all = of(OrdSubOrder.WAIT_PAY);
        assertThat(all).extracting(Receipt::recordNo, Receipt::source, Receipt::paymentMethod, Receipt::amountMinor, Receipt::at)
                .containsExactly(tuple("R1", Source.OFFLINE, "CASH", 100L, at(1)),
                        tuple("R2", Source.OFFLINE, "EXTERNAL_POS", 200L, at(2)),
                        tuple("R3", Source.STORE_COLLECT, "CARD", 300L, at(3)),
                        tuple("R4", Source.STORE_COLLECT, "STORED_VALUE", 400L, at(4)));
        assertThat(all).allSatisfy(r -> assertThat(r).returns("SF-1", Receipt::operatorNo).returns("阿明", Receipt::operatorName)
                .returns(StoreReceiptStatus.RECEIVED, Receipt::status).returns("TWD", Receipt::currency));
        assertThat(all.get(2)).returns("PO-3", Receipt::payOrderNo).returns("TERMINAL_READER", Receipt::payEntry);
    }

    /** 与作废接口同一条件：店员记的、没作废、单还没付清、在期限内 */
    @Test
    void onlyWhatTheVoidEndpointAcceptsIsVoidable() {
        offline("R1", "CASH", 100, 1);
        offline("R2", "CASH", 200, 2);
        db.sql.update("UPDATE ord_payment SET status=? WHERE record_no='R2'", Status.CANCELLED);
        offline("R3", "CASH", 300, 3);
        db.sql.update("UPDATE ord_payment SET created_at=? WHERE record_no='R3'",
                LocalDateTime.now().minusDays(33));
        collected("R4", "PO-4", 400, 4, "SUCCEEDED");

        assertThat(of(OrdSubOrder.WAIT_PAY)).filteredOn(Receipt::voidable).extracting(Receipt::recordNo).containsExactly("R1");
        assertThat(of(OrdSubOrder.COMPLETED)).noneMatch(Receipt::voidable);
        assertThat(of(OrdSubOrder.WAIT_PAY).get(1)).returns(StoreReceiptStatus.VOIDED, Receipt::status);
    }

    @Test
    void refundsAreCountedOnTheReceiptTheyCameFrom() {
        collected("R1", "PO-1", 100, 1, "SUCCEEDED");
        paidBack("B1", "R1", 40, RefundKind.REFUND);
        collected("R2", "PO-2", 100, 2, "SUCCEEDED");
        paidBack("B2", "R2", 60, RefundKind.REFUND);
        paidBack("B3", "R2", 40, RefundKind.REFUND);
        offline("R3", "CASH", 100, 3);
        db.sql.update("UPDATE ord_payment SET status=? WHERE record_no='R3'", Status.REVERSED);
        row("B4", Source.OFFLINE, "CASH", null, -100, Purpose.PAY, "R3", null, "SF-1", 4);

        assertThat(of(OrdSubOrder.COMPLETED)).extracting(Receipt::recordNo, Receipt::status, Receipt::refundedMinor)
                .containsExactly(tuple("R1", StoreReceiptStatus.PARTIAL_REFUNDED, 40L),
                        tuple("R2", StoreReceiptStatus.REFUNDED, 100L), tuple("R3", StoreReceiptStatus.REFUNDED, 100L));
    }

    /** 重复付的整笔不算这张单的；多收的只有超出的部分不算；核对不过、没记进订单的刷卡也列出来 */
    @Test
    void moneyThatIsNotForTheOrderIsMarked() {
        collected("R1", "PO-1", 100, 1, "SUCCEEDED");
        abnormal("R1", AbnormalReason.DUPLICATE);
        collected("R2", "PO-2", 100, 2, "SUCCEEDED");
        abnormal("R2", AbnormalReason.LATE);
        paidBack("B2", "R2", 100, RefundKind.RETURN);
        collected("R3", "PO-3", 100, 3, "SUCCEEDED");
        abnormal("R3", AbnormalReason.AMOUNT_MISMATCH);
        paidBack("B3", "R3", 30, RefundKind.RETURN);
        attempt("PO-5", 500, 5, "EXCEPTION");
        attempt("PO-6", 600, 6, "RETURNED");

        assertThat(of(OrdSubOrder.COMPLETED))
                .extracting(Receipt::payOrderNo, Receipt::status, Receipt::refundedMinor, Receipt::returnedMinor)
                .containsExactly(tuple("PO-1", StoreReceiptStatus.ABNORMAL, 0L, 0L),
                        tuple("PO-2", StoreReceiptStatus.RETURNED, 0L, 100L),
                        tuple("PO-3", StoreReceiptStatus.RECEIVED, 0L, 30L),
                        tuple("PO-5", StoreReceiptStatus.ABNORMAL, 0L, 0L),
                        tuple("PO-6", StoreReceiptStatus.RETURNED, 0L, 600L));
    }

    /** 付款明细的收款人与上面同一口径：手记的是记账的人，终端刷卡是发起的人；确认人仍只有手记的有 */
    @Test
    void paymentLinesNameTheSameCollector() {
        offline("R1", "CASH", 100, 1);
        collected("R2", "PO-2", 200, 2, "SUCCEEDED");
        var lines = detail().payments(sale());

        assertThat(receipts.named("E1", lines, List.of()).payments())
                .extracting(Payment::kind, Payment::operatorNo, Payment::operatorName, Payment::confirmedBy,
                        Payment::confirmedByName, Payment::refundRoute)
                .containsExactly(tuple("OFFLINE", "SF-1", "阿明", "SF-1", "阿明", "CASH"),
                        tuple("ONLINE", "SF-1", "阿明", null, null, "ORIGINAL"));
    }

    /**
     * 操作纪录的「收款成功」与付款明细同一个人（TDD-收银读端补字段与小修 §2.18）；顾客扫立牌、没有店员在场的付款链接
     * 没有操作人；退款仍是办退款的人；异常收款是系统核对出来的，没有人
     */
    @Test
    void theCollectedLineSaysWhoStartedIt() {
        offline("R1", "CASH", 100, 1);
        collected("R2", "PO-2", 200, 2, "SUCCEEDED");
        collected("R3", "PO-3", 300, 3, "SUCCEEDED");
        startedBy("PO-3", CollectionEntry.BY_STANDEE);
        collected("R4", "PO-4", 400, 4, "SUCCEEDED");
        startedBy("PO-4", CollectionEntry.UNATTENDED);
        collected("R5", "PO-5", 500, 5, "EXCEPTION");
        paidBack("B2", "R2", 200, RefundKind.REFUND);

        assertThat(receipts.named("E1", List.of(), detail().operations(sale())).operations())
                .extracting(Operation::action, Operation::operatorNo, Operation::operatorName)
                .containsExactly(tuple("SALE_PAID", "SF-1", "阿明"), tuple("SALE_PAID", "SF-1", "阿明"),
                        tuple("SALE_PAID", null, null), tuple("SALE_PAID", null, null),
                        tuple("SALE_PAYMENT_EXCEPTION", null, null), tuple("SALE_REFUNDED", "SF-2", null));
    }

    @Test
    void anUnpaidOrderHasNone() {
        attempt("PO-1", 100, 1, "WAITING");
        assertThat(of(OrdSubOrder.WAIT_PAY)).isEmpty();
    }

    // ------------------------------------------------------------------ 夹具

    private StoreSaleDetail detail() {
        return new StoreSaleDetail(db.payments, new StaticListableBeanFactory().getBeanProvider(InvoicePort.class));
    }

    private static OrdSubOrder sale() {
        var sub = new OrdSubOrder();
        sub.setTenantNo("MAIN");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setStoreOrderNo("SO1");
        return sub;
    }

    private void startedBy(String payOrderNo, String operatorNo) {
        db.sql.update("UPDATE ord_terminal_payment SET operator_no=? WHERE pay_order_no=?", operatorNo, payOrderNo);
    }

    private List<Receipt> of(String status) {
        var sub = new OrdSubOrder();
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setStoreOrderNo("SO1");
        sub.setStatus(status);
        return receipts.of(sub);
    }

    private void offline(String no, String method, long amount, int minutes) {
        row(no, Source.OFFLINE, method, null, amount, Purpose.PAY, null, null, "SF-1", minutes);
        db.sql.update("UPDATE ord_payment SET offline_request_hash='H' WHERE record_no=?", no);
    }

    /** 收款行不写收款人，发起的人在收款尝试上 */
    private void collected(String no, String payOrderNo, long amount, int minutes, String attempt) {
        row(no, Source.STORE_COLLECT, null, payOrderNo, amount, Purpose.PAY, null, null, null, minutes);
        attempt(payOrderNo, amount, minutes, attempt);
    }

    private void attempt(String payOrderNo, long amount, int minutes, String status) {
        db.sql.update("INSERT INTO ord_terminal_payment(attempt_no,entity_no,store_no,store_order_no,pay_order_no,entry,"
                + "amount_minor,paid_minor,currency,payment_method,status,operator_no,paid_at,created_at,idem_key,request_sha256,expire_at)"
                + " VALUES(?,'E1','S1','SO1',?,'TERMINAL_READER',?,?,'TWD','CARD',?,'SF-1',?,?,?,'H',CURRENT_TIMESTAMP)", "A-" + payOrderNo, payOrderNo,
                amount, amount, status, local(minutes), local(minutes), payOrderNo);
    }

    private void abnormal(String no, String reason) {
        db.sql.update("UPDATE ord_payment SET exception_reason=? WHERE record_no=?", reason, no);
    }

    private void paidBack(String no, String corrects, long amount, String kind) {
        row(no, Source.STORE_COLLECT, null, null, -amount, Purpose.REFUND, corrects, kind, "SF-2", 9);
    }

    private void row(String no, String source, String method, String payOrderNo, long amount, String purpose,
                     String corrects, String note, String by, int minutes) {
        db.sql.update("INSERT INTO ord_payment(record_no,entity_no,store_no,store_order_no,source,method,pay_order_no,"
                + "amount_minor,currency,purpose,corrects_record_no,note,status,recorded_by,received_at,created_at)"
                + " VALUES(?,'E1','S1','SO1',?,?,?,?,'TWD',?,?,?,?,?,?,?)", no, source, method, payOrderNo, amount, purpose,
                corrects, note, Status.CONFIRMED, by,
                LocalDateTime.ofInstant(moment(minutes), ZoneOffset.UTC), local(minutes));
    }

    private static Instant moment(int minutes) {
        return NOW.minusSeconds(3600).plusSeconds(minutes * 60L);
    }

    private static long at(int minutes) {
        return moment(minutes).toEpochMilli();
    }

    private static LocalDateTime local(int minutes) {
        return LocalDateTime.ofInstant(moment(minutes), ZoneId.systemDefault());
    }
}
