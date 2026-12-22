package ai.neargo.shop.trade.service;

/**
 * 云端挂单（{@code ord_pos_hold.status}）的状态，只在这里定义；Java 与注解 SQL 都引用它，不写字面量。
 * 变化只有三条：待取 → 已认领（认领），已认领 → 待取（放回，或租约到期后读出时按待取算），已认领 → 已收款（收现金）。
 */
public final class PosHoldStatus {

    /** 待取：已挂出，等收银员认领 */
    public static final String OPEN = "OPEN";
    /** 已认领：一位收银员领走，租约内只有他能收款或放回 */
    public static final String CLAIMED = "CLAIMED";
    /** 已收款：已建门店订单并记了现金 */
    public static final String PAID = "PAID";

    private PosHoldStatus() {
    }
}
