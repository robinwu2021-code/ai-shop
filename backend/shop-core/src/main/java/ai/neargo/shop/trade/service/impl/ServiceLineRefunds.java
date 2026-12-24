package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.trade.delivery.IndustryLineProgress;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.event.SubOrderCompletion;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper.LineExecution;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundableLine;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 门店订单按行退：到店服务单（TDD-美业与零售隔离 §2.1）与零售门店单（TDD-柜台按商品退）共用。
 * 算这几份该退多少钱，钱退成后把份数记到订单行上。
 *
 * <p>退哪几行、值多少钱记在这次退款第一笔义务的 {@code result_json}。记履约按「买的 − 退掉的」算还要做几份，
 * 所以份数早记会让没退到钱的顾客少做服务，晚记会让单子完不了工：钱退够了才记。
 *
 * <p>一次退款可能只退成一部分，失败的那笔之后也可能又退成。不去逐次配对，按整张单算余额：按行退已付出的钱，减去在途的和
 * 已记份数的那几次值的钱。新的一次先用掉余额、只补差额，并把之前没退成的作废：作废的不再记份数，晚到的钱只进余额。
 *
 * <p>各方法都要在锁住门店订单的事务里、不带数据域调用（{@link #refundable} 只读，不必锁）。
 */
@Component
public class ServiceLineRefunds {
    private static final Logger log = LoggerFactory.getLogger(ServiceLineRefunds.class);

    private static final Set<String> OPEN_STATES = Set.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING);

    /** 份数还没记到行上、已经记上了、没退成又被后一次取代 */
    enum State { OPEN, APPLIED, VOID }

    /** @param qty 为 0 的只补零头：这一行的份数以前就退完了 */
    record Line(long orderItemId, int qty, long amountMinor) { }

    /** @param worthMinor 这几份一共该退的钱：这次新付出的 + 用掉的余额 */
    record Lines(State state, List<Line> lines, long worthMinor) { }

    record Plan(long amountMinor, String json) { }

    /** 这一次退款的份数刚记到行上 */
    record Applied(String executionNo, List<Line> lines) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final OrderItemMapper items;
    private final StoreOrderRefundMapper plans;
    private final IndustryLineProgress progress;
    private final StatusCasMapper locks;
    private final TradeStatusWriter writer;
    private final OutboxEventBus events;
    private final CashSteps cashSteps;

    public ServiceLineRefunds(OrderItemMapper items, StoreOrderRefundMapper plans,
            IndustryLineProgress progress, StatusCasMapper locks, TradeStatusWriter writer,
            OutboxEventBus events, CashSteps cashSteps) {
        this.items = items;
        this.plans = plans;
        this.progress = progress;
        this.locks = locks;
        this.writer = writer;
        this.events = events;
        this.cashSteps = cashSteps;
    }

    /** 每行还能退几份：买的 − 已退的 − 别的退款在途的 */
    List<RefundableLine> refundable(OrdSubOrder sub) {
        var held = held(executions(sub));
        return itemsOf(sub).stream().map(i -> new RefundableLine(i.getId(), i.getTitle(), i.getSpec(), i.getQty(),
                left(i, held), i.getCategoryType())).toList();
    }

    /**
     * 退这几份要退多少。每行按份数累计向下取整分摊（台币到元），所以分几次退与一次退完合计相同；剩下的全退时退剩余可退全额，
     * 取整的零头、服务费一起退掉。以前付出去、还没对上份数的钱先抵掉。
     *
     * @param left 这张单还能退多少钱（实收 − 已退 − 在途）
     */
    Plan plan(OrdSubOrder sub, List<LineQty> requested, long left) {
        var byId = new HashMap<Long, OrdItem>();
        itemsOf(sub).forEach(i -> byId.put(i.getId(), i));
        var executions = executions(sub);
        var held = held(executions);
        long unit = cashSteps.of(sub.getCurrency());
        var wanted = new HashMap<Long, Integer>();
        var lines = new ArrayList<Line>();
        for (var r : requested) {
            var item = r == null || r.orderItemId() == null ? null : byId.get(r.orderItemId());
            if (item == null || r.qty() == null || r.qty() <= 0 || wanted.putIfAbsent(item.getId(), r.qty()) != null) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            // 按重量、时长卖的一行只记了整数份，退几份对不上卖了多少
            if (item.getSaleQuantity() != null && item.getSaleQuantity().compareTo(BigDecimal.valueOf(item.getQty())) != 0
                    || r.qty() > left(item, held)) {
                throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
            }
            // 减实际记过的金额，不按份数倒推：前面某一次没退成，后面几次取整的位置就变了
            long before = refundedMinor(item) + held.getOrDefault(item.getId(), NONE).amountMinor();
            int gone = item.getQty() - left(item, held);
            lines.add(new Line(item.getId(), r.qty(), Math.max(0, share(item, gone + r.qty(), unit) - before)));
        }
        long balance = Math.max(0, balance(executions));
        boolean rest = byId.values().stream().allMatch(i -> left(i, held) == wanted.getOrDefault(i.getId(), 0));
        if (rest) addTails(lines, byId, held);
        long amount = rest ? left : lines.stream().mapToLong(Line::amountMinor).sum() - balance;
        // 以前付出去的钱超过这几份：要连同上次没退完的份数一起退。刚好够的不用再付，金额为 0，只记份数
        if (!rest && amount < 0) throw BizException.of(ErrorCode.CONFLICT);
        return new Plan(amount, JSON.writeValueAsString(new Lines(State.OPEN, lines, amount + balance)));
    }

    /**
     * 退款流水记上之后：余额够的那几次把份数记到行上；没做的都退掉了、做过的都做完了，订单随之完成。
     *
     * @return 这次记上的那几次退款，各退了哪几行（调用方据此归还库存）；每次退款只会出现一回
     */
    List<Applied> settle(OrdSubOrder sub) {
        var executions = executions(sub);
        long balance = balance(executions);
        var applied = new ArrayList<Applied>();
        for (var e : executions) {
            if (e.lines().state() != State.OPEN || e.row().openLegs() > 0) continue;
            // 有几笔没退成的，只有最近一次能靠余额补齐，且不能动用别的只退成一部分的那次付出的钱
            boolean full = e.row().paidOutMinor() == e.row().plannedMinor();
            if (!full && e != executions.getLast()) continue;
            if ((full ? balance : balance - partlyPaidByOthers(executions, e)) < e.lines().worthMinor()) continue;
            var held = held(executions);
            var byId = new HashMap<Long, OrdItem>();
            itemsOf(sub).forEach(i -> byId.put(i.getId(), i));
            // 失败的那笔很久之后又退成，这几份可能已经在别的退款里退完了：不记，钱留在余额里抵下一次
            if (e.lines().lines().stream().anyMatch(l -> l.qty() > left(byId.get(l.orderItemId()), held))) {
                log.warn("[store-order-refund] {} 退款 {} 晚到，份数已在别的退款里退完，钱留作余额", sub.getStoreOrderNo(),
                        e.row().executionNo());
                continue;
            }
            for (var line : e.lines().lines()) {
                plans.addRefundedQty(sub.getStoreOrderNo(), line.orderItemId(), line.qty(), line.amountMinor());
            }
            save(e, State.APPLIED);
            balance -= e.lines().worthMinor();
            applied.add(new Applied(e.row().executionNo(), e.lines().lines()));
        }
        if (!applied.isEmpty()) completeIfNothingLeft(sub);
        return applied;
    }

    /** 每行按行退已经记上的份数（行号 → 份数）；没按行退过的单是空的 */
    Map<Long, Integer> appliedQty(OrdSubOrder sub) {
        var out = new HashMap<Long, Integer>();
        executions(sub).stream().filter(e -> e.lines().state() == State.APPLIED)
                .flatMap(e -> e.lines().lines().stream()).forEach(l -> out.merge(l.orderItemId(), l.qty(), Integer::sum));
        return out;
    }

    /** 要定新的一次按行退了：之前有结果、没退成的作废 */
    void supersede(OrdSubOrder sub) {
        executions(sub).stream().filter(e -> e.lines().state() == State.OPEN && e.row().openLegs() == 0)
                .forEach(e -> save(e, State.VOID));
    }

    /** 一次退款已经记到行上的件数（行号 → 件数）；只退金额的、还没记上的是空的 */
    static Map<Long, Integer> appliedQuantities(String linesJson) {
        return linesJson == null || JSON.readValue(linesJson, Lines.class).state() != State.APPLIED ? Map.of()
                : quantities(linesJson);
    }

    /** 两次退款都记了退哪几行，而行或件数不同；有一次没记的分不出，算没有不同 */
    static boolean differentLines(String one, String other) {
        return one != null && other != null && !quantities(one).equals(quantities(other));
    }

    /** 行号 → 件数；只补零头的行不算 */
    private static Map<Long, Integer> quantities(String linesJson) {
        return JSON.readValue(linesJson, Lines.class).lines().stream().filter(l -> l.qty() > 0)
                .collect(Collectors.toMap(Line::orderItemId, Line::qty, Integer::sum));
    }

    private void save(Execution e, State state) {
        plans.saveLines(e.row().executionNo(), JSON.writeValueAsString(
                new Lines(state, e.lines().lines(), e.lines().worthMinor())));
    }

    /** 这一行还要交多少：退掉一份，就少交一份对应的数量（按重量卖的，一份是整份的重量） */
    static BigDecimal owed(OrdItem item) {
        var sold = item.getSaleQuantity() == null ? BigDecimal.valueOf(item.getQty()) : item.getSaleQuantity();
        return refunded(item) == 0 ? sold : sold.multiply(BigDecimal.valueOf(item.getQty() - refunded(item)))
                .divide(BigDecimal.valueOf(item.getQty()), 6, RoundingMode.HALF_UP);
    }

    /** 有价钱的每一行都退光了，剩下的钱不足一个最小退款单位（台币一元）：再也退不掉，算全退 */
    boolean onlyCentsLeft(OrdSubOrder sub, long left) {
        if (left >= cashSteps.of(sub.getCurrency())) return false;
        var priced = itemsOf(sub).stream().filter(i -> i.getPaidShareMinor() != null && i.getPaidShareMinor() > 0).toList();
        return !priced.isEmpty() && priced.stream().allMatch(i -> refunded(i) >= i.getQty());
    }

    /**
     * 剩下没做的份数都退掉了：不会再有人来记履约，这里收尾。一份都没做的不算完成；外送要等送达，不在这里完成。
     * 到店服务单、行业先付单都走这里。
     *
     * @return 这次转成了已完成
     */
    boolean completeIfNothingLeft(OrdSubOrder sub) {
        if (!OPEN_STATES.contains(sub.getStatus()) || Fulfillments.MERCHANT_DELIVERY.equals(sub.getFulfillment())
                || locks.openAfterSaleNo(sub.getStoreOrderNo()) != null) return false;
        boolean any = false;
        for (var item : itemsOf(sub)) {
            var done = progress.of(item).done();
            if (done.compareTo(owed(item)) < 0) return false;
            any |= done.signum() > 0;
        }
        if (!any) return false;
        try {
            writer.order(sub, OrderEvent.VERIFIED, Actor.MERCHANT, null, OrderLogAction.FULFILLED_AFTER_LINE_REFUND.note(),
                    OrderContext.authorizedOnly()
                            .withRequireBuyerConfirm(Integer.valueOf(1).equals(sub.getRequireBuyerConfirm())));
            return SubOrderCompletion.publishIfCompleted(events, sub);
        } catch (BizException illegal) {
            // 同上：退款流水不能因为订单收不了尾而回滚
            log.warn("[store-order-refund] {} 没做的份数已退，但状态 {} 转不到已完成：{}", sub.getStoreOrderNo(),
                    sub.getStatus(), illegal.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------ 工具

    private record Execution(LineExecution row, Lines lines) { }

    private record Held(int qty, long amountMinor) { }

    private static final Held NONE = new Held(0, 0);

    private List<Execution> executions(OrdSubOrder sub) {
        return plans.lineExecutions(sub.getStoreOrderNo()).stream()
                .map(row -> new Execution(row, JSON.readValue(row.linesJson(), Lines.class))).toList();
    }

    /** 按行退付出去、还没对上份数的钱 */
    private static long balance(List<Execution> executions) {
        return executions.stream().mapToLong(e -> {
            // 在途的先当会全部退成：它占着份数，只减掉它用掉的余额
            if (e.row().openLegs() > 0) return e.row().plannedMinor() - e.lines().worthMinor();
            return e.row().paidOutMinor() - (e.lines().state() == State.APPLIED ? e.lines().worthMinor() : 0);
        }).sum();
    }

    /** 别的几次里只退成一部分、还没被取代的，已付出的钱 */
    private static long partlyPaidByOthers(List<Execution> executions, Execution self) {
        return executions.stream().filter(e -> e != self && e.lines().state() == State.OPEN && e.row().openLegs() == 0
                && e.row().paidOutMinor() < e.row().plannedMinor()).mapToLong(e -> e.row().paidOutMinor()).sum();
    }

    /** 每行在途的份数与金额 */
    private static Map<Long, Held> held(List<Execution> executions) {
        var out = new HashMap<Long, Held>();
        executions.stream().filter(e -> e.lines().state() == State.OPEN && e.row().openLegs() > 0)
                .flatMap(e -> e.lines().lines().stream())
                .forEach(l -> out.merge(l.orderItemId(), new Held(l.qty(), l.amountMinor()),
                        (x, y) -> new Held(x.qty() + y.qty(), x.amountMinor() + y.amountMinor())));
        return out;
    }

    private static int left(OrdItem item, Map<Long, Held> held) {
        return item.getQty() - refunded(item) - held.getOrDefault(item.getId(), NONE).qty();
    }

    private static long refundedMinor(OrdItem item) {
        return item.getRefundedMinor() == null ? 0 : item.getRefundedMinor();
    }

    private static int refunded(OrdItem item) {
        return item.getRefundedQty() == null ? 0 : item.getRefundedQty();
    }

    /** 这一行退到第 {@code qty} 份为止累计该退多少，向下取整到 {@code unit} */
    private static long share(OrdItem item, int qty, long unit) {
        long paid = item.getPaidShareMinor() == null ? 0 : item.getPaidShareMinor();
        return BigInteger.valueOf(paid).multiply(BigInteger.valueOf(qty))
                .divide(BigInteger.valueOf(item.getQty()).multiply(BigInteger.valueOf(unit))).longValueExact() * unit;
    }

    /** 全退时钱是退到分的，每一行也记到实付的分；份数早就退完的行，零头也在这次补上 */
    private static void addTails(List<Line> lines, Map<Long, OrdItem> items, Map<Long, Held> held) {
        for (var item : items.values()) {
            long planned = lines.stream().filter(l -> l.orderItemId() == item.getId()).mapToLong(Line::amountMinor).sum();
            long tail = (item.getPaidShareMinor() == null ? 0 : item.getPaidShareMinor()) - refundedMinor(item)
                    - held.getOrDefault(item.getId(), NONE).amountMinor() - planned;
            if (tail > 0) lines.add(new Line(item.getId(), 0, tail));
        }
    }

    private List<OrdItem> itemsOf(OrdSubOrder sub) {
        return items.selectList(new QueryWrapper<OrdItem>().eq("tenant_no", sub.getTenantNo())
                .eq("store_order_no", sub.getStoreOrderNo()).orderByAsc("id"));
    }
}
