package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.trade.entity.OrdSubOrder;

/** 门店订单收款相关的 SQL 片段与判断（订单改造 V4；AS1 起对外只认门店订单号，原 saleNo / MATCH 已去掉） */
public final class StoreSaleNumbers {

    private StoreSaleNumbers() {}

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
