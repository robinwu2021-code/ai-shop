package ai.neargo.shop.invoice.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.notify.OpsAlertPort;
import ai.neargo.shop.spi.notify.OpsAlertPort.InvoiceAttention;
import ai.neargo.shop.spi.platform.OpsStaffPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** TDD-发票中等项 AC1–AC3：发票告警发给谁、怎么去重、出错与事务下的行为。 */
class InvoiceOpsAlertsTest {

    final OpsAlertPort port = mock(OpsAlertPort.class);
    final OpsStaffPort staff = mock(OpsStaffPort.class);
    final InvoiceOpsAlerts alerts = new InvoiceOpsAlerts(provider(port), provider(staff),
            Clock.fixed(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC));

    @SuppressWarnings("unchecked")
    static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(bean);
        return p;
    }

    @AfterEach
    void clearSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    @DisplayName("AC1 有主体：按发票查看权限 + 主体数据范围找收件人，发到运营端发票页")
    void entityAlertGoesToScopedStaff() {
        when(staff.staffNosWithPermForEntity("finance:invoice:read", "E1")).thenReturn(List.of("S1", "S2"));
        alerts.raise("INVOICE_RANGE_EMPTY", "E1", "store=ST1 period=11512", "remaining=0");
        var captor = ArgumentCaptor.forClass(InvoiceAttention.class);
        verify(port).invoiceAttention(captor.capture(), any(), any());
        verify(port).invoiceAttention(any(), org.mockito.ArgumentMatchers.eq(List.of("S1", "S2")),
                org.mockito.ArgumentMatchers.eq("/e-invoices"));
        assertEquals("INVOICE_RANGE_EMPTY", captor.getValue().code());
        assertEquals("E1", captor.getValue().entityNo());
        verify(staff, never()).staffNosWithPerm(anyString());
    }

    @Test
    @DisplayName("AC1 无主体（金钥、投递巡检）：发给所有有发票查看权限的运营")
    void entitylessAlertGoesToAllInvoiceStaff() {
        when(staff.staffNosWithPerm("finance:invoice:read")).thenReturn(List.of("S1"));
        alerts.raise("INVOICE_KEY_UNAVAILABLE", null, "op=open", "reason=MISSING");
        verify(port).invoiceAttention(any(), org.mockito.ArgumentMatchers.eq(List.of("S1")), any());
    }

    @Test
    @DisplayName("AC2 去重键：同事同对象同一天相同，换一天或换对象不同；长度留够拼收件人")
    void dedupKeyIsPerEventSubjectAndDay() {
        var day = LocalDate.of(2026, 12, 8);
        String a = InvoiceOpsAlerts.dedupKey("INVOICE_RANGE_LOW", "store=ST1", day);
        assertEquals(a, InvoiceOpsAlerts.dedupKey("INVOICE_RANGE_LOW", "store=ST1", day));
        assertNotEquals(a, InvoiceOpsAlerts.dedupKey("INVOICE_RANGE_LOW", "store=ST1", day.plusDays(1)));
        assertNotEquals(a, InvoiceOpsAlerts.dedupKey("INVOICE_RANGE_LOW", "store=ST2", day));
        assertEquals(44, a.length());
        assertTrue(a.startsWith("IVC:"));
    }

    @Test
    @DisplayName("AC3 通道抛异常、没有收件人、没装通知模块：都不往外抛")
    void failuresNeverEscape() {
        when(staff.staffNosWithPermForEntity(anyString(), anyString())).thenReturn(List.of("S1"));
        when(port.invoiceAttention(any(), anyList(), any())).thenThrow(new IllegalStateException("down"));
        alerts.raise("INVOICE_PROVIDER_HOLD", "E1", "gateway=CETUSTEK", "reason=invalid");

        when(staff.staffNosWithPermForEntity(anyString(), anyString())).thenReturn(List.of());
        alerts.raise("INVOICE_PROVIDER_HOLD", "E2", "gateway=CETUSTEK", "reason=invalid");

        new InvoiceOpsAlerts(provider(null), provider(staff)).raise("INVOICE_RANGE_LOW", "E1", "s", "d");
    }

    @Test
    @DisplayName("AC3 事务里触发：事务结束后才发；回滚也发（失败类告警多半发生在要回滚的请求里）")
    void insideTransactionSendsAfterCompletion() {
        when(staff.staffNosWithPermForEntity(anyString(), anyString())).thenReturn(List.of("S1"));
        TransactionSynchronizationManager.initSynchronization();
        alerts.raise("INVOICE_KEY_UNAVAILABLE", "E1", "owner=INVOICE_PROVIDER#1", "op=open");
        verify(port, never()).invoiceAttention(any(), anyList(), any());

        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verify(port).invoiceAttention(any(), anyList(), any());
    }
}
