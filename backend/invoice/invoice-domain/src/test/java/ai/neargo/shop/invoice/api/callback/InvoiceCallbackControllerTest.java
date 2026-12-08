package ai.neargo.shop.invoice.api.callback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.invoice.gateway.InvoiceGateway;
import ai.neargo.shop.invoice.gateway.InvoiceGateways;
import ai.neargo.shop.invoice.gateway.ProviderProfile;
import ai.neargo.shop.invoice.gateway.ReceiptCapability;
import ai.neargo.shop.invoice.service.InvoiceTransmissionService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/** TDD-发票中等项 AC8：回调入口按厂商能力分流，验签交给厂商实现，处理与拉取的回执同一个入口。 */
class InvoiceCallbackControllerTest {

    static final ProviderProfile TW = new ProviderProfile(Set.of("TW_EGUI"), ProviderProfile.NumberingMode.LOCAL_RANGE,
            ProviderProfile.ReportMode.ASYNC_UPLOAD, false);

    record Plain(String code) implements InvoiceGateway {
        public ProviderProfile profile() {
            return TW;
        }

        public GatewayReceipt send(GatewayRequest request) {
            return GatewayReceipt.accepted("x");
        }
    }

    record Pushing(String code) implements InvoiceGateway, ReceiptCapability {
        public ProviderProfile profile() {
            return TW;
        }

        public GatewayReceipt send(GatewayRequest request) {
            return GatewayReceipt.accepted("x");
        }

        @Override
        public List<Receipt> acceptCallback(Map<String, String> headers, String body) {
            if (!"ok".equals(headers.get("x-sign"))) throw new SecurityException("bad sign");
            return List.of(new Receipt(body, Receipt.Result.REJECTED, "E1", null));
        }
    }

    record PollOnly(String code) implements InvoiceGateway, ReceiptCapability {
        public ProviderProfile profile() {
            return TW;
        }

        public GatewayReceipt send(GatewayRequest request) {
            return GatewayReceipt.accepted("x");
        }
    }

    final InvoiceTransmissionService transmissions = mock(InvoiceTransmissionService.class);
    final InvoiceCallbackController controller = new InvoiceCallbackController(
            new InvoiceGateways(List.of(new Plain("PLAIN"), new Pushing("PUSH"), new PollOnly("POLL"))), transmissions);

    static HttpHeaders headers(String sign) {
        var h = new HttpHeaders();
        if (sign != null) h.add("X-Sign", sign);
        return h;
    }

    @Test
    @DisplayName("验签通过：回执交给 applyReceipts，回 200")
    void verifiedCallbackIsApplied() {
        when(transmissions.applyReceipts(anyString(), any())).thenReturn(new int[] {1, 0, 0});
        var res = controller.receive("PUSH", headers("ok"), "G-1");
        assertEquals(200, res.getStatusCode().value());
        verify(transmissions).applyReceipts(eq("PUSH"), eq(List.of(
                new ReceiptCapability.Receipt("G-1", ReceiptCapability.Receipt.Result.REJECTED, "E1", null))));
    }

    @Test
    @DisplayName("验签失败 401；没装、没有回执能力、只能拉取不能推送的 404；都不处理回执")
    void unverifiedOrUnsupportedCallbacksAreRefused() {
        assertEquals(401, controller.receive("PUSH", headers("bad"), "G-1").getStatusCode().value());
        assertEquals(404, controller.receive("NOPE", headers("ok"), "G-1").getStatusCode().value());
        assertEquals(404, controller.receive("PLAIN", headers("ok"), "G-1").getStatusCode().value());
        assertEquals(404, controller.receive("POLL", headers("ok"), "G-1").getStatusCode().value());
        verify(transmissions, never()).applyReceipts(anyString(), any());
    }
}
