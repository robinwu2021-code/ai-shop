package ai.neargo.shop.merchant.dto;

/** 主体在用标志 + 一家未删门店（门店为空表示主体存在但请求的门店都不在）。 */
public record OwnerStoreFactRow(boolean entityActive, String storeNo, String status, boolean acceptingOrders) {
}
