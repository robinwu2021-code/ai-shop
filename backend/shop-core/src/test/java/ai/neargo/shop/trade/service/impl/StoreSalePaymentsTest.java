package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO.Payment;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.SalePayment;
import java.time.LocalDateTime;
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
                new SalePayment("PO1", "ECPAY", 100, AT, null, "CARD", "T1", null, "TERMINAL")));

        var payments = new StoreSaleDetail(journal, new StaticListableBeanFactory().getBeanProvider(InvoicePort.class))
                .payments(sub);

        assertThat(payments).extracting(Payment::kind, Payment::paymentMethod).containsExactly(
                tuple("OFFLINE", "CASH"), tuple("OFFLINE", "BANK_TRANSFER"), tuple("OFFLINE", "EXTERNAL_POS"),
                tuple("OFFLINE", "OTHER"), tuple("OFFLINE", null), tuple("ONLINE", "CARD"));
    }

    private static SalePayment offline(String method) {
        return new SalePayment(null, null, 100, AT, "U1", method, null, null, "CASH");
    }
}
