package ai.neargo.shop.paybridge;

import ai.neargo.shop.spi.trade.OrderRepairPort;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;

import tools.jackson.databind.ObjectMapper;

/**
 * near-pay 支付成功结果的唯一接收口：HTTP 与 MQ 验完签都交到这里（TDD-沙箱收款消息与SSE 2026-12-04 增量）。
 *
 * <p>解析、校验后写回执（回执、商户消息与 SSE 待推同事务）。商城下单（{@code MALL_ORDER}）在回执提交后
 * 再把订单推到已支付：{@code markPaid} 要求不在调用方事务里，且幂等；重投即便是 DUPLICATE 也再补一次，
 * 推不动就抛出，让发送方重投。
 */
public class PaymentResultIntake {
    private final PaymentCollectionService service;
    private final ObjectMapper json;
    private final Validator validator;
    private final OrderRepairPort orders;

    public PaymentResultIntake(
            PaymentCollectionService service, ObjectMapper json, Validator validator, OrderRepairPort orders) {
        this.service = service;
        this.json = json;
        this.validator = validator;
        this.orders = orders;
    }

    /** 已验签的原文。格式不符抛 {@link ConstraintViolationException} 或 Jackson 异常。 */
    public PaymentCollectionService.Accepted accept(String environment, String raw) {
        var fact = json.readValue(raw, PaymentCollectionFact.class);
        var violations = validator.validate(fact);
        if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
        var accepted = service.receive(environment, fact, raw);
        if (fact.mallOrder()) orders.markPaid(fact.bizNo(), fact.payChannel(), fact.channelTradeNo());
        return accepted;
    }
}
