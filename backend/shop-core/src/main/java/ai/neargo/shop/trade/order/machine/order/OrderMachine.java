package ai.neargo.shop.trade.order.machine.order;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.order.statemachine.Guard;
import ai.neargo.shop.trade.order.statemachine.StateMachine;

import java.util.Set;

import static ai.neargo.shop.trade.order.machine.order.OrderEvent.*;
import static ai.neargo.shop.trade.order.machine.order.OrderStatus.*;
import static ai.neargo.shop.trade.order.statemachine.Actor.*;

/**
 * 门店订单状态机（订单状态机-完整方案 §3；订单改造 K1 按 订单状态机-2026-12-15 §1 加了 S1、S2、P1–P5、O3b、O12）。
 * 类名暂不改（照 D1b 的收窄原则，所有端切换后的 D7 统一清理）。
 *
 * <p>两条刻意的收窄：<b>部分退款不触发任何迁移</b>（只改退款进度）；
 * <b>人工干预只能做非资金迁移</b>（往前推到履约中 / 已完成），动钱的走售后裁决或对账处置。
 */
public final class OrderMachine {

    private static final Guard<OrderContext> AUTHORIZED = Guard.of(OrderContext::authorized, ErrorCode.FORBIDDEN);
    private static final Guard<OrderContext> NOT_PREPARED = Guard.of(c -> !c.prepared(), ErrorCode.CONFLICT);
    private static final Guard<OrderContext> NO_OPEN_AFTER_SALE =
            Guard.of(c -> !c.openAfterSale(), ErrorCode.CONFLICT);
    private static final Guard<OrderContext> ALL_SHIPPED =
            Guard.of(OrderContext::allLinesShipped, ErrorCode.ORDER_STATE_ILLEGAL);
    private static final Guard<OrderContext> AUTO_RECEIPT_DUE =
            Guard.of(OrderContext::autoReceiptDue, ErrorCode.ORDER_STATE_ILLEGAL);
    private static final Guard<OrderContext> REFUND_COMPLETE =
            Guard.of(OrderContext::fullyRefunded, ErrorCode.ORDER_STATE_ILLEGAL);
    private static final Guard<OrderContext> REMARK = Guard.of(OrderContext::remarkPresent, ErrorCode.BAD_REQUEST);
    private static final Guard<OrderContext> PAID_IN_FULL =
            Guard.of(OrderContext::paidInFull, ErrorCode.ORDER_STATE_ILLEGAL);
    /** 店员、顾客取消（P2）：收过钱、有收款在等结果、已申报线下收款都不许取消；级联（SYSTEM）调用方不带这项事实 */
    private static final Guard<OrderContext> NOTHING_COLLECTED =
            Guard.of(c -> !c.collectionPending(), ErrorCode.CONFLICT);
    private static final Guard<OrderContext> DEADLINE_PASSED =
            Guard.of(OrderContext::deadlinePassed, ErrorCode.ORDER_STATE_ILLEGAL);

    public static final StateMachine<OrderStatus, OrderEvent, OrderContext> MACHINE =
            StateMachine.<OrderStatus, OrderEvent, OrderContext>builder("order")
                    // O1 付款（级联自支付单）：服务类付款即出码
                    .from(WAIT_PAY).on(PAY_CONFIRMED).by(SYSTEM)
                    .toOneOf(Set.of(WAIT_FULFILL, FULFILLING), (f, c) -> c.serviceClass() ? FULFILLING : WAIT_FULFILL)
                    .emit("OrderPaid").add()
                    // O2 取消 / 关单（级联自支付单）；P2 店员、顾客取消：没收过钱、没有收款在等结果
                    .from(WAIT_PAY).on(CANCEL).by(SYSTEM, MERCHANT, BUYER).when(NOTHING_COLLECTED).to(CANCELLED)
                    .emit("StoreOrderCancelled").add()
                    // S1 启动结帐、线上下单
                    .create().on(PLACE).by(BUYER, MERCHANT, SYSTEM).to(WAIT_PAY).emit("StoreOrderPlaced").add()
                    // S2 平台单导入（平台已代收款）
                    .create().on(CHANNEL_IMPORTED).by(CHANNEL, SYSTEM).to(WAIT_FULFILL).emit("StoreOrderPlaced").add()
                    // P1 付清：结帐即交付的到已完成，服务类到履约中，其余待履约（状态机 §1.1、§10 第 2 条）
                    .from(WAIT_PAY).on(PAID).by(SYSTEM).when(PAID_IN_FULL)
                    .toOneOf(Set.of(COMPLETED, FULFILLING, WAIT_FULFILL), OrderMachine::paidTarget)
                    .emit("StoreOrderPaid").add()
                    // 后付点菜单接单：库存已按「未收款」扣下，钱由结账单收（餐饮堂食、外带先吃后付）
                    .from(WAIT_PAY).on(ACCEPT_UNPAID).by(BUYER).when(AUTHORIZED).to(WAIT_FULFILL)
                    .emit("StoreOrderAcceptedUnpaid").add()
                    // P3 逾期：只有设了截止时间的线上单
                    .from(WAIT_PAY).on(PAY_TIMEOUT).by(SYSTEM).when(DEADLINE_PASSED).to(CANCELLED)
                    .emit("StoreOrderCancelled").add()
                    // P4 合并支付单取消、逾期，级联
                    .from(WAIT_PAY).on(GROUP_CANCELLED).by(SYSTEM).to(CANCELLED).emit("StoreOrderCancelled").add()
                    .from(WAIT_PAY).on(GROUP_CLOSED).by(SYSTEM).to(CANCELLED).emit("StoreOrderCancelled").add()
                    // P5 积分确认完成：状态不变，pay_stage 由调用方改
                    .from(WAIT_PAY).on(POINTS_READY).by(SYSTEM).stay().add()
                    // O3b 已备好（线上单）：状态不变，记 ready_at
                    .from(WAIT_FULFILL).on(READY).by(MERCHANT).when(AUTHORIZED, NO_OPEN_AFTER_SALE).stay()
                    .emit("StoreOrderReady").add()
                    // O12 拒单、平台取消、商家取消：还没开始备货；已收的钱原路退（平台单由平台退）
                    .from(WAIT_FULFILL).on(REJECT).by(MERCHANT).when(AUTHORIZED, NOT_PREPARED).to(CANCELLED)
                    .emit("StoreOrderCancelled").add()
                    .from(WAIT_FULFILL).on(MERCHANT_CANCEL).by(MERCHANT).when(AUTHORIZED, NOT_PREPARED).to(CANCELLED)
                    .emit("StoreOrderCancelled").add()
                    .from(WAIT_FULFILL).on(PLATFORM_CANCEL).by(CHANNEL, SYSTEM).to(CANCELLED)
                    .emit("StoreOrderCancelled").add()
                    // O3 开始备货：一次、不改状态；有进行中售后时不许点
                    .from(WAIT_FULFILL).on(PREPARE).by(MERCHANT).when(AUTHORIZED, NOT_PREPARED, NO_OPEN_AFTER_SALE)
                    .stay().emit("OrderPrepared").add()
                    // O4 首张发货单揽收（级联自发货单）
                    .from(WAIT_FULFILL).on(SHIPPED).by(SYSTEM).to(FULFILLING).emit("OrderShipped").add()
                    .from(WAIT_FULFILL).on(SHIP_BY_MERCHANT).by(MERCHANT)
                    .when(AUTHORIZED, NO_OPEN_AFTER_SALE).to(FULFILLING).emit("OrderShipped").add()
                    // O5 自提到店
                    .from(WAIT_FULFILL).on(ARRIVED_AT_PICKUP).by(MERCHANT).when(AUTHORIZED).to(FULFILLING)
                    .emit("OrderArrived").add()
                    // O6 核销：降级单只推进到履约中，由买家确认收口；有进行中售后不收口
                    // （与发货 / 备货 / 自动确认收货同一条：退款还挂着就把单推到完成，售后期与结算计时都从这一刻起算）
                    .from(WAIT_FULFILL, FULFILLING).on(VERIFIED).by(MERCHANT).when(AUTHORIZED, NO_OPEN_AFTER_SALE)
                    .toOneOf(Set.of(FULFILLING, COMPLETED), (f, c) -> c.requireBuyerConfirm() ? FULFILLING : COMPLETED)
                    .emit("OrderVerified").add()
                    // O7 商家标记送达：自送单可能已在「配送中」（FULFILLING），也可能直接从待发货送达；有进行中售后不收口
                    .from(WAIT_FULFILL, FULFILLING).on(DELIVERED_BY_MERCHANT).by(MERCHANT)
                    .when(AUTHORIZED, NO_OPEN_AFTER_SALE).to(COMPLETED)
                    .emit("OrderCompleted").add()
                    // O8 买家确认收货：也可从待履约出发 —— 微信购物订单的「确认收货」组件不等我们标发货
                    .from(WAIT_FULFILL, FULFILLING).on(RECEIPT_CONFIRMED).by(BUYER).when(AUTHORIZED, ALL_SHIPPED).to(COMPLETED)
                    .emit("OrderCompleted").add()
                    // O9 自动确认收货（不是退款，保留自动）；有进行中售后不收口
                    .from(FULFILLING).on(RECEIPT_AUTO_CONFIRMED).by(SYSTEM).when(AUTO_RECEIPT_DUE, NO_OPEN_AFTER_SALE)
                    .to(COMPLETED).emit("OrderCompleted").add()
                    // O10 全部行退完（级联自退款账本）
                    .from(WAIT_FULFILL, FULFILLING, COMPLETED).on(FULLY_REFUNDED).by(SYSTEM).when(REFUND_COMPLETE)
                    .to(REFUNDED).emit("OrderRefunded").add()
                    // O11 人工干预：只能往前推，且不碰钱
                    .from(WAIT_FULFILL, FULFILLING).on(INTERVENE).by(PLATFORM).when(AUTHORIZED, REMARK)
                    .toOneOf(Set.of(FULFILLING, COMPLETED), OrderMachine::interveneTarget)
                    .emit("OrderIntervened").add()
                    .build();

    public static final Set<OrderStatus> TERMINALS = Set.of(CANCELLED, REFUNDED);

    private OrderMachine() {
    }

    /** P1 去向：结帐即交付 → 已完成；服务类 → 履约中；其余 → 待履约 */
    private static OrderStatus paidTarget(OrderStatus from, OrderContext c) {
        if (c.deliveredAtCheckout()) return COMPLETED;
        return c.serviceClass() ? FULFILLING : WAIT_FULFILL;
    }

    /** 干预去向：必须比当前更靠后，且只在 {履约中, 已完成} 里选 */
    private static OrderStatus interveneTarget(OrderStatus from, OrderContext c) {
        OrderStatus to = c.interveneTarget();
        boolean forward = to == COMPLETED || (to == FULFILLING && from == WAIT_FULFILL);
        if (!forward) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        return to;
    }
}
