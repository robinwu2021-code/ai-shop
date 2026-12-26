package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.spi.user.OpsCustomerDirectoryPort;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OpsStoreOrderMapper;
import ai.neargo.shop.trade.mapper.OpsStoreOrderMapper.ReceivedMethod;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.order.transition.impl.StatusLogStore;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.OrderPageQueryService;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import ai.neargo.shop.trade.support.StoreCalendars;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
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
    /** 门店订单里，店员下的后付外带也由结帐单代表，点菜单不再列一次 */
    private static final String WITHOUT_BATCHES = "(order_kind <> 'DINE_BATCH' OR paid_at IS NOT NULL)";
    static final String CASH = "CASH";
    static final Set<String> ENTRIES = Stream.of(CollectionEntry.TERMINAL, CollectionEntry.COLLECT,
            Set.of(CollectionEntry.STORED_VALUE, CASH))
            .flatMap(Set::stream).collect(Collectors.toUnmodifiableSet());

    private final SubOrderMapper subOrders;
    private final OrderItemMapper items;
    private final TerminalPaymentMapper attempts;
    private final StoreOrderRefundMapper refunds;
    private final OpsStoreOrderMapper details;
    private final StoreCalendars calendars;
    private final OrderLineDelivery lineDelivery;
    private final PaymentExceptionNotices paymentExceptions;
    /** 只有运营端有这个实现，商家端的查询不取 */
    private final ObjectProvider<OpsCustomerDirectoryPort> directory;

    public OrderPageQueryServiceImpl(SubOrderMapper subOrders, OrderItemMapper items, TerminalPaymentMapper attempts,
            StoreOrderRefundMapper refunds, OpsStoreOrderMapper details, StoreCalendars calendars,
            OrderLineDelivery lineDelivery, PaymentExceptionNotices paymentExceptions,
            ObjectProvider<OpsCustomerDirectoryPort> directory) {
        this.subOrders = subOrders;
        this.items = items;
        this.attempts = attempts;
        this.refunds = refunds;
        this.details = details;
        this.calendars = calendars;
        this.lineDelivery = lineDelivery;
        this.paymentExceptions = paymentExceptions;
        this.directory = directory;
    }

    @Override
    public Page page(String merchantNo, Collection<String> storeNos, Query q) {
        Objects.requireNonNull(merchantNo);
        if (storeNos != null && storeNos.isEmpty()) return new Page(List.of(), null);
        boolean store = storeOnly(q);
        String time = store ? "checkout_at" : "created_at";
        var w = where(merchantNo, storeNos, q, true, true);
        if (q.cursor() != null && !q.cursor().isBlank()) {
            long[] c = decode(q.cursor());
            LocalDateTime at = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(c[0]), zone());
            w.and(x -> x.lt(time, at).or(y -> y.eq(time, at).lt("id", c[1])));
        }
        int size = PageBounds.size(q.size(), 50);
        w.orderByDesc(time).orderByDesc("id").last("LIMIT " + (size + 1));
        List<OrdSubOrder> rows = unscoped(() -> subOrders.selectList(w));
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            var last = rows.getLast();
            LocalDateTime at = store ? last.getCheckoutAt() : last.getCreatedAt();
            next = encode(at.atZone(zone()).toInstant().toEpochMilli(), last.getId());
        }
        return new Page(rows(rows, a -> true), next);
    }

    @Override
    public Map<String, Long> summary(String merchantNo, Collection<String> storeNos, Query q) {
        Objects.requireNonNull(merchantNo);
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

    // ------------------------------------------------------------------ 运营端

    @Override
    public OpsPage opsPage(String merchantNo, String storeNo, Query q) {
        List<String> kinds = q.orderKinds() == null || q.orderKinds().isEmpty() ? List.copyOf(KINDS) : q.orderKinds();
        var w = where(merchantNo, storeNo == null ? null : List.of(storeNo), new Query(List.of("STORE"), q.payStates(), null,
                q.from(), q.to(), q.caller(), null, 1, kinds, q.entries(), null), true, false);
        if (q.q() != null) {
            List<String> nos = new ArrayList<>(unscoped(() -> details.ordersOfPayment(q.q())));
            nos.add(q.q());
            w.and(x -> {
                x.in("store_order_no", nos);
                if (storeNo != null) x.or().eq("client_order_no", q.q());
            });
        }
        if (q.cursor() != null) w.lt("id", decode(q.cursor())[1]);
        int size = PageBounds.size(q.size(), 100);
        // 订单行走数据域：配了商家域的运营只看得到自己域里的
        List<OrdSubOrder> rows = subOrders.selectList(w.orderByDesc("id").last("LIMIT " + (size + 1)));
        boolean more = rows.size() > size;
        if (more) rows = rows.subList(0, size);
        return new OpsPage(opsRows(rows), more ? encode(0, rows.getLast().getId()) : null);
    }

    @Override
    public OpsDetail opsDetail(String no) {
        OrdSubOrder order = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("store_order_no", no).eq("order_channel", "STORE").eq("deleted", 0));
        if (order == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var exceptions = paymentExceptions.ofScope(order);
        return unscoped(() -> new OpsDetail(opsRows(List.of(order)).getFirst(),
                details.items(no).stream().map(m -> new OpsItem(str(m, "line_no"), str(m, "title"), str(m, "sku_no"),
                        nz(lng(m, "qty")), nz(lng(m, "price")), nz(lng(m, "amount")), nz(lng(m, "refunded_qty")),
                        nz(lng(m, "refunded_minor")))).toList(),
                details.attempts(no).stream().map(m -> new OpsAttempt(str(m, "attempt_no"), str(m, "entry"), str(m, "status"),
                        nz(lng(m, "amount_minor")), lng(m, "paid_minor"), nz(lng(m, "refunded_minor")), str(m, "currency"),
                        str(m, "pay_order_no"), str(m, "terminal_no"), str(m, "pay_channel"), str(m, "payment_method"),
                        str(m, "channel_trade_no"), str(m, "card_brand"), str(m, "card_last4"), str(m, "fail_code"),
                        str(m, "operator_no"), at(m, "created_at"), at(m, "paid_at"), at(m, "settled_at"),
                        at(m, "expire_at"))).toList(),
                details.payments(no).stream().map(m -> new OpsPayment(str(m, "record_no"), str(m, "purpose"), str(m, "source"),
                        shownMethod(str(m, "source"), str(m, "method")), str(m, "pay_entry"), nz(lng(m, "amount_minor")), str(m, "currency"), str(m, "status"),
                        str(m, "pay_order_no"), str(m, "pay_channel"), str(m, "exception_reason"), str(m, "corrects_record_no"),
                        str(m, "refund_no"), str(m, "note"), str(m, "recorded_by"), receivedAt(m))).toList(),
                details.refunds(no).stream().map(m -> new OpsRefund(str(m, "no"), str(m, "kind"), str(m, "status"),
                        nz(lng(m, "amount_minor")), str(m, "currency"), str(m, "reason"), str(m, "pay_order_no"),
                        str(m, "refund_no"), str(m, "operator_no"), str(m, "approver_no"), str(m, "fail_code"),
                        at(m, "created_at"), at(m, "settled_at"))).toList(),
                details.timeline(no).stream().map(m -> new OpsEvent(str(m, "event"), str(m, "from_status"), str(m, "status"),
                        str(m, "label"), str(m, "operator_type"), str(m, "operator_no"), lng(m, "at"),
                        str(m, "action_code"), StatusLogStore.params(str(m, "action_params")))).toList(),
                lineDelivery.progressOf(order), exceptions));
    }

    private List<OpsRow> opsRows(List<OrdSubOrder> subs) {
        Map<String, String> payStates = new HashMap<>();
        for (OrdSubOrder s : subs) payStates.put(s.getStoreOrderNo(), s.getPayState());
        List<Row> rows = rows(subs, a -> countsAsEntry(payStates.get(a.getStoreOrderNo()), a.getStatus()));
        Map<String, String> names = missingNames(subs);
        return IntStream.range(0, subs.size()).mapToObj(i -> {
            OrdSubOrder s = subs.get(i);
            return new OpsRow(s.getEntityNo(), s.getEntityName() != null ? s.getEntityName() : names.get(s.getEntityNo()),
                    rows.get(i));
        }).toList();
    }

    /** 订单行上的商家名是建单时的快照，门店单建单时不写；没有快照的按商家编号取平台基础库的现名 */
    private Map<String, String> missingNames(List<OrdSubOrder> subs) {
        List<String> nos = subs.stream().filter(s -> s.getEntityName() == null).map(OrdSubOrder::getEntityNo)
                .filter(Objects::nonNull).distinct().toList();
        return nos.isEmpty() ? Collections.emptyMap() : directory.getObject().entityNames("MAIN", nos);
    }

    private static String str(Map<String, Object> m, String key) {
        return m.get(key) == null ? null : m.get(key).toString();
    }

    private static Long lng(Map<String, Object> m, String key) {
        return m.get(key) == null ? null : ((Number) m.get(key)).longValue();
    }

    private static Long at(Map<String, Object> m, String key) {
        return millis(time(m, key));
    }

    /** 收款记录的实收时间存 UTC，与本页其他时间不同，见 {@link OrderPaymentTimes} */
    private static Long receivedAt(Map<String, Object> m) {
        LocalDateTime t = time(m, "received_at");
        return t == null ? null : OrderPaymentTimes.instant(t).toEpochMilli();
    }

    private static LocalDateTime time(Map<String, Object> m, String key) {
        return switch (m.get(key)) {
            case null -> null;
            case LocalDateTime t -> t;
            case Timestamp t -> t.toLocalDateTime();
            case Object o -> throw new IllegalStateException(key + " 不是时间：" + o.getClass());
        };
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
        var w = new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN").eq("deleted", 0);
        if (merchantNo != null) w.eq("entity_no", merchantNo);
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
            w.ne("order_kind", KIND_QUICK_PAY).apply(store ? WITHOUT_BATCHES : WITHOUT_DINE_BATCHES);
        } else {
            if (!KINDS.containsAll(q.orderKinds())) throw BizException.of(ErrorCode.BAD_REQUEST);
            w.in("order_kind", q.orderKinds());
        }
        if (q.entries() != null && !q.entries().isEmpty()) entries(w, q.entries());
        if (q.q() != null && !q.q().isBlank()) search(w, q.q().trim());
        if (q.from() != null || q.to() != null) {
            var calendar = calendars.of(merchantNo);
            if (q.from() != null) w.ge(time, calendar.dayStartLocal(q.from()));
            if (q.to() != null) w.lt(time, calendar.dayStartLocal(q.to().plusDays(1)));
        }
        return w;
    }

    /** 一次尝试算不算这张单的收款入口，口径与 {@link #entries} 的 SQL 相同：运营端列表显示的入口，拿去筛要筛得出这张单 */
    private static boolean countsAsEntry(String payState, String attemptStatus) {
        return CollectionAttemptStatus.SUCCEEDED.equals(attemptStatus)
                || ("UNPAID".equals(payState) || "CANCELLED".equals(payState))
                && !CollectionAttemptStatus.FAILED.equals(attemptStatus)
                && !CollectionAttemptStatus.REPLACED.equals(attemptStatus);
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
                        + " AND p.store_order_no=ord_store_order.store_order_no AND p.source=" + Sql.OFFLINE
                        + " AND p.method='CASH'"
                        + " AND p.purpose=" + Sql.PAY + " AND p.status IN (" + Sql.CONFIRMED + "," + Sql.REVERSED
                        + ") AND p.deleted=0");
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

    /** @param entryCounts 哪些尝试可以当作 {@code entry}；支付单号与收款状态不受它影响 */
    private List<Row> rows(List<OrdSubOrder> subs, Predicate<OrdTerminalPayment> entryCounts) {
        if (subs.isEmpty()) return List.of();
        List<String> nos = subs.stream().map(OrdSubOrder::getStoreOrderNo).toList();
        Map<String, String> firstTitle = new HashMap<>();
        Map<String, Integer> count = new HashMap<>();
        Map<String, Integer> refunded = new HashMap<>();
        for (OrdItem item : unscoped(() -> items.selectList(new QueryWrapper<OrdItem>().eq("tenant_no", "MAIN")
                .in("store_order_no", nos).orderByAsc("store_order_no").orderByAsc("line_no")))) {
            firstTitle.putIfAbsent(item.getStoreOrderNo(), item.getTitle());
            count.merge(item.getStoreOrderNo(), item.getQty() == null ? 0 : item.getQty(), Integer::sum);
            refunded.merge(item.getStoreOrderNo(), item.getRefundedQty() == null ? 0 : item.getRefundedQty(), Integer::sum);
        }
        Map<String, String> last4 = new HashMap<>();
        Map<String, OrdTerminalPayment> shown = new HashMap<>();
        Map<String, OrdTerminalPayment> entrySource = new HashMap<>();
        for (OrdTerminalPayment a : unscoped(() -> attempts.selectList(new QueryWrapper<OrdTerminalPayment>()
                .eq("tenant_no", "MAIN").in("store_order_no", nos).orderByAsc("id")))) {
            shown.merge(a.getStoreOrderNo(), a, OrderPageQueryServiceImpl::paidElseLatest);
            if (entryCounts.test(a)) {
                entrySource.merge(a.getStoreOrderNo(), a, OrderPageQueryServiceImpl::paidElseLatest);
            }
            if (a.getCardMasked() == null || a.getPaidMinor() == null || a.getPaidMinor() <= 0) continue;
            String digits = a.getCardMasked().replaceAll("[^0-9]", "");
            if (digits.length() >= 4) last4.put(a.getStoreOrderNo(), digits.substring(digits.length() - 4));
        }
        Map<String, String> refundStates = new HashMap<>();
        for (var r : unscoped(() -> refunds.states(nos))) refundStates.put(r.storeOrderNo(), r.state());
        Map<String, List<ReceivedMethod>> received = unscoped(() -> details.receivedMethods(nos)).stream()
                .collect(Collectors.groupingBy(ReceivedMethod::storeOrderNo));
        var out = new ArrayList<Row>(subs.size());
        for (OrdSubOrder s : subs) {
            OrdTerminalPayment a = shown.get(s.getStoreOrderNo());
            OrdTerminalPayment from = entrySource.get(s.getStoreOrderNo());
            var methods = received.getOrDefault(s.getStoreOrderNo(), List.of());
            String summary = paySummary(s.getPaySummary(), methods);
            boolean cash = (a == null || !"SUCCEEDED".equals(a.getStatus())) && summary != null
                    && summary.contains(CASH);
            out.add(new Row(s.getStoreOrderNo(), s.getStoreOrderNo(), s.getPayGroupNo(), s.getStoreNo(),
                    s.getOrderChannel(), s.getCaller(), s.getStatus(), s.getPayState(), s.getProgress(),
                    summary, s.getFulfillment(), nz(s.getPayAmount()), nz(s.getRefundedMinor()),
                    s.getCurrency(), firstTitle.get(s.getStoreOrderNo()), count.getOrDefault(s.getStoreOrderNo(), 0),
                    last4.get(s.getStoreOrderNo()), millis(s.getCheckoutAt()), nz(millis(s.getCreatedAt())),
                    s.getPaidAt(), s.getOrderKind(), s.getRemark(), s.getOperatorNo(),
                    cash ? CASH : from == null ? null : from.getEntry(), a == null ? null : a.getPayOrderNo(),
                    a == null ? null : collectState(a.getStatus()), refundStates.get(s.getStoreOrderNo()),
                    methods.stream().map(m -> shownMethod(m.source(), m.method())).distinct().toList(),
                    refunded.getOrDefault(s.getStoreOrderNo(), 0)));
        }
        return out;
    }

    /** 付成的那次优先，没付成取最近一次 */
    private static OrdTerminalPayment paidElseLatest(OrdTerminalPayment was, OrdTerminalPayment now) {
        return CollectionAttemptStatus.SUCCEEDED.equals(was.getStatus())
                && !CollectionAttemptStatus.SUCCEEDED.equals(now.getStatus()) ? was : now;
    }

    /** 旧字段：订单行上没存摘要的按流水拼，用库里的词，已装机的 App 认的是它 */
    private static String paySummary(String stored, List<ReceivedMethod> methods) {
        if (methods.isEmpty() || (stored != null && !stored.isBlank())) return stored;
        return methods.stream().map(ReceivedMethod::method).distinct().collect(Collectors.joining("+"));
    }

    /** 店里自己收的换成对外的词：外接刷卡机与终端刷卡在库里都是 CARD，只有来源不同 */
    private static String shownMethod(String source, String method) {
        return Source.OFFLINE.equals(source) ? OfflineReceiptCodes.shownMethod(method) : method;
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
