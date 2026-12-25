package ai.neargo.shop.beauty.dto;

/**
 * 门店让顾客自己做哪些事；没发布过规则、没开都是 false。
 *
 * @param customerPay 顾客能自己付（{@code CUSTOMER_PAY}）
 * @param itemConfirm 加项要顾客确认（{@code ITEM_CONFIRM}）
 */
public record CustomerGatesVO(boolean customerPay, boolean itemConfirm) {
}
