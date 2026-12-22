package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 送审对应的零售门店订单（TDD-美业结账改走零售门店订单 §2 契约变更）：取自零售，钱的真相在零售。
 *
 * @param status AWAITING_PAYMENT / PAID / CANCELLED / REFUNDED（零售门店销售单的对外状态）
 * @param discountMinor 这张单减了多少（活动、券）；没有优惠为空。{@code totalMinor} 已扣掉它
 */
public record StoreOrderVO(String storeOrderNo, String status, String currency, long totalMinor, long paidMinor,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long discountMinor) {

    /** 没有优惠 */
    public StoreOrderVO(String storeOrderNo, String status, String currency, long totalMinor, long paidMinor) {
        this(storeOrderNo, status, currency, totalMinor, paidMinor, null);
    }
}
