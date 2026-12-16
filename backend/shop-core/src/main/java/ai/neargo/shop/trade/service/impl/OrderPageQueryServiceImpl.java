package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.OrderPageQueryService;
import ai.neargo.shop.common.time.BusinessCalendar;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

import static ai.neargo.shop.trade.service.StoreOrderService.KIND_DINE_BATCH;
import static ai.neargo.shop.trade.service.StoreOrderService.KIND_NORMAL;
import static ai.neargo.shop.trade.service.StoreOrderService.KIND_QUICK_PAY;

/** {@link OrderPageQueryService}：条件全落在 {@code ord_store_order} 的投影列上，走 D4 的 I1–I3 索引 */
@Service
public class OrderPageQueryServiceImpl implements OrderPageQueryService {

    static final Set<String> CHANNELS = Set.of("STORE", "ONLINE", "PLATFORM");
    static final Set<String> PAY_STATES = Set.of("UNPAID", "PAID", "PARTIAL_REFUNDED", "REFUNDED", "CANCELLED",
            "PLATFORM_PAID");
    static final Set<String> PROGRESSES = Set.of("NEW", "PREPARING", "READY_PICKUP", "READY_SHIP", "READY_COURIER",
            "DELIVERING", "DONE", "CANCELLED");

    static final Set<String> KINDS = Set.of(KIND_NORMAL, KIND_QUICK_PAY, KIND_DINE_BATCH);
    static final String CASH = "CASH";
    static final Set<String> ENTRIES = Stream.of(CollectionEntry.TERMINAL, CollectionEntry.COLLECT, Set.of(CASH))
            .flatMap(Set::stream).collect(Collectors.toUnmodifiableSet());

    private final SubOrderMapper subOrders;
    private final OrderItemMapper items;
    private final TerminalPaymentMapper attempts;
    private final StoreOrderRefundMapper refunds;

    public OrderPageQueryServiceImpl(SubOrderMapper subOrders, OrderItemMapper items, TerminalPaymentMapper attempts,
            StoreOrderRefundMapper refunds) {
        this.subOrders = subOrders;
        this.items = items;
        this.attempts = attempts;
        this.refunds = refunds;
    }

    @Override
    public Page page(String merchantNo, Collection<String> storeNos, Query q) {
        if (storeNos != null && storeNos.isEmpty()) return new Page(List.of(), null);
        boolean store = storeOnly(q);
        String time = store ? "checkout_at" : "created_at";
        var w = where(merchantNo, storeNos, q, true, true);
        if (q.cursor() != null && !q.cursor().isBlank()) {
            long[] c = decode(q.cursor());
            LocalDateTime at = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(c[0]), zone());
            w.and(x -> x.lt(time, at).or(y -> y.eq(time, at).lt("id", c[1])));
        }
        int size = Math.max(1, Math.min(q.size(), 50));
        w.orderByDesc(time).orderByDesc("id").last("LIMIT " + (size + 1));
        List<OrdSubOrder> rows = unscoped(() -> subOrders.selectList(w));
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            var last = rows.getLast();
            LocalDateTime at = store ? last.getCheckoutAt() : last.getCreatedAt();
            next = encode(at.atZone(zone()).toInstant().toEpochMilli(), last.getId());
        }
        return new Page(rows(rows), next);
    }

    @Override
    public Map<String, Long> summary(String merchantNo, Collection<String> storeNos, Query q) {
        if (storeNos != null && storeNos.isEmpty()) return Map.of();
        boolean store = storeOnly(q);
        String key = store ? "pay_state" : "progress";
        var w = where(merchantNo, storeNos, q, !store, store);
        w.select(key + " AS k", "COUNT(*) AS n").groupBy(key);
        var out = new LinkedHashMap<String, Long>();
        for (var m : unscoped(() -> subOrders.selectMaps(w))) {
            Object k = m.containsKey("k") ? m.get("k") : m.get("K");
            Object n = m.containsKey("n") ? m.get("n") : m.get("N");
            if (k != null) out.put(k.toString(), ((Number) n).longValue());
        }
        return out;
    }

    // ------------------------------------------------------------------ 条件

    private static boolean storeOnly(Query q) {
        if (q.orderChannels() == null || q.orderChannels().isEmpty()
                || !CHANNELS.containsAll(q.orderChannels())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        boolean store = q.orderChannels().contains("STORE");
        if (store && q.orderChannels().size() > 1) throw BizException.of(ErrorCode.BAD_REQUEST);
        return store;
    }

    private QueryWrapper<OrdSubOrder> where(String merchantNo, Collection<String> storeNos, Query q,
                                            boolean withPayState, boolean withProgress) {
        boolean store = storeOnly(q);
        String time = store ? "checkout_at" : "created_at";
        var w = new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN").eq("entity_no", merchantNo).eq("deleted", 0);
        if (storeNos != null) w.in("store_no", storeNos);
        if (store) w.eq("order_channel", "STORE");
        else w.in("order_channel", q.orderChannels());
        if (withPayState && q.payStates() != null && !q.payStates().isEmpty()) {
            if (!PAY_STATES.containsAll(q.payStates())) throw BizException.of(ErrorCode.BAD_REQUEST);
            w.in("pay_state", q.payStates());
        }
        if (withProgress && q.progresses() != null && !q.progresses().isEmpty()) {
            if (!PROGRESSES.containsAll(q.progresses())) throw BizException.of(ErrorCode.BAD_REQUEST);
            w.in("progress", q.progresses());
        }
        if ("RETAIL".equals(q.caller())) {
            w.and(x -> x.eq("caller", "RETAIL").or().isNull("caller"));
        } else if (q.caller() != null && !q.caller().isBlank()) {
            w.eq("caller", q.caller());
        }
        if (q.orderKinds() == null || q.orderKinds().isEmpty()) {
            w.ne("order_kind", KIND_QUICK_PAY);
        } else {
            if (!KINDS.containsAll(q.orderKinds())) throw BizException.of(ErrorCode.BAD_REQUEST);
            w.in("order_kind", q.orderKinds());
        }
        if (q.entries() != null && !q.entries().isEmpty()) entries(w, q.entries());
        if (q.q() != null && !q.q().isBlank()) search(w, q.q().trim());
        if (q.from() != null) w.ge(time, BusinessCalendar.current().dayStartLocal(q.from()));
        if (q.to() != null) w.lt(time, BusinessCalendar.current().dayStartLocal(q.to().plusDays(1)));
        return w;
    }

    /** 付成的按付成的那次算；没付成的按还有效（或到期、撤回）的尝试算，被换掉、建失败的不算 */
    private static void entries(QueryWrapper<OrdSubOrder> w, List<String> entries) {
        if (!ENTRIES.containsAll(entries)) throw BizException.of(ErrorCode.BAD_REQUEST);
        List<String> attempted = entries.stream().filter(e -> !CASH.equals(e)).toList();
        String in = "'" + String.join("','", attempted) + "'";
        w.and(x -> {
            if (!attempted.isEmpty()) {
                x.exists("SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no='MAIN'"
                        + " AND t.store_order_no=ord_store_order.store_order_no AND t.entry IN (" + in + ") AND (t.status='SUCCEEDED'"
                        + " OR (ord_store_order.pay_state IN ('UNPAID','CANCELLED') AND t.status NOT IN ('FAILED','REPLACED')))");
            }
            if (entries.contains(CASH)) {
                x.or().exists("SELECT 1 FROM ord_payment p WHERE p.tenant_no='MAIN'"
                        + " AND p.store_order_no=ord_store_order.store_order_no AND p.source='OFFLINE' AND p.method='CASH'"
                        + " AND p.purpose='PAY' AND p.status IN ('CONFIRMED','REVERSED') AND p.deleted=0");
            }
        });
    }

    private static void search(QueryWrapper<OrdSubOrder> w, String q) {
        if (!q.matches("[A-Za-z0-9_.:-]{1,100}")) throw BizException.of(ErrorCode.BAD_REQUEST);
        w.and(x -> {
            x.eq("store_order_no", q).or().eq("client_order_no", q)
                    .or().exists("SELECT 1 FROM ord_payment p WHERE p.tenant_no='MAIN'"
                            + " AND p.store_order_no=ord_store_order.store_order_no AND p.pay_order_no={0}", q)
                    .or().exists("SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no='MAIN'"
                            + " AND t.store_order_no=ord_store_order.store_order_no AND t.pay_order_no={0}", q);
            if (q.length() >= 4) x.or().likeLeft("store_order_no", q);
            if (q.matches("\\d{4}")) {
                x.or().exists("SELECT 1 FROM ord_terminal_payment t WHERE t.tenant_no='MAIN'"
                        + " AND t.store_order_no=ord_store_order.store_order_no AND t.card_masked LIKE {0}", "%" + q);
            }
            if (q.matches("\\d{1,9}(\\.\\d{1,2})?")) {
                x.or().eq("pay_amount", new java.math.BigDecimal(q).movePointRight(2).longValueExact());
            }
        });
    }

    // ------------------------------------------------------------------ 行

    private List<Row> rows(List<OrdSubOrder> subs) {
        if (subs.isEmpty()) return List.of();
        List<String> nos = subs.stream().map(OrdSubOrder::getStoreOrderNo).toList();
        Map<String, String> firstTitle = new HashMap<>();
        Map<String, Integer> count = new HashMap<>();
        for (OrdItem item : unscoped(() -> items.selectList(new QueryWrapper<OrdItem>().eq("tenant_no", "MAIN")
                .in("store_order_no", nos).orderByAsc("store_order_no").orderByAsc("line_no")))) {
            firstTitle.putIfAbsent(item.getStoreOrderNo(), item.getTitle());
            count.merge(item.getStoreOrderNo(), item.getQty() == null ? 0 : item.getQty(), Integer::sum);
        }
        Map<String, String> last4 = new HashMap<>();
        Map<String, OrdTerminalPayment> shown = new HashMap<>();
        for (OrdTerminalPayment a : unscoped(() -> attempts.selectList(new QueryWrapper<OrdTerminalPayment>()
                .eq("tenant_no", "MAIN").in("store_order_no", nos).orderByAsc("id")))) {
            // 付成的那次优先，没付成取最近一次
            shown.merge(a.getStoreOrderNo(), a,
                    (was, now) -> "SUCCEEDED".equals(was.getStatus()) && !"SUCCEEDED".equals(now.getStatus()) ? was : now);
            if (a.getCardMasked() == null || a.getPaidMinor() == null || a.getPaidMinor() <= 0) continue;
            String digits = a.getCardMasked().replaceAll("[^0-9]", "");
            if (digits.length() >= 4) last4.put(a.getStoreOrderNo(), digits.substring(digits.length() - 4));
        }
        Map<String, String> refundStates = new HashMap<>();
        for (var r : unscoped(() -> refunds.states(nos))) refundStates.put(r.storeOrderNo(), r.state());
        var out = new ArrayList<Row>(subs.size());
        for (OrdSubOrder s : subs) {
            OrdTerminalPayment a = shown.get(s.getStoreOrderNo());
            boolean cash = (a == null || !"SUCCEEDED".equals(a.getStatus())) && s.getPaySummary() != null
                    && s.getPaySummary().contains(CASH);
            out.add(new Row(s.getStoreOrderNo(), s.getStoreOrderNo(), s.getPayGroupNo(), s.getStoreNo(),
                    s.getOrderChannel(), s.getCaller(), s.getStatus(), s.getPayState(), s.getProgress(),
                    s.getPaySummary(), s.getFulfillment(), nz(s.getPayAmount()), nz(s.getRefundedMinor()),
                    s.getCurrency(), firstTitle.get(s.getStoreOrderNo()), count.getOrDefault(s.getStoreOrderNo(), 0),
                    last4.get(s.getStoreOrderNo()), millis(s.getCheckoutAt()), nz(millis(s.getCreatedAt())),
                    s.getPaidAt(), s.getOrderKind(), s.getRemark(), s.getOperatorNo(),
                    cash ? CASH : a == null ? null : a.getEntry(), a == null ? null : a.getPayOrderNo(),
                    a == null ? null : collectState(a.getStatus()), refundStates.get(s.getStoreOrderNo())));
        }
        return out;
    }

    private static String collectState(String attemptStatus) {
        return switch (attemptStatus) {
            case "PENDING", "CLOSING" -> "COLLECTING";
            case "CREATING", "UNKNOWN", "EXCEPTION" -> "TO_CONFIRM";
            default -> null;
        };
    }

    // ------------------------------------------------------------------ 工具

    private static ZoneId zone() {
        return ZoneId.systemDefault();
    }

    private static Long millis(LocalDateTime t) {
        return t == null ? null : t.atZone(zone()).toInstant().toEpochMilli();
    }

    private static long nz(Long v) {
        return v == null ? 0 : v;
    }

    static String encode(long at, long id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((at + ":" + id).getBytes(StandardCharsets.UTF_8));
    }

    static long[] decode(String cursor) {
        try {
            String[] p = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(":");
            return new long[] {Long.parseLong(p[0]), Long.parseLong(p[1])};
        } catch (RuntimeException bad) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
