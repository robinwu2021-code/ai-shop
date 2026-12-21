package ai.neargo.shop.beauty.dto;

/**
 * 送审对应的零售门店订单（TDD-美业结账改走零售门店订单 §2 契约变更）：取自零售，钱的真相在零售。
 *
 * @param status AWAITING_PAYMENT / PAID / CANCELLED / REFUNDED（零售门店销售单的对外状态）
 */
public record StoreOrderVO(String storeOrderNo, String status, String currency, long totalMinor, long paidMinor) {}
