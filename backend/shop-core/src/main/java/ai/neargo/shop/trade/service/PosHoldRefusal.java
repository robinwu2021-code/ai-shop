package ai.neargo.shop.trade.service;

/**
 * 挂单认领对不上时回 {@code CONFLICT}，{@code data.reason} 取这里的值，收银机据此提示不同的处理
 * （TDD-收银读端补字段与小修 §2.5）。
 */
public final class PosHoldRefusal {

    /** 响应 {@code data} 里的键 */
    public static final String REASON = "reason";

    /** 已建单或已收款 */
    public static final String SETTLED = "SETTLED";

    /** 整张挂单过了时限，要重新挂 */
    public static final String HOLD_EXPIRED = "HOLD_EXPIRED";

    /** 此刻有另一次有效的认领：别人，或同一个人用另一个令牌领的 */
    public static final String TAKEN = "TAKEN";

    /** 这次认领已经不算数（租约到了或已放回），挂单在待取，可以再认领 */
    public static final String LEASE_EXPIRED = "LEASE_EXPIRED";

    private PosHoldRefusal() {
    }
}
