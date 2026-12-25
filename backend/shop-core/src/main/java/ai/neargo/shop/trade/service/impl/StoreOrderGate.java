package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.service.StoreOrderService;

/** 哪些单走门店订单的通用收款、退款（订单改造 V4、订单领域 C3）：收款、入帐、退款、对帐都用这里的条件 */
public final class StoreOrderGate {

    private StoreOrderGate() {}

    /**
     * SQL 片段：零售自己的门店订单 —— 门店零售单，以及旧柜台结帐建的人工收款单（ADR-072：不再新建，收到结清为止）。
     * 旧单只认 {@code pay_stage='NONE'} 的（合并支付单是 WAIT_PAY 起步）；更早的合并支付单是 WAIT_OFFLINE_PAY
     * （投影成 {@code pay_stage='OFFLINE'}），从来不走这里。
     */
    public static final String COLLECTABLE =
            "(admission_kind = 'STORE_SALE' OR (admission_kind = 'MANUAL_OFFLINE' AND pay_stage = 'NONE'))";

    /**
     * 行业先付单（餐饮点餐 M9 步骤 7c；TDD-美业与零售隔离 §2.1）：行业端口建的、待付款的单，认行业策略表里的每个行业。
     * 用于当面收款的入口与入帐；统一退款认哪些见 {@link #REFUNDABLE}。后付点菜单（{@code DINE_BATCH}）的钱由结帐单收，不在内。
     */
    public static final String INDUSTRY_PREPAY = "(caller IN ('" + String.join("','", StoreOrderIndustryPolicy.callers())
            + "') AND admission_kind = 'LEGACY_FUNDED' AND order_kind = 'NORMAL')";

    /** 到账能挂上去的单（入帐、收款对帐）：门店零售单、行业先付单、旧人工收款单 */
    public static final String ATTACHABLE = "(" + COLLECTABLE + " OR " + INDUSTRY_PREPAY + ")";

    /**
     * 更早的旧柜台单（合并支付单 WAIT_OFFLINE_PAY 起步）与后付点菜单也认出来：它们不能收款，入口要明确拒绝，
     * 不能当成不认识的单号把钱记成无主的
     */
    public static final String COUNTER_KNOWN = "(" + ATTACHABLE + " OR admission_kind = '"
            + StoreOrderValues.Admission.MANUAL_OFFLINE + "' OR order_kind = '" + OrdSubOrder.DINE_BATCH + "')";

    /**
     * 能查收款明细、能走统一退款的单：零售自己的门店订单，加到店服务的行业先付单，以及策略表里
     * 先付单一律可退的行业（TDD-餐饮付款后退菜退款：批准退菜后由行业端口按菜退）。其余行业先付单的退款走行业售后。
     */
    public static final String REFUNDABLE = "(" + COLLECTABLE + " OR (" + INDUSTRY_PREPAY + " AND (caller IN ('"
            + String.join("','", StoreOrderIndustryPolicy.prepayRefundableCallers()) + "') OR fulfillment = '" + Fulfillments.STORE_VERIFY + "')))";

    /**
     * 退款流水能记上去的单：店员能退的（{@link #REFUNDABLE}），加上售后替它退的线上单与行业单。
     * 只用在退款结果落帐；店员能不能发起退款仍看 {@link #REFUNDABLE}。
     */
    static final String REFUND_RECORDABLE = "(" + REFUNDABLE + " OR admission_kind = '"
            + StoreOrderValues.Admission.LEGACY_FUNDED + "')";

    /** 旧柜台结帐建的人工收款单（ADR-072）：不再新建，已有的照常收款、退款、取消到结清 */
    public static boolean historicalManual(OrdSubOrder sub) {
        return StoreOrderValues.Admission.MANUAL_OFFLINE.equals(sub.getAdmissionKind());
    }

    /** 与 {@link #COLLECTABLE} 同一条件，判断已读到的单 */
    public static boolean collectable(OrdSubOrder sub) {
        return StoreOrderServiceImpl.STORE_SALE.equals(sub.getAdmissionKind())
                || historicalManual(sub) && "NONE".equals(sub.getPayStage());
    }

    /** 与 {@link #INDUSTRY_PREPAY} 同一条件，判断已读到的单 */
    public static boolean industryPrepay(OrdSubOrder sub) {
        return StoreOrderIndustryPolicy.industry(sub.getCaller())
                && StoreOrderValues.Admission.LEGACY_FUNDED.equals(sub.getAdmissionKind())
                && StoreOrderService.KIND_NORMAL.equals(sub.getOrderKind());
    }

    /** 后付点菜单：钱由结帐单收，它自己从来不收 */
    public static boolean billed(OrdSubOrder sub) {
        return OrdSubOrder.DINE_BATCH.equals(sub.getOrderKind());
    }

    /** 还没结帐的后付点菜单：单独收了钱，结帐时会再收一次 */
    public static boolean awaitingBill(OrdSubOrder sub) {
        return billed(sub) && "UNPAID".equals(sub.getPayState());
    }

    /** 到店服务的行业先付单：付清进履约中、可走门店统一退款并按行退 */
    public static boolean servicePrepay(OrdSubOrder sub) {
        return industryPrepay(sub) && Fulfillments.STORE_VERIFY.equals(sub.getFulfillment());
    }

    /**
     * 能按行退、钱退成了才记份数的单：零售门店单（TDD-柜台按商品退），以及到店服务的行业单 —— 按试算建的
     * （{@link #servicePrepay}）与按门店现价建的都算。堂食结帐单不在内，它按菜退、定计划时就占住份数；
     * 旧人工收款单也不在内，它只按金额退。
     */
    static boolean lineRefundable(OrdSubOrder sub) {
        return servicePrepay(sub) || StoreOrderServiceImpl.STORE_SALE.equals(sub.getAdmissionKind())
                && (!StoreOrderIndustryPolicy.industry(sub.getCaller())
                        || Fulfillments.STORE_VERIFY.equals(sub.getFulfillment()));
    }

    /** 能新收钱（出码、付款链接、指定终端、现金、分帐）的单，与 {@link #ATTACHABLE} 同一条件 */
    public static boolean counter(OrdSubOrder sub) {
        return collectable(sub) || industryPrepay(sub);
    }

    /** 门店订单的库存锁在哪个单号下：旧柜台结帐按合并支付单号锁，其余按门店订单号 */
    static String stockRef(OrdSubOrder sub) {
        return historicalManual(sub) ? sub.getPayGroupNo() : sub.getStoreOrderNo();
    }

    /**
     * 退完由结算服务归还库存的：零售单，以及随单卖零售商品的行业单（归还哪几行看策略表）；旧人工收款单有收款记录的按记录归还，见结算服务
     */
    static boolean restoresCoreStock(OrdSubOrder sub) {
        return StoreOrderIndustryPolicy.coreStock(sub.getCaller());
    }
}
