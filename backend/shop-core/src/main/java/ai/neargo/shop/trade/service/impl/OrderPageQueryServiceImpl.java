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
import org.springframework.stereotype.Service;

/** {@link OrderPageQueryService}：条件全落在 {@code ord_store_order} 的投影列上，走 D4 的 I1–I3 索引 */
@Service
public class OrderPageQueryServiceImpl implements OrderPageQueryService {

    static final Set<String> CHANNELS = Set.of("STORE", "ONLINE", "PLATFORM");
    static final Set<String> PAY_STATES = Set.of("UNPAID", "PAID", "PARTIAL_REFUNDED", "REFUNDED", "CANCELLED",
            "PLATFORM_PAID");
    static final Set<String> PROGRESSES = Set.of("NEW", "PREPARING", "READY_PICKUP", "READY_SHIP", "READY_COURIER",
            "DELIVERING", "DONE", "CANCELLED");

    private final SubOrderMapper subOrders;
    private final OrderItemMapper items;
    private final TerminalPaymentMapper attempts;

    public OrderPageQueryServiceImpl(SubOrderMapper subOrders, OrderItemMapper items, TerminalPaymentMapper attempts) {
        this.subOrders = subOrders;
        this.items = items;
        this.attempts = attempts;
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
        if (q.from() != null) w.ge(time, BusinessCalendar.current().dayStartLocal(q.from()));
        if (q.to() != null) w.lt(time, BusinessCalendar.current().dayStartLocal(q.to().plusDays(1)));
        return w;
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
        for (OrdTerminalPayment a : unscoped(() -> attempts.selectList(new QueryWrapper<OrdTerminalPayment>()
                .eq("tenant_no", "MAIN").in("store_order_no", nos).isNotNull("card_masked").gt("paid_minor", 0)
                .orderByAsc("id")))) {
            String digits = a.getCardMasked().replaceAll("[^0-9]", "");
            if (digits.length() >= 4) last4.put(a.getStoreOrderNo(), digits.substring(digits.length() - 4));
        }
        var out = new ArrayList<Row>(subs.size());
        for (OrdSubOrder s : subs) {
            out.add(new Row(StoreSaleNumbers.saleNo(s), s.getStoreOrderNo(), s.getPayGroupNo(), s.getStoreNo(),
                    s.getOrderChannel(), s.getCaller(), s.getStatus(), s.getPayState(), s.getProgress(),
                    s.getPaySummary(), s.getFulfillment(), nz(s.getPayAmount()), nz(s.getRefundedMinor()),
                    s.getCurrency(), firstTitle.get(s.getStoreOrderNo()), count.getOrDefault(s.getStoreOrderNo(), 0),
                    last4.get(s.getStoreOrderNo()), millis(s.getCheckoutAt()), nz(millis(s.getCreatedAt())),
                    s.getPaidAt()));
        }
        return out;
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
