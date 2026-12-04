package ai.neargo.shop.portal.internal;

import ai.neargo.shop.paybridge.OrderPaymentResultService;
import ai.neargo.shop.paybridge.PaymentCollectionSecurity;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * near-pay 商城单支付成功推送（TDD-订单支付改走near-pay收单v2 D6/AC7）。签名与商户收款推送同一套
 * （{@link PaymentCollectionSecurity}，环境密钥 shop.payment-collections.secrets.*）；那套没开时回 503 让对方重试。
 * /internal/** 不包 {code,data}，回执原样返回。
 */
@RestController
@Validated
@ConditionalOnProperty(name = "shop.pay.acquiring.mode", havingValue = "v2")
public class InternalOrderPaymentResultController {
    private final ObjectProvider<PaymentCollectionSecurity> security;
    private final OrderPaymentResultService service;

    public InternalOrderPaymentResultController(ObjectProvider<PaymentCollectionSecurity> security,
                                                OrderPaymentResultService service) {
        this.security = security;
        this.service = service;
    }

    @PostMapping("/internal/payment-results/orders")
    public OrderPaymentResultService.Ack receive(
            @RequestBody @Size(max = 16384) String raw,
            @RequestHeader("X-Payment-Timestamp") @Pattern(regexp = "[0-9]{1,12}") String timestamp,
            @RequestHeader("X-Payment-Nonce") @Size(min = 1, max = 64) String nonce,
            @RequestHeader("X-Payment-Environment") String environment,
            @RequestHeader("X-Payment-Signature") @Pattern(regexp = "[0-9a-f]{64}") String signature) {
        PaymentCollectionSecurity verifier = security.getIfAvailable();
        if (verifier == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "signature keys not configured");
        verifier.verify(timestamp, nonce, environment, signature, raw);
        return service.receive(raw);
    }
}
