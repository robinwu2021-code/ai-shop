package ai.neargo.shop.paybridge;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;

import tools.jackson.databind.ObjectMapper;

/**
 * near-pay 商户收款结果（{@code MERCHANT_COLLECTION}）的唯一接收口：HTTP 与 MQ 验完签都交到这里，
 * 共用回执去重（TDD-沙箱收款消息与SSE 2026-12-04 增量）。商城单结果不走这里，见 {@link OrderPaymentResultService}。
 */
public class PaymentResultIntake {
    private final PaymentCollectionService service;
    private final ObjectMapper json;
    private final Validator validator;

    public PaymentResultIntake(PaymentCollectionService service, ObjectMapper json, Validator validator) {
        this.service = service;
        this.json = json;
        this.validator = validator;
    }

    /** 已验签的原文。格式不符抛 {@link ConstraintViolationException} 或 Jackson 异常。 */
    public PaymentCollectionService.Accepted accept(String environment, String raw) {
        var fact = json.readValue(raw, PaymentCollectionFact.class);
        var violations = validator.validate(fact);
        if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
        return service.receive(environment, fact, raw);
    }
}
