package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.trade.entity.OrdOrder;

/**
 * 门店订单的投影列与从合并支付单抄来的列（订单改造 D2，TDD-订单改造D2-门店订单加列与双写 §4）。
 *
 * <p>一条单表 {@code UPDATE ord_store_order s SET …}：相关子查询读 {@code ord_pay_group}，MySQL 与 H2 都能跑。
 * 值没变时 MySQL 不改行（{@code updated_at} 也不动），所以兜底扫描不会被自己的刷新再触发。
 */
public final class StoreOrderProjectionSql {

    private StoreOrderProjectionSql() {}

    /**
     * 先吃后付的点菜单接单时还没收钱，钱由结帐单收：没单独收过款就是未付。这批收清了由 {@link DineBatchPayStates}
     * 改成 PAID，一分没收（作废、全退光）改成 CANCELLED，之后刷新都保持。
     */
    static final String DINE_BATCH = " WHEN s.order_kind = 'DINE_BATCH'"
            + " AND (SELECT g.paid_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) IS NULL"
            + " THEN CASE WHEN s.pay_state IN ('PAID','CANCELLED') THEN s.pay_state ELSE 'UNPAID' END";

    /**
     * 编译期常量（注解里要用），所以整段写死。抄的 11 列：有合并支付单就取它的值，没有就保持；
     * pay_stage 按状态机 §1.1a（待付款时看合并支付单的状态）；pay_state 按 §2，「已收」暂用应付，K2 改按收款纪录；
     * progress 按 §3，平台单「待接单」要看 chn_order，K1 再接。发布脚本 42 与 V757 用的是同一段，只差后加的 {@link #DINE_BATCH}（测试核对）。
     */
    public static final String SET = "UPDATE ord_store_order s SET"
            + " currency = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.currency FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.currency END,"
            + " paid_at = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.paid_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.paid_at END,"
            + " pay_deadline_at = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.pay_deadline_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.pay_deadline_at END,"
            + " payable_sealed_at = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.payable_sealed_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.payable_sealed_at END,"
            + " pay_scene = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.pay_scene FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.pay_scene END,"
            + " receipt_provenance = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.receipt_provenance FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.receipt_provenance END,"
            + " offline_confirmed_by = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.offline_confirmed_by FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.offline_confirmed_by END,"
            + " offline_confirmed_at = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.offline_confirmed_at FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.offline_confirmed_at END,"
            + " client_order_no = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.client_order_no FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.client_order_no END,"
            + " invoice_timing = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.invoice_timing FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.invoice_timing END,"
            + " points_integrated = CASE"
            + " WHEN EXISTS (SELECT 1 FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) THEN (SELECT g.points_integrated FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) ELSE s.points_integrated END,"
            + " pay_stage = CASE"
            + " WHEN s.status IN ('WAIT_PAY','TO_PAY') THEN CASE"
            + " WHEN (SELECT g.status FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) IN ('" + OrdOrder.WAIT_OFFLINE_PAY + "','TO_OFF_PAY') THEN 'OFFLINE'"
            + " WHEN (SELECT g.status FROM ord_pay_group g WHERE g.pay_group_no = s.pay_group_no) IN ('" + OrdOrder.POINTS_PENDING
            + "','TO_POINTS') THEN '" + OrdOrder.POINTS_PENDING + "'"
            + " ELSE 'NONE' END ELSE 'NONE' END,"
            + " pay_state = CASE"
            + " WHEN s.order_channel = 'PLATFORM' AND s.status NOT IN ('CANCELLED','REFUNDED') THEN 'PLATFORM_PAID'"
            + " WHEN s.status IN ('WAIT_PAY','TO_PAY') THEN 'UNPAID'"
            + " WHEN s.status = 'CANCELLED' AND s.refunded_minor = 0 THEN 'CANCELLED'"
            + " WHEN s.status = 'REFUNDED' THEN 'REFUNDED'"
            + DINE_BATCH
            + " WHEN s.refunded_minor = 0 THEN 'PAID'"
            + " WHEN s.refunded_minor < s.pay_amount THEN 'PARTIAL_REFUNDED' ELSE 'REFUNDED' END,"
            + " progress = CASE"
            + " WHEN s.order_channel = 'STORE' THEN 'NONE'"
            + " WHEN s.status = 'CANCELLED' OR (s.status = 'REFUNDED' AND s.completed_at IS NULL) THEN 'CANCELLED'"
            + " WHEN s.status IN ('COMPLETED','REFUNDED') THEN 'DONE'"
            + " WHEN s.status IN ('WAIT_PAY','TO_PAY') THEN 'NEW'"
            + " WHEN s.status = 'FULFILLING' AND s.fulfillment IN ('EXPRESS','MERCHANT_DELIVERY','CHANNEL_DELIVERY') THEN 'DELIVERING'"
            + " WHEN s.ready_at IS NOT NULL AND s.fulfillment IN ('STORE_PICKUP','NEIGHBOR_PICKUP') THEN 'READY_PICKUP'"
            + " WHEN s.ready_at IS NOT NULL AND s.fulfillment = 'CHANNEL_DELIVERY' THEN 'READY_COURIER'"
            + " WHEN s.ready_at IS NOT NULL THEN 'READY_SHIP' ELSE 'PREPARING' END";
}
