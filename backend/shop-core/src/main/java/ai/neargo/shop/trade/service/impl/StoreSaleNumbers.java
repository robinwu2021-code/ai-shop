package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.trade.entity.OrdSubOrder;

/**
 * 门店销售单对外的单号（订单改造 K3）。K3 之前每张零售单都有一张 1:1 的合并支付单，接口里的 {@code orderNo} 是合并支付单号；
 * K3 起单店零售单不再建合并支付单，{@code orderNo} 就是门店订单号。两种单号都按这里的规则认，旧单照旧回合并支付单号。
 */
public final class StoreSaleNumbers {

    private StoreSaleNumbers() {}

    /** 对外单号：有合并支付单的旧单回合并支付单号，新单回门店订单号 */
    public static String saleNo(OrdSubOrder sub) {
        return sub.getPayGroupNo() != null ? sub.getPayGroupNo() : sub.getStoreOrderNo();
    }

    /** SQL 片段：按对外单号找门店订单（门店订单号，或旧单的合并支付单号） */
    public static final String MATCH = "(store_order_no = {0} OR pay_group_no = {0})";
}
