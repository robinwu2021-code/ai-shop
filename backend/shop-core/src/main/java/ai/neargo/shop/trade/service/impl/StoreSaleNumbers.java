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

    /**
     * SQL 片段：能走门店订单通用收款（刷卡、出码、付款链接、现金）的单（订单改造 V4）—— 门店零售单，以及美业柜台结帐建的门店订单。
     * 美业只认 {@code pay_stage='NONE'} 的（V4 起建的、合并支付单是 WAIT_PAY）；V4 之前建的美业单合并支付单是 WAIT_OFFLINE_PAY
     * （投影成 {@code pay_stage='OFFLINE'}），仍走原来的人工确认收款。
     */
    public static final String COLLECTABLE = "(admission_kind = 'STORE_SALE' OR (caller = 'BEAUTY'"
            + " AND admission_kind = 'MANUAL_OFFLINE' AND pay_stage = 'NONE'))";

    /** 美业柜台结帐建的门店订单（付清时记美业收款，见 {@code ManualServiceAdmissionService#admitStoreOrderPaid}） */
    public static boolean beautyCounter(OrdSubOrder sub) {
        return "BEAUTY".equals(sub.getCaller()) && "MANUAL_OFFLINE".equals(sub.getAdmissionKind());
    }
}
