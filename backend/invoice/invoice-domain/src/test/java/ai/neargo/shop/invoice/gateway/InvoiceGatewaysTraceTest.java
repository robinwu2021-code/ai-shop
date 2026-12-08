package ai.neargo.shop.invoice.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.invoice.gateway.InvoiceGateway.ProviderAccount;
import ai.neargo.shop.invoice.gateway.ProviderProfile.NumberingMode;
import ai.neargo.shop.invoice.gateway.ProviderProfile.ReportMode;
import ai.neargo.shop.spi.platform.AuditLogPort;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** TDD-发票中等项 AC4：经能力接口的厂商调用在统一审计留痕，不带参数原文与密钥。 */
class InvoiceGatewaysTraceTest {

    static final ProviderProfile TW = new ProviderProfile(Set.of("TW_EGUI"), NumberingMode.PROVIDER_RANGE,
            ReportMode.ASYNC_UPLOAD, true);
    static final ProviderAccount ACCOUNT = new ProviderAccount("53212539", "key-1", "s3cret-value");

    static class Querying implements InvoiceGateway, QueryCapability {
        RuntimeException failure;

        public String code() {
            return "CETUSTEK";
        }

        public ProviderProfile profile() {
            return TW;
        }

        public GatewayReceipt send(GatewayRequest request) {
            return GatewayReceipt.accepted("x");
        }

        public ProviderInvoiceStatus queryStatus(ProviderAccount a, String n, LocalDate d) {
            if (failure != null) throw failure;
            return new ProviderInvoiceStatus(ProviderInvoiceStatus.State.ISSUED, "0");
        }
    }

    final AuditLogPort audit = mock(AuditLogPort.class);
    final Querying provider = new Querying();

    @SuppressWarnings("unchecked")
    InvoiceGateways gateways(AuditLogPort port) {
        ObjectProvider<AuditLogPort> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(port);
        return new InvoiceGateways(List.of(provider), p);
    }

    String recordedDetail() {
        var detail = ArgumentCaptor.forClass(String.class);
        verify(audit).record(org.mockito.ArgumentMatchers.eq("INVOICE_PROVIDER_CALL"),
                org.mockito.ArgumentMatchers.eq("INVOICE_PROVIDER:CETUSTEK"), detail.capture());
        return detail.getValue();
    }

    @Test
    @DisplayName("成功调用：记操作、账号代号、OK、耗时；不记密钥、不记发票号码")
    void successIsRecordedWithoutSecrets() {
        var status = gateways(audit).capability("CETUSTEK", QueryCapability.class).orElseThrow()
                .queryStatus(ACCOUNT, "HR22644562", LocalDate.of(2026, 12, 8));
        assertEquals(QueryCapability.ProviderInvoiceStatus.State.ISSUED, status.state());
        String detail = recordedDetail();
        assertTrue(detail.startsWith("op=QueryCapability.queryStatus account=53212539 outcome=OK ms="), detail);
        assertFalse(detail.contains("s3cret"), detail);
        assertFalse(detail.contains("key-1"), detail);
        assertFalse(detail.contains("HR22644562"), detail);
    }

    @Test
    @DisplayName("厂商拒绝：原样抛出，审计记失败种类，不记厂商原文")
    void providerFailureIsRethrownAndClassified() {
        provider.failure = ProviderException.of(ProviderException.Kind.ACCOUNT, "invalid");
        var query = gateways(audit).capability("CETUSTEK", QueryCapability.class).orElseThrow();
        var thrown = assertThrows(ProviderException.class, () -> query.queryStatus(ACCOUNT, "N", LocalDate.now()));
        assertSame(provider.failure, thrown);
        String detail = recordedDetail();
        assertTrue(detail.contains("outcome=PROVIDER_ACCOUNT"), detail);
        assertFalse(detail.contains("invalid"), detail);
    }

    @Test
    @DisplayName("审计自己出错不盖住调用结果；没装审计时返回原实例")
    void auditFailureOrAbsenceDoesNotAffectTheCall() {
        doThrow(new IllegalStateException("audit down")).when(audit).record(anyString(), anyString(), anyString());
        assertEquals("0", gateways(audit).capability("CETUSTEK", QueryCapability.class).orElseThrow()
                .queryStatus(ACCOUNT, "N", LocalDate.now()).rawCode());
        assertSame(provider, gateways(null).capability("CETUSTEK", QueryCapability.class).orElseThrow());
        assertSame(provider, new InvoiceGateways(List.of(provider)).capability("CETUSTEK", QueryCapability.class)
                .orElseThrow());
    }
}
