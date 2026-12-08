package ai.neargo.shop.invoice.api.callback;

import ai.neargo.shop.invoice.gateway.InvoiceGateways;
import ai.neargo.shop.invoice.service.InvoiceTransmissionService;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 厂商推送回执的入口（TDD-发票中等项 §2.3，AC8）。公开、无登录（{@code /callback/**} 在公开链路放行），
 * 真伪由厂商实现按自己的签名规则验。没有这项能力的厂商 404，验签失败 401；处理与 Turnkey 拉取的回执走同一个
 * {@link InvoiceTransmissionService#applyReceipts}。
 */
@Profile("api")
@RestController
@RequestMapping("/callback/invoice")
public class InvoiceCallbackController {

    private static final Logger log = LoggerFactory.getLogger(InvoiceCallbackController.class);

    private final InvoiceGateways gateways;
    private final InvoiceTransmissionService transmissions;

    public InvoiceCallbackController(InvoiceGateways gateways, InvoiceTransmissionService transmissions) {
        this.gateways = gateways;
        this.transmissions = transmissions;
    }

    @PostMapping("/{gatewayCode}")
    public ResponseEntity<String> receive(@PathVariable String gatewayCode, @RequestHeader HttpHeaders headers,
            @RequestBody(required = false) String body) {
        var source = gateways.receipts(gatewayCode).orElse(null);
        if (source == null) return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        var flat = new LinkedHashMap<String, String>();
        headers.forEach((name, values) -> flat.put(name.toLowerCase(Locale.ROOT), String.join(",", values)));
        try {
            int[] r = transmissions.applyReceipts(gatewayCode, source.acceptCallback(Map.copyOf(flat),
                    body == null ? "" : body));
            log.info("INVOICE_CALLBACK gateway={} rejected={} confirmed={} unmatched={}", gatewayCode, r[0], r[1], r[2]);
            return ResponseEntity.ok("OK");
        } catch (UnsupportedOperationException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        } catch (SecurityException e) {
            log.warn("INVOICE_CALLBACK_UNVERIFIED gateway={}", gatewayCode);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
    }
}
