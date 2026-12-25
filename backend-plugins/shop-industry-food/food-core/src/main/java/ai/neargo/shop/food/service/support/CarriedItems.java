package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryOutcome;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Issue;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.entity.FnbBusinessDay;
import ai.neargo.shop.food.entity.FnbCloseException;
import ai.neargo.shop.food.entity.FnbCloseRun;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/**
 * 日结里留到后面的那些事：最早是哪一件、现在办完没有（TDD-餐饮结转查询与再查）。日结与「还没办完」清单共用。
 *
 * <p>只读。读零售的那几步不能放在事务里。
 */
public final class CarriedItems {
    private static final Logger LOG = LoggerFactory.getLogger(CarriedItems.class);
    private static final String MAIN = "MAIN";
    private static final int CHUNK = 500;
    /** 日结里「前几天留下来的」这一种 */
    static final String CARRIED = "CARRIED";
    private static final String ORDER = "ORDER_PENDING";
    private static final String CASE = "OPERATION_CASE";
    private static final String FORM = "SERVICE_FORM";

    private final FoodMappers.BusinessDayMapper days;
    private final FoodMappers.CloseRunMapper runs;
    private final FoodMappers.CloseExceptionMapper carries;
    private final FoodMappers.OrderBatchMapper batches;
    private final FoodMappers.CoreOrderBindingMapper bindings;
    private final FoodBusinessOperationsMapper operations;
    private final FoodIndustryOperationsMapper industryOperations;
    private final Supplier<IndustryStoreOrderPort> storeOrders;
    private final Supplier<IndustryOrderPort> coreOrders;
    private final ObjectMapper json;

    public CarriedItems(FoodMappers.BusinessDayMapper days, FoodMappers.CloseRunMapper runs,
            FoodMappers.CloseExceptionMapper carries, FoodMappers.OrderBatchMapper batches,
            FoodMappers.CoreOrderBindingMapper bindings, FoodBusinessOperationsMapper operations,
            FoodIndustryOperationsMapper industryOperations, Supplier<IndustryStoreOrderPort> storeOrders,
            Supplier<IndustryOrderPort> coreOrders, ObjectMapper json) {
        this.days = days;
        this.runs = runs;
        this.carries = carries;
        this.batches = batches;
        this.bindings = bindings;
        this.operations = operations;
        this.industryOperations = industryOperations;
        this.storeOrders = storeOrders;
        this.coreOrders = coreOrders;
        this.json = json;
    }

    /**
     * 一条结转和它最早的那一件。
     *
     * @param run    提出这条结转的那份日结
     * @param ref    最早那件的编号：批次号、营运事项号、预订单号、交接号
     * @param date   那件的营业日
     * @param reason 那件是哪一种
     */
    public record Carried(FnbCloseException row, FnbCloseRun run, String ref, LocalDate date, String reason) {
        public boolean order() { return ORDER.equals(reason); }
    }

    /**
     * @param state 那件事自己的状态；已经查不到的为空
     * @param known 零售问到了没有；不用问零售的都是问到了
     */
    public record State(CarryOutcome outcome, String state, boolean known) {
        State(CarryOutcome outcome, String state) { this(outcome, state, true); }

        public boolean resolved() { return outcome.resolved(); }
    }

    /** 结转已经两个人确认过：提的人和批的人不同，责任人、去向、原因都写了。 */
    public static boolean approved(FnbCloseException row) {
        return "SYNC".equals(row.getKind())
                && CARRIED.equals(row.getStatus())
                && row.getProposedBy() != null
                && row.getApprovedBy() != null
                && !row.getProposedBy().equals(row.getApprovedBy())
                && row.getOwnerNo() != null
                && row.getNextDayNo() != null
                && row.getDispositionReason() != null
                && row.getApprovedAt() != null;
    }

    static boolean prepaid(FnbOrderBatch batch) {
        return batch != null && "PREPAY".equals(batch.getPayMode());
    }

    /** 这天这个币种签了没有 */
    public boolean signed(FnbBusinessDay day, String currency) {
        return day.getCurrentCloseRefs() != null && json.readTree(day.getCurrentCloseRefs()).has(currency);
    }

    /** 留到这几天的，不管办完没有。 */
    List<Carried> leftFor(String entity, Collection<String> dayNos) {
        return trace(entity, in(dayNos, part -> carries.selectList(Wrappers.<FnbCloseException>lambdaQuery()
                .eq(FnbCloseException::getEntityNo, entity)
                .in(FnbCloseException::getNextDayNo, part)
                .eq(FnbCloseException::getStatus, CARRIED)
                .orderByAsc(FnbCloseException::getExceptionNo))));
    }

    /**
     * 本店要去的那天还没签的。每天不是办完就是再留一次，所以已经签了的那天不用再看，历史再长也一样快。
     *
     * @return 结转 → 要去的营业日
     */
    public Map<Carried, FnbBusinessDay> open(String entity, String store) {
        var waiting = days.selectList(Wrappers.<FnbBusinessDay>lambdaQuery()
                        .eq(FnbBusinessDay::getEntityNo, entity)
                        .eq(FnbBusinessDay::getStoreNo, store)
                        .ne(FnbBusinessDay::getStatus, "CLOSED")).stream()
                .collect(Collectors.toMap(FnbBusinessDay::getDayNo, Function.identity()));
        var result = new LinkedHashMap<Carried, FnbBusinessDay>();
        for (var one : leftFor(entity, waiting.keySet())) {
            var to = waiting.get(one.row().getNextDayNo());
            if (!signed(to, one.run().getCurrency())) result.put(one, to);
        }
        return result;
    }

    /** 本店的这一条，办完了、已经再留过一次的也找得到；没有、还没两个人同意、别家店的都是空。 */
    public Carried find(String entity, String store, String exceptionNo) {
        var row = row(entity, exceptionNo);
        if (row == null) return null;
        var found = trace(entity, List.of(row));
        if (found.isEmpty() || day(entity, store, found.getFirst().run().getDayNo()) == null) return null;
        return found.getFirst();
    }

    public FnbBusinessDay day(String entity, String store, String dayNo) {
        return days.selectOne(Wrappers.<FnbBusinessDay>lambdaQuery()
                .eq(FnbBusinessDay::getEntityNo, entity)
                .eq(FnbBusinessDay::getStoreNo, store)
                .eq(FnbBusinessDay::getDayNo, dayNo));
    }

    /** 那份日结没签的不算数。 */
    List<Carried> trace(String entity, Collection<FnbCloseException> rows) {
        var approved = rows.stream().filter(CarriedItems::approved).toList();
        var from = in(approved.stream().map(FnbCloseException::getCloseNo).toList(), part -> runs.selectList(
                Wrappers.<FnbCloseRun>lambdaQuery()
                        .eq(FnbCloseRun::getEntityNo, entity)
                        .in(FnbCloseRun::getCloseNo, part)
                        .eq(FnbCloseRun::getStatus, "SIGNED"))).stream()
                .collect(Collectors.toMap(FnbCloseRun::getCloseNo, Function.identity()));
        var reports = new HashMap<String, ReportVO>();
        var result = new ArrayList<Carried>();
        for (var row : approved) {
            var run = from.get(row.getCloseNo());
            var first = run == null ? null : first(entity, row.getSourceRef(), run, reports);
            if (first != null) result.add(new Carried(row, run, first.originalRef(), first.originalDate(),
                    first.originalReason()));
        }
        return result;
    }

    /** 签的那份快照里记着最早那件；以前的快照没记，才照旧一天天往回找。 */
    private Issue first(String entity, String ref, FnbCloseRun run, Map<String, ReportVO> reports) {
        while (run != null) {
            String wanted = ref;
            var report = reports.get(run.getCloseNo());
            if (report == null) {
                report = json.readValue(run.getSourceWatermark(), ReportVO.class);
                reports.put(run.getCloseNo(), report);
            }
            var issue = report.issues().stream().filter(i -> "SYNC".equals(i.kind()) && wanted.equals(i.sourceRef()))
                    .findFirst().orElse(null);
            if (issue == null) return null;
            if (!CARRIED.equals(issue.reason()))
                return issue.withOrigin(issue.sourceRef(), issue.businessDate(), issue.reason());
            if (issue.originalRef() != null) return issue;
            var earlier = row(entity, ref);
            if (earlier == null) return null;
            ref = earlier.getSourceRef();
            run = runs.selectOne(Wrappers.<FnbCloseRun>lambdaQuery()
                    .eq(FnbCloseRun::getEntityNo, entity)
                    .eq(FnbCloseRun::getCloseNo, earlier.getCloseNo())
                    .eq(FnbCloseRun::getStatus, "SIGNED"));
        }
        return null;
    }

    private FnbCloseException row(String entity, String exceptionNo) {
        return carries.selectOne(Wrappers.<FnbCloseException>lambdaQuery()
                .eq(FnbCloseException::getEntityNo, entity)
                .eq(FnbCloseException::getExceptionNo, exceptionNo));
    }

    /** 现在各是什么样，按最早那件的编号取；各种各查一次，不重读原来那一整天。零售问不到就抛出去。 */
    Map<String, State> states(String entity, String store, String actor, Collection<Carried> items) {
        return states(entity, store, actor, items, false);
    }

    /** 给人看的：零售问不到，那几张写成还不知道，其余照样看得到。 */
    public Map<String, State> glance(String entity, String store, String actor, Collection<Carried> items) {
        return states(entity, store, actor, items, true);
    }

    private Map<String, State> states(String entity, String store, String actor, Collection<Carried> items,
            boolean tolerant) {
        var result = new HashMap<String, State>();
        Function<String, List<String>> refs = reason -> items.stream().filter(i -> reason.equals(i.reason()))
                .map(Carried::ref).distinct().toList();
        var orders = in(refs.apply(ORDER), part -> batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, MAIN)
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .in(FnbOrderBatch::getBatchNo, part)));
        for (var batch : orders) result.put(batch.getBatchNo(), new State(outcome(batch), batch.getStatus()));
        // 只有先付的会停在 BOUND（后付的绑定就受理），付了没有要问零售
        var placed = orders.stream().filter(b -> "BOUND".equals(b.getStatus())).toList();
        try {
            payments(entity, store, actor, placed).forEach((no, outcome) -> result.put(no, new State(outcome, "BOUND")));
        } catch (RuntimeException unavailable) {
            if (!tolerant) throw unavailable;
            LOG.info("[food] 留下来的单付款情形读不到：{}", unavailable.toString());
            placed.forEach(b -> result.put(b.getBatchNo(), new State(CarryOutcome.UNKNOWN, "BOUND", false)));
        }
        if (items.stream().allMatch(Carried::order)) return result;
        operations.closeCaseStatuses(entity, store, refs.apply(CASE)).forEach((no, status) -> result.put(no,
                followUp("RESOLVED".equals(status), status)));
        operations.closeFormStatuses(entity, store, refs.apply(FORM)).forEach((no, status) -> result.put(no,
                followUp(!Set.of("ACTIVE", "CANCELLING", "BOOKED").contains(status), status)));
        industryOperations.closeHandoverStatuses(entity, store, refs.apply("HANDOVER")).forEach((no, status) ->
                result.put(no, followUp(!"PROPOSED".equals(status), status)));
        return result;
    }

    /** 状态查不到的（功能关掉了、资料没了）当作办完，不能让它一直挡着关帐。 */
    public static State of(Map<String, State> states, Carried item) {
        return states.getOrDefault(item.ref(), new State(CarryOutcome.DONE, null));
    }

    private static State followUp(boolean done, String status) {
        return new State(done ? CarryOutcome.DONE : CarryOutcome.PENDING, status);
    }

    private static CarryOutcome outcome(FnbOrderBatch batch) {
        return switch (batch.getStatus()) {
            case "ACCEPTED" -> CarryOutcome.SENT;
            case "FAILED" -> CarryOutcome.NOT_SENT;
            case "CANCELLED" -> CarryOutcome.CANCELLED;
            default -> CarryOutcome.UNKNOWN;
        };
    }

    private Map<String, CarryOutcome> payments(String entity, String store, String actor, List<FnbOrderBatch> placed) {
        if (placed.isEmpty()) return Map.of();
        var port = storeOrders.get();
        if (port == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        var bound = in(placed.stream().map(FnbOrderBatch::getBatchNo).toList(), part -> bindings.selectList(
                Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                        .eq(FnbCoreOrderBinding::getTenantNo, MAIN)
                        .eq(FnbCoreOrderBinding::getEntityNo, entity)
                        .in(FnbCoreOrderBinding::getBatchNo, part)
                        .eq(FnbCoreOrderBinding::getStatus, "BOUND")));
        if (bound.isEmpty()) return Map.of();
        var views = port.list(bound.stream()
                        .map(b -> new IndustryStoreOrderPort.Ref(entity, store, b.getStoreOrderNo())).toList()).stream()
                .collect(Collectors.toMap(View::storeOrderNo, Function.identity()));
        var result = new HashMap<String, CarryOutcome>();
        for (var binding : bound) {
            var view = views.get(binding.getStoreOrderNo());
            result.put(binding.getBatchNo(), view == null ? platformPaid(entity, store, actor, binding)
                    : switch (view.status()) {
                        case View.AWAITING_PAYMENT -> CarryOutcome.WAIT_PAY;
                        case View.CANCELLED -> CarryOutcome.CANCELLED;
                        default -> CarryOutcome.PAID;
                    });
        }
        return result;
    }

    /** 外卖平台代收的单，门店订单里没有收款，看原单付清没有 */
    private CarryOutcome platformPaid(String entity, String store, String actor, FnbCoreOrderBinding binding) {
        var owner = coreOrders.get();
        if (owner == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        var source = owner.getForStore(new Scope(MAIN, entity, store), actor, binding.getPaymentRootNo());
        return source != null && "PAID".equals(source.status()) ? CarryOutcome.PAID : CarryOutcome.UNKNOWN;
    }

    /** 分段查，去掉空的和重复的；一个都没有就不查。 */
    static <T> List<T> in(Collection<String> keys, Function<List<String>, List<T>> query) {
        var wanted = keys.stream().filter(Objects::nonNull).distinct().toList();
        var result = new ArrayList<T>();
        for (int from = 0; from < wanted.size(); from += CHUNK)
            result.addAll(query.apply(wanted.subList(from, Math.min(wanted.size(), from + CHUNK))));
        return result;
    }
}
