package ai.neargo.shop.trade.service;

/**
 * 云端挂单（{@code ord_pos_hold.status}）的状态，只在这里定义；Java 与注解 SQL 都引用它，不写字面量。
 * 变化：待取 → 已认领（认领）；已认领 → 待取（放回，或租约到期后读出时按待取算）；已认领 → 已建单（按报价建门店订单）；
 * 已认领 → 已收款（旧现金入口，建单和收现金一次做完）。已建单、已收款都是终态。
 */
public final class PosHoldStatus {

    /** 待取：已挂出，等收银员认领 */
    public static final String OPEN = "OPEN";
    /** 已认领：一位收银员领走，租约内只有他能收款或放回 */
    public static final String CLAIMED = "CLAIMED";
    /** 已建单：按报价建了门店订单，收没收钱看那张订单（TDD-挂单认领按报价建单） */
    public static final String ORDERED = "ORDERED";
    /** 已收款：旧现金入口建了门店订单并记了现金 */
    public static final String PAID = "PAID";

    private PosHoldStatus() {
    }
}
