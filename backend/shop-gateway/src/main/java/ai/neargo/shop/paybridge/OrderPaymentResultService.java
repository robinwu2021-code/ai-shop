package ai.neargo.shop.paybridge;

/**
 * 商城单支付成功推送（near-pay → ai-shop，TDD-订单支付改走near-pay收单v2 D6/AC7）。
 *
 * <p>验签在入口做；这里不直接信推送体：按订单号回查 near-pay，核对成功、金额与支付单号后才入账（幂等）。
 */
public interface OrderPaymentResultService {

    /** @param raw 请求体原文（payloadSha256 按它的 UTF-8 字节算） */
    Ack receive(String raw);

    /** 回执：状态 APPLIED（本次入账）/ DUPLICATE（已入账）/ IGNORED（订单不存在或已不待付），三种都算送达 */
    record Ack(String eventId, String payloadSha256, String status, String receiptNo) {
    }
}
