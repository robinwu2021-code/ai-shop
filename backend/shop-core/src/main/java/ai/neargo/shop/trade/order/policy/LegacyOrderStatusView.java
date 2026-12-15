package ai.neargo.shop.trade.order.policy;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.state.TradeStates;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.projection.OrderStatusProjector;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import java.util.List;

/**
 * 库状态 ↔ 契约状态的<b>名字对齐</b>。只做这一件事。
 *
 * <p><b>它曾经做的是另一件事</b>：库状态 × 履约方式 → 展示状态，
 * 产出 {@code ARRIVED} / {@code SHIPPED} 这类词。那个方向解决了真问题
 * （此前三端各写一套词且互不相同，页签一条也匹配不到），
 * 但把乘法的结果命名成了<b>状态</b> —— 于是状态集合会跟着履约数涨：
 * 接服务履约时差点又要加 {@code TO_USE} / {@code TO_SERVE}，
 * 再来一种「同城闪送」还要再加。
 *
 * <p>现在的模型（《订单状态-统一整理》）：<b>状态集合封闭、履约集合开放</b>。
 * 后端下发抽象状态 + 履约方式两个正交的字段，
 * 展示由端上 {@code orderView(status, fulfillment, info)} 决定，三端共用一份。
 * 页签因此变成<b>谓词</b>（状态 + 履约集合），加一种履约不动状态。
 */
public final class LegacyOrderStatusView {

    /** 待付款 */
    public static final String WAIT_PAY = "WAIT_PAY";
    /**
     * 等商家当面收款（线下支付）。
     *
     * <p><b>库里没有这个子单状态</b> —— 线下单的子单停在 {@code WAIT_PAY}，
     * 与线上单一致（刻意如此：给子单也加一个的话，商家待办、售后入口、履约台
     * 三处都要各判一次「这个新状态算不算已付」）。
     *
     * <p>它是**下发口径**上的值，由主单的状态推出（见 {@link #toContract(String, String)}）。
     * 不推的话，买家的订单列表会把线下单显示成「待付款」，
     * 端上据此画一个「去支付」按钮 —— 而这单只能当面把钱给商家，那个按钮点了没用。
     */
    public static final String WAIT_OFFLINE_PAY = ai.neargo.shop.trade.entity.OrdOrder.WAIT_OFFLINE_PAY;
    /** 已付款、等交付方行动。库里叫 {@code WAIT_FULFILL}，同一件事 */
    public static final String PAID = "PAID";
    /**
     * 交付方已行动，等交接完成。<b>显示成什么由履约方式决定</b>，不再拆成两个状态。
     *
     * <p>写成字面量而不是 {@code OrdSubOrder.FULFILLING} 的引用：枚举对账扫的是
     * 字面量，写成引用它就看不见 —— 而「看不见」与「两端不一致」在报告里长得一样。
     */
    public static final String FULFILLING = "FULFILLING";
    /*
     * ⚠️ 这里曾有 `SHIPPED`（已发货）与 `ARRIVED`（已到自提点）两个常量。
     * 它们**不是状态**，是 `FULFILLING × 履约方式` 的组合冒充状态 ——
     * 代价是每加一种履约就要加一批（服务类差点又加了 TO_USE / TO_SERVE）。
     * 2026-08-17 三端一起迁到「抽象状态 + 履约方式」后删除。
     */
    public static final String COMPLETED = "COMPLETED";
    public static final String CANCELLED = "CANCELLED";
    public static final String REFUNDED = "REFUNDED";

    private LegacyOrderStatusView() {
    }

    /**
     * 库状态 → <b>契约状态</b>（抽象，与履约无关）。
     *
     * <p>只做一件事：把库里的 {@code WAIT_FULFILL} 归一成端上契约的 {@code PAID}
     * （同一件事的两个名字），其余原样。<b>不再乘履约方式</b> ——
     * 那个乘法的结果（{@code ARRIVED} / {@code SHIPPED}）不是状态，
     * 是组合冒充状态，每加一种履约就要加一批。
     *
     * <p>展示由端上的 {@code orderView(status, fulfillment, info)} 决定，
     * 三端共用一份映射。见《订单状态-统一整理》。
     */
    /**
     * 带主单状态的重载：<b>主单说「等当面收款」时，下发口径跟着它</b>。
     *
     * <p>子单那一列不动 —— 读它的那三处（商家待办、售后入口、履约台）
     * 关心的是「货走到哪了」，与钱怎么收无关。
     */
    public static String toContract(String subStatus, String mainStatus) {
        // 订单服务 2.0 接线：口径唯一处在投影器（多认一格：主单 CLOSED → CANCELLED）
        return OrderStatusProjector.contract(subStatus, mainStatus);
    }

    public static String toContract(String status) {
        if (status == null || TradeStates.in(TradeStates.UNPAID, status)) {
            return WAIT_PAY;
        }
        return TradeStates.in(TradeStates.TO_FULFILL, status) ? PAID : status;
    }

    /** 积分受理未完成（契约 {@code POINTS_PROCESSING}）：子单停在待付款，只能从主单认出来 */
    public static final String POINTS_PROCESSING = "POINTS_PROCESSING";


    /** 主单在等当面收款的那些订单号（线下单的子单停在 WAIT_PAY，只能从主单认出来） */
    private static final String OFFLINE_PENDING_ORDERS =
            "select pay_group_no from ord_pay_group where status in " + sqlIn(TradeStates.TO_OFF_PAY);
    /** 主单积分待确认的那些订单号 */
    private static final String POINTS_PENDING_ORDERS =
            "select pay_group_no from ord_pay_group where status in " + sqlIn(TradeStates.TO_POINTS);

    /** 常量集合 → SQL 的 {@code ('A','B')}；只用于本类的固定状态值，不接端上输入 */
    private static String sqlIn(java.util.Set<String> codes) {
        return codes.stream().sorted().map(c -> "'" + c + "'")
                .collect(java.util.stream.Collectors.joining(",", "(", ")"));
    }

    /**
     * 商家 / 运营列表的状态筛选：在 {@link #toStored(String)} 之上<b>把「待收款」与「待付款」分开</b>。
     *
     * <p>「待收款」（{@code WAIT_OFFLINE_PAY}）不是子单状态，{@code toStored} 不认它、返回空集＝不过滤，
     * 于是 b-app 的「待收款」页签列出的是<b>全部订单</b>；反过来「待付款」又会混进货到付款单。
     * 两处都按主单状态切开。
     */
    public static void applyMerchantFilter(LambdaQueryWrapper<OrdSubOrder> w, String view) {
        if (view == null || view.isBlank()) {
            return;
        }
        if (WAIT_OFFLINE_PAY.equals(view)) {
            w.in(OrdSubOrder::getStatus, TradeStates.UNPAID).inSql(OrdSubOrder::getPayGroupNo, OFFLINE_PENDING_ORDERS);
            return;
        }
        if (POINTS_PROCESSING.equals(view)) {
            w.in(OrdSubOrder::getStatus, TradeStates.UNPAID).inSql(OrdSubOrder::getPayGroupNo, POINTS_PENDING_ORDERS);
            return;
        }
        if (WAIT_PAY.equals(view)) {
            w.in(OrdSubOrder::getStatus, TradeStates.UNPAID)
                    .notInSql(OrdSubOrder::getPayGroupNo, OFFLINE_PENDING_ORDERS)
                    .notInSql(OrdSubOrder::getPayGroupNo, POINTS_PENDING_ORDERS);
            return;
        }
        List<String> stored = toStored(view);
        /*
         * 不认识的值回 400（订单页完整方案 S10）。此前当作「不过滤」：端上传错一个词，
         * 拿到的是全部订单，页签看起来有数据、只是数据不对，比空列表更难发现。
         */
        if (stored.isEmpty()) {
            throw new BizDetailedException(ErrorCode.BAD_REQUEST,
                    java.util.Map.of("reason", "ORDER_STATUS_UNKNOWN", "status", view));
        }
        w.in(OrdSubOrder::getStatus, stored);
    }

    /**
     * 反向：端上传来的展示状态 → 该查库里的哪些状态。
     *
     * <p>返回空集合表示<b>这个词不对应任何库状态</b>，调用方应当当作「不过滤」处理 ——
     * 而不是查出零条。未知筛选值让列表变空，看起来就是「一件都没有」，
     * 而真相是端上传了一个后端不认识的词（这正是这次要修的那个 bug 的形状）。
     */
    public static List<String> toStored(String view) {
        if (view == null || view.isBlank()) {
            return List.of();
        }
        return switch (view) {
            // 待履约、待付款各有短值与旧值两种写法（TradeStates），都要查
            case PAID, "TO_FULFILL", OrdSubOrder.WAIT_FULFILL -> List.copyOf(new java.util.TreeSet<>(TradeStates.TO_FULFILL));
            case WAIT_PAY, "TO_PAY" -> List.copyOf(new java.util.TreeSet<>(TradeStates.UNPAID));
            // FULFILLING 既是契约状态也是库状态，同名同义
            case OrdSubOrder.FULFILLING -> List.of(OrdSubOrder.FULFILLING);
            case COMPLETED, CANCELLED, REFUNDED -> List.of(view);
            default -> List.of();
        };
    }
}
