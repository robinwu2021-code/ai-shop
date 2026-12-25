package ai.neargo.shop.trade.order.machine.collection;

import ai.neargo.shop.store.entity.OrdTerminalPayment;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

/**
 * 收款尝试（{@code ord_terminal_payment}：刷卡、收款码、付款链接）的状态、分组和允许的变化，只写在这里。
 * 刷卡和收款码两个服务都用 {@link #move} 或 {@link #settle} 改状态，别处不直接写 {@code status} 列
 * （{@code CollectionAttemptStatusGateTest}）。
 */
public final class CollectionAttemptStatus {

    public static final String CREATING = "CREATING", PENDING = "PENDING", UNKNOWN = "UNKNOWN", CLOSING = "CLOSING",
            EXCEPTION = "EXCEPTION", SUCCEEDED = "SUCCEEDED", FAILED = "FAILED", EXPIRED = "EXPIRED",
            CANCELLED = "CANCELLED", RETURNED = "RETURNED",
            /** 收款码 / 付款链接被换码替下（ADR-071 Q1）：不占子单；near-pay 拒绝换码时改回 PENDING */
            REPLACED = "REPLACED";

    /** 占着门店订单：有这些状态的行就不许再发起、不许取消（代码在订单行锁内查） */
    public static final Set<String> ACTIVE = Set.of(CREATING, PENDING, UNKNOWN, CLOSING, EXCEPTION);
    /** 还要向支付服务回查才能定的；与生成列 active_key 同一集合，唯一键保证一单只有一笔。异常收款不在内，可与在收的并存 */
    public static final Set<String> UNRESOLVED = Set.of(CREATING, PENDING, UNKNOWN, CLOSING);
    /** 没收到钱就了结的：放开了子单，但渠道可能之后才付成，了结后一段时间内还要回查 */
    public static final Set<String> ENDED = Set.of(EXPIRED, CANCELLED);
    /** {@link #ACTIVE} 的 SQL 写法 */
    public static final String ACTIVE_SQL = "('CREATING','PENDING','UNKNOWN','CLOSING','EXCEPTION')";

    private static final Set<String> RESULTS = Set.of(SUCCEEDED, EXCEPTION, EXPIRED, CANCELLED);

    /** 允许的变化。没成的、过期的、取消的仍可能晚到一笔真付款，所以能到已收或异常 */
    static final Map<String, Set<String>> NEXT = Map.ofEntries(
            Map.entry(CREATING, with(RESULTS, PENDING, UNKNOWN, CLOSING, FAILED)),
            Map.entry(UNKNOWN, with(RESULTS, PENDING, CLOSING, FAILED)),
            Map.entry(PENDING, with(RESULTS, PENDING, CLOSING, REPLACED)),
            Map.entry(CLOSING, with(RESULTS, CLOSING, CREATING, UNKNOWN, PENDING)),
            Map.entry(FAILED, Set.of(SUCCEEDED, EXCEPTION)),
            Map.entry(EXPIRED, Set.of(SUCCEEDED, EXCEPTION)),
            Map.entry(CANCELLED, Set.of(SUCCEEDED, EXCEPTION)),
            Map.entry(REPLACED, Set.of(PENDING)),
            Map.entry(EXCEPTION, Set.of(RETURNED)),
            Map.entry(SUCCEEDED, Set.of()),
            Map.entry(RETURNED, Set.of()));

    private CollectionAttemptStatus() {
    }

    /** 当前状态在 {@code from} 里才改成 {@code to}；占用中的清掉收尾时间，不占用的记上 */
    public static UpdateWrapper<OrdTerminalPayment> move(String tenantNo, String attemptNo, Set<String> from, String to,
                                                         LocalDateTime now) {
        return checked(tenantNo, attemptNo, from, to).set("settled_at", ACTIVE.contains(to) ? null : now)
                .set("updated_at", now).setSql("version=version+1");
    }

    /**
     * 支付结果落定（已收、判为异常）：规则同 {@link #move}，收尾时间一律记上 —— 异常收款虽然还占着订单，
     * 钱已经到帐，到帐时刻要留给对帐与退回。
     */
    public static UpdateWrapper<OrdTerminalPayment> settle(String tenantNo, String attemptNo, Set<String> from,
                                                           String to, LocalDateTime now) {
        return checked(tenantNo, attemptNo, from, to).set("settled_at", now).set("updated_at", now)
                .setSql("version=version+1");
    }

    private static UpdateWrapper<OrdTerminalPayment> checked(String tenantNo, String attemptNo, Set<String> from,
                                                             String to) {
        for (String f : from) {
            if (!NEXT.get(f).contains(to)) throw new IllegalArgumentException("收款尝试不能从 " + f + " 改到 " + to);
        }
        return new UpdateWrapper<OrdTerminalPayment>().eq("tenant_no", tenantNo).eq("attempt_no", attemptNo)
                .in("status", from).set("status", to);
    }

    private static Set<String> with(Set<String> base, String... more) {
        var all = new java.util.HashSet<>(base);
        all.addAll(Set.of(more));
        return Set.copyOf(all);
    }
}
