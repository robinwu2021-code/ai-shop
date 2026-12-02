package ai.neargo.shop.spi.user;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;

import java.util.Map;

/**
 * 门店「能不能接单 / 已有单还能不能履约」的<b>唯一</b>定义（TDD-门店状态三维拆分 §2）。
 *
 * <p>门店状态拆成三个正交维度 + 套餐只读：
 * <ul>
 *   <li>生命周期 {@code status}：PENDING_OPEN / ACTIVE / DISABLED（商家停用）/ CLOSED（终态）；</li>
 *   <li>营业 {@code business_state}：OPEN / PAUSED（{@code pause_reason}：OPS / ENTITY_FROZEN）；</li>
 *   <li>下线 {@code offline_violation_no}：非空 = 被运营强制下线；</li>
 *   <li>套餐只读 {@code plan_suspended}。</li>
 * </ul>
 *
 * <p><b>能接单</b> = 在用 ∧ 营业 ∧ 未下线 ∧ 非套餐只读，库里落成生成列 {@code accepting_orders}；
 * SQL 一律读那一列，Java 侧（已经拿到一行时）用 {@link #acceptsOrders}，两处同一个式子。
 * <b>已有单照常履约</b> = 生命周期 ACTIVE/DISABLED ∧ 未下线，只在这里定义（{@link #servesExistingOrders}
 * 与 {@link #SERVES_EXISTING_SQL}）。
 *
 * <p>放在 shop-base 而不是商家模块：下单、目录、价格在 shop-core，要读同一个定义。
 */
public final class StoreAvailability {
    private StoreAvailability() {
    }

    public static final String PENDING_OPEN = "PENDING_OPEN";
    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";
    public static final String CLOSED = "CLOSED";

    public static final String OPEN = "OPEN";
    public static final String PAUSED = "PAUSED";

    public static final String PAUSE_OPS = "OPS";
    public static final String PAUSE_ENTITY_FROZEN = "ENTITY_FROZEN";

    /**
     * 端口里的「可用度码」（{@link StoreDirectoryPort.StoreCard#status()}、{@link StoreDirectoryPort#statuses}、
     * {@code StoreFront.status}、{@code StoreProfile.status}）：只回答买家侧要的那件事。
     * {@code ACTIVE} = 能接单；{@code READONLY} = 不接新单、已有单照常（停用、停业、套餐只读）；
     * {@code SUSPENDED} = 强制下线；其余原样给生命周期（PENDING_OPEN / CLOSED）。
     * 与 API 响应里的 {@code status}（= 生命周期）不是一回事：API 给的是 {@link StoreState}。
     */
    public static final String CODE_READONLY = "READONLY";
    public static final String CODE_SUSPENDED = "SUSPENDED";

    /** 不能接单的原因（错误码 70110 的 {@code data.reason}） */
    public static final String REASON_LIFECYCLE = "LIFECYCLE";
    public static final String REASON_PAUSED = "PAUSED";
    public static final String REASON_OFFLINE = "OFFLINE";
    public static final String REASON_PLAN = "PLAN";

    /** 「已有单照常履约」的 SQL 片段，{@code a} 为门店表别名（可空串 = 不带别名） */
    public static String servesExistingSql(String a) {
        String p = a == null || a.isBlank() ? "" : a + ".";
        return "(" + p + "status IN ('ACTIVE','DISABLED') AND " + p + "offline_violation_no IS NULL)";
    }

    public static final String SERVES_EXISTING_SQL = servesExistingSql("");

    public static boolean acceptsOrders(String lifecycle, String businessState, String offlineViolationNo,
                                        boolean planSuspended) {
        return ACTIVE.equals(lifecycle)
                && (businessState == null || OPEN.equals(businessState))
                && (offlineViolationNo == null || offlineViolationNo.isBlank())
                && !planSuspended;
    }

    public static boolean servesExistingOrders(String lifecycle, String offlineViolationNo) {
        return (ACTIVE.equals(lifecycle) || DISABLED.equals(lifecycle))
                && (offlineViolationNo == null || offlineViolationNo.isBlank());
    }

    /** 买家侧可见（进附近、搜索、商品可见）= 能接单。停业店主页显示「暂停营业」但不进附近 */
    public static boolean visibleToCustomers(StoreState s) {
        return s != null && s.acceptingOrders();
    }

    public static boolean servesExistingOrders(StoreState s) {
        return s != null && (ACTIVE.equals(s.lifecycle()) || DISABLED.equals(s.lifecycle())) && !s.offline();
    }

    /** 端口可用度码，见 {@link #CODE_READONLY} */
    public static String code(StoreState s) {
        if (s.acceptingOrders()) return ACTIVE;
        if (s.offline()) return CODE_SUSPENDED;
        if (servesExistingOrders(s)) return CODE_READONLY;
        return s.lifecycle();
    }

    /** 不能接单的原因；能接单时为空。优先级：生命周期 → 下线 → 停业 → 套餐 */
    public static String rejectionReason(StoreState s) {
        if (s == null || s.acceptingOrders()) return null;
        if (!ACTIVE.equals(s.lifecycle())) return REASON_LIFECYCLE;
        if (s.offline()) return REASON_OFFLINE;
        if (PAUSED.equals(s.businessState())) return REASON_PAUSED;
        if (s.planSuspended()) return REASON_PLAN;
        return REASON_LIFECYCLE;
    }

    /** 不能接单就抛 70110，{@code data.reason} 给出原因 */
    public static void requireAcceptingOrders(StoreState s) {
        String reason = rejectionReason(s);
        if (reason != null) {
            throw new BizDetailedException(ErrorCode.STORE_NOT_ACCEPTING_ORDERS, Map.of("reason", reason));
        }
    }
}
