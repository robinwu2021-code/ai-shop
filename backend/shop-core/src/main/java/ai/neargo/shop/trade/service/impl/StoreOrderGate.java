package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.service.StoreOrderService;

/** 哪些单走门店订单的通用收款、退款（订单改造 V4、订单领域 C3）：收款、入帐、退款、对帐都用这一个条件 */
public final class StoreOrderGate {

    private StoreOrderGate() {}

    /**
     * SQL 片段：能走门店订单通用收款（刷卡、出码、付款链接、现金）与统一退款的单（订单改造 V4）—— 门店零售单，以及美业柜台结帐建的门店订单。
     * 美业只认 {@code pay_stage='NONE'} 的（V4 起建的、合并支付单是 WAIT_PAY）；V4 之前建的美业单合并支付单是 WAIT_OFFLINE_PAY
     * （投影成 {@code pay_stage='OFFLINE'}），仍走原来的人工确认收款。
     */
    public static final String COLLECTABLE = "(admission_kind = 'STORE_SALE' OR (caller = 'BEAUTY'"
            + " AND admission_kind = 'MANUAL_OFFLINE' AND pay_stage = 'NONE'))";

    /**
     * 餐饮先付单（餐饮点餐 M9 步骤 7c）：行业端口建的、待在线付的餐饮单。当面收款与统一退款都认它
     * （TDD-餐饮付款后退菜退款）；零售列表、取消等仍只认 {@link #COLLECTABLE}。
     * 后付点菜单（{@code DINE_BATCH}）的钱由结帐单收，不在内。
     */
    public static final String FOOD_PREPAY = "(caller = 'FOOD' AND admission_kind = 'LEGACY_FUNDED'"
            + " AND order_kind = 'NORMAL')";

    /** 当面收款（出码、付款链接、指定终端、现金、入帐、收款对帐）与统一退款认的单：{@link #COLLECTABLE} 加餐饮先付单 */
    public static final String COUNTER = "(" + COLLECTABLE + " OR " + FOOD_PREPAY + ")";

    /** 美业柜台结帐建的门店订单（付清时记美业收款，见 {@code ManualServiceAdmissionService#admitStoreOrderPaid}） */
    public static boolean beautyCounter(OrdSubOrder sub) {
        return ai.neargo.shop.trade.order.StoreOrderValues.Caller.BEAUTY.equals(sub.getCaller())
                && ai.neargo.shop.trade.order.StoreOrderValues.Admission.MANUAL_OFFLINE.equals(sub.getAdmissionKind());
    }

    /** 与 {@link #COLLECTABLE} 同一条件，判断已读到的单 */
    public static boolean collectable(OrdSubOrder sub) {
        return StoreOrderServiceImpl.STORE_SALE.equals(sub.getAdmissionKind())
                || beautyCounter(sub) && "NONE".equals(sub.getPayStage());
    }

    /** 与 {@link #FOOD_PREPAY} 同一条件，判断已读到的单 */
    public static boolean foodPrepay(OrdSubOrder sub) {
        return ai.neargo.shop.trade.order.StoreOrderValues.Caller.FOOD.equals(sub.getCaller())
                && ai.neargo.shop.trade.order.StoreOrderValues.Admission.LEGACY_FUNDED.equals(sub.getAdmissionKind())
                && StoreOrderService.KIND_NORMAL.equals(sub.getOrderKind());
    }

    /** 与 {@link #COUNTER} 同一条件，判断已读到的单 */
    public static boolean counter(OrdSubOrder sub) {
        return collectable(sub) || foodPrepay(sub);
    }

    /**
     * 退完由结算服务归还库存的只有零售：行业单（行业策略表里的餐饮、美业）建单时没锁核心库存，旧美业柜台单随收款反转按原单归还
     */
    static boolean restoresCoreStock(OrdSubOrder sub) {
        return !ai.neargo.shop.trade.order.StoreOrderIndustryPolicy.industry(sub.getCaller());
    }
}
