package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Operation;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Payment;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.SaleEvent;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.SaleException;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.SalePayment;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 柜台单详情的付款明细（TDD-线上单当面收款与备注取消 §2.9） */
class StoreSalePaymentsTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 23, 10, 0);

    @Test
    @DisplayName("线下收款带出方式，用对外的词；线上收款的方式原样")
    void offlinePaymentsSayHowTheyWerePaid() {
        var sub = new OrdSubOrder();
        sub.setTenantNo("MAIN");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setStoreOrderNo("OS1");
        var journal = mock(OfflinePaymentMapper.class);
        when(journal.storeSalePayments("MAIN", "E1", "S1", "OS1")).thenReturn(List.of(
                offline("CASH"), offline("TRANSFER"), offline("CARD"), offline("OTHER"), offline(null),
                new SalePayment("PO1", "ECPAY", 100, null, AT, AT, null, "CARD", "T1", null, "TERMINAL", "SF-1")));

        var payments = new StoreSaleDetail(journal, new StaticListableBeanFactory().getBeanProvider(InvoicePort.class))
                .payments(sub);

        assertThat(payments).extracting(Payment::kind, Payment::paymentMethod).containsExactly(
                tuple("OFFLINE", "CASH"), tuple("OFFLINE", "BANK_TRANSFER"), tuple("OFFLINE", "EXTERNAL_POS"),
                tuple("OFFLINE", "OTHER"), tuple("OFFLINE", null), tuple("ONLINE", "CARD"));
        // 刷卡机收款带发起的店员，但他不是「确认人」
        assertThat(payments.getLast()).returns("SF-1", Payment::operatorNo).returns(null, Payment::confirmedBy);
    }

    /** 流水的实收时间存 UTC，建单、建行与终端尝试表的时间是服务端本地时间：换算后同一刻的都得是同一刻 */
    @Test
    @DisplayName("订单动态与付款明细里，各列按自己的存法换算，先后不乱")
    void everyTimeIsReadTheWayItWasStored() {
        var sub = new OrdSubOrder();
        sub.setTenantNo("MAIN");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setStoreOrderNo("OS1");
        sub.setCreatedAt(local(0));
        var journal = mock(OfflinePaymentMapper.class);
        when(journal.storeSaleEvents("MAIN", "E1", "S1", "OS1")).thenReturn(List.of(
                new SaleEvent("PAY", 100, utc(2), local(9), "U1", null, null, null),
                new SaleEvent("PAY", 100, null, local(1), "U1", null, null, null)));
        when(journal.storeSaleExceptions("MAIN", "E1", "S1", "OS1")).thenReturn(List.of(
                new SaleException(100, local(3), "RETURNED", "OVERPAID", local(4))));
        when(journal.storeSalePayments("MAIN", "E1", "S1", "OS1")).thenReturn(List.of(
                new SalePayment("PO1", "ECPAY", 100, local(3), utc(5), local(5), null, "CARD", "T1", null, "TERMINAL", null),
                new SalePayment("PO2", "ECPAY", 100, null, utc(2), local(9), null, "CARD", "T2", null, "ORIGINAL", null),
                new SalePayment("PO3", "ECPAY", 100, null, null, local(1), null, "CARD", "T3", null, "ORIGINAL", null)));
        var detail = new StoreSaleDetail(journal, new StaticListableBeanFactory().getBeanProvider(InvoicePort.class));

        assertThat(detail.operations(sub)).extracting(Operation::event, Operation::at).containsExactly(
                tuple("CREATED", at(0)), tuple("PAYMENT_SUCCEEDED", at(1)), tuple("PAYMENT_SUCCEEDED", at(2)),
                tuple("PAYMENT_EXCEPTION", at(3)), tuple("EXCEPTION_RETURNED", at(4)));
        assertThat(detail.operations(sub)).extracting(Operation::action, Operation::label).containsExactly(
                tuple("SALE_CREATED", "建立訂單"), tuple("SALE_PAID", "收款成功"), tuple("SALE_PAID", "收款成功"),
                tuple("SALE_PAYMENT_EXCEPTION", "異常收款"), tuple("SALE_EXCEPTION_RETURNED", "退回異常收款"));
        assertThat(detail.payments(sub)).extracting(Payment::channelTradeNo, Payment::at).containsExactly(
                tuple("T3", at(1)), tuple("T2", at(2)), tuple("T1", at(3)));
    }

    /** 建单存到毫秒、收款只到秒：建单又立刻收款时，收款的时刻看着比建单还早（验证 D59） */
    @Test
    @DisplayName("同一秒里建单又收款，先建单后收款；两笔收款按流水先后")
    void thingsInTheSameSecondStayInTheOrderTheyHappened() {
        var sub = new OrdSubOrder();
        sub.setTenantNo("MAIN");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setStoreOrderNo("OS1");
        sub.setCreatedAt(local(0).plusNanos(700_000_000));
        var journal = mock(OfflinePaymentMapper.class);
        when(journal.storeSaleEvents("MAIN", "E1", "S1", "OS1")).thenReturn(List.of(
                new SaleEvent("PAY", 100, utc(0).plusNanos(300_000_000), null, "SF-1", null, null, null),
                new SaleEvent("REFUND", -100, utc(0), null, "SF-1", null, null, null)));

        assertThat(new StoreSaleDetail(journal, new StaticListableBeanFactory().getBeanProvider(InvoicePort.class))
                .operations(sub)).extracting(Operation::event)
                .containsExactly("CREATED", "PAYMENT_SUCCEEDED", "REFUND_SUCCEEDED");
    }

    private static long at(int minutes) {
        return moment(minutes).toEpochMilli();
    }

    private static Instant moment(int minutes) {
        return Instant.parse("2026-12-23T10:00:00Z").plusSeconds(60L * minutes);
    }

    private static LocalDateTime utc(int minutes) {
        return LocalDateTime.ofInstant(moment(minutes), ZoneOffset.UTC);
    }

    private static LocalDateTime local(int minutes) {
        return LocalDateTime.ofInstant(moment(minutes), ZoneId.systemDefault());
    }

    private static SalePayment offline(String method) {
        return new SalePayment(null, null, 100, null, AT, AT, "U1", method, null, null, "CASH", "U1");
    }
}
