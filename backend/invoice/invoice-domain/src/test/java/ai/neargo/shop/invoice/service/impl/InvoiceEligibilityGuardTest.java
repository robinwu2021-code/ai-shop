package ai.neargo.shop.invoice.service.impl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.spi.invoice.InvoiceEligibilityPort;
import ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 台湾发票 P1 S8（IV1）：资格拦截的开关与拒绝格式（code=10400，data.reason=INVOICE_NOT_ELIGIBLE）。 */
class InvoiceEligibilityGuardTest {

    private static final Scope SCOPE = new Scope("MAIN", "E1", "S1", "U1");

    private static InvoiceEligibilityGuard guard(InvoiceEligibilityPort port, boolean enforce) {
        var beans = new StaticListableBeanFactory();
        if (port != null) beans.addBean("port", port);
        return new InvoiceEligibilityGuard(beans.getBeanProvider(InvoiceEligibilityPort.class), enforce);
    }

    @Test
    void switchedOffNeverReadsTheEntity() {
        var port = mock(InvoiceEligibilityPort.class);
        var g = guard(port, false);
        assertTrue(g.permits(SCOPE));
        assertDoesNotThrow(() -> g.require(SCOPE));
        verifyNoInteractions(port);
    }

    @Test
    void exemptEntityIsRefusedWithReasonAndDetail() {
        var port = mock(InvoiceEligibilityPort.class);
        when(port.of("MAIN", "E1")).thenReturn(new Eligibility("EXEMPT_SMALL", "12345678", "N", false, "EXEMPT_SMALL"));
        var g = guard(port, true);
        assertFalse(g.permits(SCOPE));
        var e = assertThrows(BizDetailedException.class, () -> g.require(SCOPE));
        assertEquals(10400, e.errorCode().code());
        assertEquals(Map.of("reason", "INVOICE_NOT_ELIGIBLE", "detail", "EXEMPT_SMALL"), e.details());
    }

    @Test
    void uniformInvoiceEntityPasses() {
        var port = mock(InvoiceEligibilityPort.class);
        when(port.of("MAIN", "E1")).thenReturn(new Eligibility("UNIFORM_INVOICE", "12345678", "N", true, null));
        var g = guard(port, true);
        assertTrue(g.permits(SCOPE));
        assertDoesNotThrow(() -> g.require(SCOPE));
    }

    @Test
    void enforcedWithoutEntityFactsFailsClosed() {
        var e = assertThrows(BizDetailedException.class, () -> guard(null, true).require(SCOPE));
        assertEquals("NOT_APPROVED", e.details().get("detail"));
    }
}
