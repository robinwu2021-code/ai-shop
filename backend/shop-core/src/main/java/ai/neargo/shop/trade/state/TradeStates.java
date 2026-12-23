package ai.neargo.shop.trade.state;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderMachine;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.machine.payment.PaymentContext;
import ai.neargo.shop.trade.order.machine.payment.PaymentEvent;
import ai.neargo.shop.trade.order.machine.payment.PaymentMachine;
import ai.neargo.shop.trade.order.machine.payment.PaymentStatus;
import ai.neargo.shop.trade.order.statemachine.Actor;
import java.util.Map;
import java.util.Set;

/**
 * T7 状态机唯一入口（TDD-主干挂接端口 §2.7）：交易库（{@code ord_order}、{@code ord_sub_order}）的状态迁移
 * 先由 {@link PaymentMachine}/{@link OrderMachine} 算出，再换成库里的值。订单改造 D3（2026-12-15）起只写长名
 * （与枚举同名；状态列已放宽到 24），读的一方仍认旧行的短写 TO_FULFILL / TO_OFF_PAY / TO_POINTS / TO_PAY。
 * 写库方用返回的短值做 {@code WHERE status IN (…) AND version=?} 围栏。
 */
public final class TradeStates {

    private static final Map<PaymentStatus, String> PAYMENT_CODE = Map.of(
            PaymentStatus.POINTS_PENDING, OrdOrder.POINTS_PENDING,
            PaymentStatus.WAIT_PAY, OrdOrder.WAIT_PAY,
            PaymentStatus.WAIT_OFFLINE_PAY, OrdOrder.WAIT_OFFLINE_PAY,
            PaymentStatus.PAID, OrdOrder.PAID,
            PaymentStatus.CANCELLED, OrdOrder.CANCELLED,
            PaymentStatus.CLOSED, OrdOrder.CLOSED);
    private static final Map<OrderStatus, String> ORDER_CODE = Map.of(
            OrderStatus.WAIT_PAY, OrdSubOrder.WAIT_PAY,
            OrderStatus.WAIT_FULFILL, OrdSubOrder.WAIT_FULFILL,
            OrderStatus.FULFILLING, OrdSubOrder.FULFILLING,
            OrderStatus.COMPLETED, OrdSubOrder.COMPLETED,
            OrderStatus.CANCELLED, OrdSubOrder.CANCELLED,
            OrderStatus.REFUNDED, OrdSubOrder.REFUNDED);
    /** 设计注释里的「待付款」写法 {@code TO_PAY} 与 {@code WAIT_PAY} 同义（T1-Q1）。 */
    public static final Set<String> UNPAID = Set.of(OrdOrder.WAIT_PAY, "TO_PAY");
    /*
     * 短值收口（TDD-零售域对齐门店交易库 §2.9、R7）之前，库里同一个状态有两种写法：本类写短值，
     * 其余写库方还写旧值。读的一方两种都认，否则同一状态的单一半筛不到、一半进状态机就报非法
     * （订单页完整方案 S04）。收口后旧值从集合里删掉即可。
     */
    /** 子单已付款待履约：短值 {@code TO_FULFILL}，旧值 {@code WAIT_FULFILL} */
    public static final Set<String> TO_FULFILL = Set.of("TO_FULFILL", OrdSubOrder.WAIT_FULFILL);
    /** 支付单待当面收款：短值 {@code TO_OFF_PAY}，旧值 {@code WAIT_OFFLINE_PAY} */
    public static final Set<String> TO_OFF_PAY = Set.of("TO_OFF_PAY", OrdOrder.WAIT_OFFLINE_PAY);
    /** 支付单积分待确认：短值 {@code TO_POINTS}，旧值 {@code POINTS_PENDING} */
    public static final Set<String> TO_POINTS = Set.of("TO_POINTS", OrdOrder.POINTS_PENDING);

    /** {@code codes} 里有没有 {@code code}；空值算没有（{@code Set.of} 的 contains 遇到 null 会抛异常） */
    public static boolean in(Set<String> codes, String code) {
        return code != null && codes.contains(code);
    }

    private TradeStates() {
    }

    /** 支付单迁移；{@code current} 为 null 表示创建。返回迁移后的库内短值。 */
    public static String payment(String current, PaymentEvent event, Actor actor, PaymentContext ctx) {
        PaymentStatus from = current == null ? null : paymentStatus(current);
        return PAYMENT_CODE.get(PaymentMachine.MACHINE.fire(from, event, actor, ctx).to());
    }

    /** 子订单迁移。返回迁移后的库内短值。 */
    public static String order(String current, OrderEvent event, Actor actor, OrderContext ctx) {
        return ORDER_CODE.get(OrderMachine.MACHINE.fire(orderStatus(current), event, actor, ctx).to());
    }

    public static String code(PaymentStatus s) {
        return PAYMENT_CODE.get(s);
    }

    public static PaymentStatus paymentStatus(String code) {
        if ("TO_PAY".equals(code)) return PaymentStatus.WAIT_PAY;
        if (in(TO_OFF_PAY, code)) return PaymentStatus.WAIT_OFFLINE_PAY;
        if (in(TO_POINTS, code)) return PaymentStatus.POINTS_PENDING;
        for (var e : PAYMENT_CODE.entrySet()) {
            if (e.getValue().equals(code)) return e.getKey();
        }
        throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
    }

    public static OrderStatus orderStatus(String code) {
        if ("TO_PAY".equals(code)) return OrderStatus.WAIT_PAY;
        if (in(TO_FULFILL, code)) return OrderStatus.WAIT_FULFILL;
        for (var e : ORDER_CODE.entrySet()) {
            if (e.getValue().equals(code)) return e.getKey();
        }
        throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
    }

    /** 状态与版本同时围住的一次写：0 行即被别人抢先。 */
    public static BizException lost() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}
