package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionServiceImpl.FrozenTask;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 启用了定价配置的门店怎么和零售说话（TDD-美业接零售试算与记履约）：要不要走试算、来源里有哪些行、试算、按试算单建单、记履约。
 * 什么时候调、结果怎么落库归 {@link StoreSaleCheckout}。调零售的方法都必须在事务外调用。
 */
public final class PricedCheckout {
    private static final Logger log = LoggerFactory.getLogger(PricedCheckout.class);
    /** 来源类型：一张工单。 */
    public static final String SOURCE_TYPE = "WORK_ORDER";
    /** 柜台渠道（零售价格事实的 {@code channel}）。 */
    private static final String CHANNEL = "POS";
    /** 零售子订单还能记履约的状态；其余（已完成、已退款、已取消）都算终结。 */
    private static final Set<String> FULFILLABLE = Set.of(IndustryOrderPort.WAIT_FULFILL, "FULFILLING");

    private final AppointmentPersistence db;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final StorePrices prices;
    private final ObjectProvider<PricingCheckoutPort> pricing;
    private final ObjectProvider<IndustryOrderPort> industryOrders;
    private final ObjectProvider<IndustryFulfillmentPort> fulfillments;
    private final RedoAppointments redos;

    public PricedCheckout(AppointmentPersistence db, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks, BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings, StorePrices prices, ObjectProvider<PricingCheckoutPort> pricing,
            ObjectProvider<IndustryOrderPort> industryOrders, ObjectProvider<IndustryFulfillmentPort> fulfillments,
            RedoAppointments redos) {
        this.redos = redos;
        this.db = db;
        this.orders = orders;
        this.tasks = tasks;
        this.submissions = submissions;
        this.bindings = bindings;
        this.prices = prices;
        this.pricing = pricing;
        this.industryOrders = industryOrders;
        this.fulfillments = fulfillments;
    }

    /**
     * 送审行冻结的试算来源（{@code frozen_command.pricing}）；有值就是走试算的送审。
     *
     * @param sourceVersion 来源版本：受理那一刻的工单版本
     * @param buyerNo 会员的 userNo；临客为空
     * @param partyNo 临客号；会员为空
     */
    public record Pricing(long sourceVersion, String currency,
            @JsonInclude(JsonInclude.Include.NON_NULL) String buyerNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String partyNo, List<Line> lines) {
        public Pricing {
            lines = List.copyOf(lines);
        }
    }

    /** 来源的一行 = 一项任务：门店价 × 份数。 */
    public record Line(String taskNo, String skuNo, String goodsNo, BigDecimal qty, long priceMinor) {}

    /** 受理前在事务外备好的：买家、币种、门店价，以及改价后带来的试算单。 */
    public record Terms(ReceptionIdentity.VerifiedIdentity customer, String currency,
            Map<String, StorePrices.Price> prices, PricingCheckoutPort.QuoteVO quote) {}

    // ------------------------------------------------------------------ 受理

    /** 这家门店走不走试算。调不通就抛出，不猜。只在受理新送审时问一次，之后看冻结值。 */
    public boolean enabled(String entity, String store) {
        return pricing.getObject().configured(scope(entity, store), StoreSaleCheckout.CALLER);
    }

    /** 受理前备好试算要用的事实；带了试算单的先请零售核对一遍，过期或工单改过在这里就拒绝。 */
    public Terms terms(String entity, String store, String actor, String workOrder, long revision,
            ReceptionIdentity.VerifiedIdentity customer, Collection<String> skuNos, SubmitServicesReq.QuoteRef quote) {
        var priced = new TreeMap<String, StorePrices.Price>();
        for (String sku : skuNos) priced.computeIfAbsent(sku, key -> prices.price(entity, store, key));
        var confirmed = quote == null ? null : pricing.getObject().revalidateStaff(scope(entity, store), actor,
                source(workOrder, revision), quote.quoteNo(), quote.confirmationDigest());
        return new Terms(customer, prices.currency(entity), priced, confirmed);
    }

    /**
     * 调用者已锁工单与所选任务（受理事务内）：定下来源版本并冻结来源。没带试算单的先把工单推一个版本，保证这个来源版本
     * 没人用过（零售一个来源版本只建一张单）；带了的必须就是试算时的那个版本、所选任务就是全部未结服务项。
     */
    Pricing freeze(BtyWorkOrder locked, List<BtyServiceTask> selected, Terms terms, String actor, LocalDateTime now) {
        String entity = locked.getEntityNo(), store = locked.getStoreNo(), number = locked.getWorkOrderNo();
        long version = locked.getVersion();
        if (terms.quote() == null) {
            AppointmentPersistence.require(orders.touchSourceBinding(entity, store, number, version,
                    locked.getScopeRevision(), actor, now) == 1);
            version++;
        } else {
            AppointmentPersistence.require(!submitted(entity, number, version)
                    && taskNos(selected).equals(taskNos(open(entity, store, number))));
        }
        boolean member = "USER".equals(terms.customer().kind());
        return new Pricing(version, terms.currency(), member ? terms.customer().reference() : null,
                member ? null : terms.customer().reference(), lines(selected, terms.prices()));
    }

    /** 这个工单版本有没有被哪次送审用过（被拒的也算）。 */
    private boolean submitted(String entity, String workOrder, long version) {
        return submissions.selectList(Wrappers.<BtyServiceSubmission>lambdaQuery()
                        .eq(BtyServiceSubmission::getTenantNo, BeautyTenant.NO)
                        .eq(BtyServiceSubmission::getEntityNo, entity)
                        .eq(BtyServiceSubmission::getWorkOrderNo, workOrder)
                        .eq(BtyServiceSubmission::getAction, Action.STORE_SALE)).stream()
                .map(this::pricing).anyMatch(frozen -> frozen != null && frozen.sourceVersion() == version);
    }

    private static Set<String> taskNos(List<BtyServiceTask> rows) {
        return rows.stream().map(BtyServiceTask::getTaskNo).collect(Collectors.toSet());
    }

    // ------------------------------------------------------------------ 来源（零售回读）

    /**
     * 零售按来源回读（可能读多次，同一版本内容必须一致）：有占用中的送审冻结了这个版本就给它冻结的行；还在建单的要再核
     * 任务没变。没有送审、又正是工单当前版本的，给全部未结服务项的当前门店价（改价用）。其余都是过期的版本。
     */
    public PricingSourceFactsPort.Snapshot snapshot(PricingSourceFactsPort.Scope scope, PricingSourceRef source) {
        String entity = scope.entityNo(), store = scope.storeNo(), number = source.sourceNo();
        var order = order(scope, source);
        for (var row : db.read(() -> submissions.selectActiveForWorkOrder(entity, store, number))) {
            var frozen = frozen(row);
            if (frozen.pricing() == null || frozen.pricing().sourceVersion() != source.sourceVersion()) continue;
            if (StoreSaleCheckout.placing(row.getTradeState())) requireUnchanged(entity, store, number, frozen.tasks());
            return snapshot(scope, source, frozen.pricing().currency(), frozen.pricing().lines());
        }
        AppointmentPersistence.require(order.getVersion() == source.sourceVersion()
                && !Boolean.TRUE.equals(order.getScopeFrozen())
                && BtyWorkOrder.WORKING.contains(order.getStatus()));
        var open = db.read(() -> open(entity, store, number));
        AppointmentPersistence.require(!open.isEmpty());
        var priced = new TreeMap<String, StorePrices.Price>();
        for (var task : open) priced.computeIfAbsent(task.getSkuNo(), sku -> prices.price(entity, store, sku));
        return snapshot(scope, source, prices.currency(entity), lines(open, priced));
    }

    /** 散客下单时零售要的当事人：只认正在建单、冻结的就是这个临客的送审。 */
    public PricingSourceFactsPort.Party party(IndustryOrderPort.Command command) {
        var identity = command.identity();
        var source = command.source();
        var scope = scope(identity.entityNo(), identity.storeNo());
        order(scope, source);
        boolean frozen = db.read(() -> submissions.selectActiveForWorkOrder(identity.entityNo(), identity.storeNo(),
                        source.sourceNo())).stream().map(this::pricing)
                .anyMatch(value -> value != null && value.sourceVersion() == source.sourceVersion()
                        && identity.partyNo().equals(value.partyNo()));
        AppointmentPersistence.require(frozen);
        return new PricingSourceFactsPort.Party(scope, identity.partyNo(), "GUEST", null, null, null,
                source.sourceNo(), source.sourceVersion());
    }

    /** 工单必须在这家门店；别家的和不存在的一样。 */
    private BtyWorkOrder order(PricingSourceFactsPort.Scope scope, PricingSourceRef source) {
        if (!SOURCE_TYPE.equals(source.sourceType()) || source.scopeNo() != null) {
            throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        }
        var order = db.read(() -> orders.selectScoped(scope.entityNo(), scope.storeNo(), source.sourceNo()));
        if (order == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return order;
    }

    private void requireUnchanged(String entity, String store, String workOrder, List<FrozenTask> frozen) {
        var current = db.read(() -> tasks.selectForWorkOrder(entity, store, workOrder)).stream()
                .collect(Collectors.toMap(BtyServiceTask::getTaskNo, task -> task));
        for (var task : frozen) {
            AppointmentPersistence.require(db.read(() ->
                    task.stillOpen(current.get(task.taskNo()), workOrder, bindings)));
        }
    }

    /** 全部未结的服务项：待开工、没绑单、不是免费补做，也没有被占用中的送审选走。 */
    private List<BtyServiceTask> open(String entity, String store, String workOrder) {
        var occupied = new HashSet<String>();
        submissions.selectActiveForWorkOrder(entity, store, workOrder)
                .forEach(row -> occupied.addAll(frozen(row).taskNos()));
        String redo = redos.aftersaleOf(orders.selectScoped(entity, store, workOrder));
        return tasks.selectForWorkOrder(entity, store, workOrder).stream()
                .filter(task -> !RedoAppointments.free(redo, task) && TaskBindingState.open(task, bindings) && !occupied.contains(task.getTaskNo()))
                .toList();
    }

    private static List<Line> lines(List<BtyServiceTask> selected, Map<String, StorePrices.Price> priced) {
        return selected.stream().map(task -> {
            var price = priced.get(task.getSkuNo());
            AppointmentPersistence.require(price != null);
            return new Line(task.getTaskNo(), task.getSkuNo(), price.goodsNo(), task.getQty(), price.minor());
        }).sorted(Comparator.comparing(Line::taskNo)).toList();
    }

    private static PricingSourceFactsPort.Snapshot snapshot(PricingSourceFactsPort.Scope scope,
            PricingSourceRef source, String currency, List<Line> lines) {
        var components = lines.stream().map(line -> {
            var price = new MoneyMinor(currency, line.priceMinor());
            var amount = new MoneyMinor(currency,
                    Math.multiplyExact(line.priceMinor(), line.qty().longValueExact()));
            return new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.MAIN, new PricingUnit(line.taskNo(),
                    componentRef(line.taskNo()), line.goodsNo(), line.skuNo(),
                    IdempotencyScope.requestHash("BEAUTY_STORE_PRICE", line.skuNo(), currency,
                            Long.toString(line.priceMinor())),
                    line.taskNo(), BigDecimal.ZERO, line.qty(), price, amount));
        }).toList();
        return PricingSourceFacts.freeze(scope, null, source, CHANNEL, PricingSnapshotHash.of(components), components);
    }

    /** 一项任务在零售订单行上的来源组件（{@code ord_item.source_component_ref}）。 */
    static String componentRef(String taskNo) {
        return IdempotencyScope.requestHash("BEAUTY_SERVICE_TASK", taskNo);
    }

    // ------------------------------------------------------------------ 试算与建单

    /** 按冻结的来源试算一次，不用任何权益；每次换一个键。 */
    PricingCheckoutPort.QuoteVO quote(BtyServiceSubmission row, int attempt) {
        var frozen = frozen(row);
        return pricing.getObject().quoteStaff(scope(row), frozen.actorNo(), source(row), PricingCheckoutPort.Selection.none(),
                IdempotencyScope.requestHash("BEAUTY_QUOTE", row.getSubmissionNo(), row.getVersion().toString(),
                        Integer.toString(attempt)));
    }

    /** 按记下的试算单建先付单；同一送审号重放拿回原单。操作人始终是当初送审的员工，换人零售会当成另一个请求。 */
    IndustryOrderPort.Result place(BtyServiceSubmission row) {
        var frozen = frozen(row);
        var placed = industryOrders.getObject().placeForService(new IndustryOrderPort.Command(
                        new IndustryOrderPort.Identity(BeautyTenant.NO, row.getEntityNo(), row.getStoreNo(),
                                frozen.pricing().buyerNo(), frozen.actorNo(), frozen.pricing().partyNo()),
                        source(row), null, row.getQuoteNo(), row.getQuoteDigest(), IndustryOrderPort.Mode.PREPAY, null),
                row.getSubmissionNo(), Fulfillments.STORE_VERIFY, true);
        if (placed.payAmountMinor() == null) {
            throw new IllegalStateException("Industry order not committed: " + placed.status());
        }
        return placed;
    }

    // ------------------------------------------------------------------ 记履约

    /**
     * 零售现在记到多少（只算已完工的任务）、这张子订单是不是已经终结；{@code version} 是这次报成之后的子单版本，没报成为空。
     */
    record Progress(BigDecimal recorded, Long version, boolean closed) {}

    /**
     * 把已了结的任务报给零售。提前结束、只做了一部分的也报整份：履约到此为止，没做的那部分靠退款解决（TDD-美业售后与按量退
     * 规则 14），报小数的话零售的订单永远到不了完成。先问零售进度，落后的逐行报累计数。一次只报一行——某行因退款等被拒，不连累其他行。没有行报成、
     * 零售的子单版本又和上次报完时不同（部分退款，或上次的答复丢了），就按原数再报一行，让零售重新判断订单能不能完成。
     */
    Progress fulfill(BtyServiceSubmission row, List<BtyServiceTask> done) {
        var port = fulfillments.getObject();
        var reference = new IndustryFulfillmentPort.Reference(scope(row), source(row), row.getPayGroupNo(),
                row.getStoreOrderNo());
        var receipt = progress(port, reference, row);
        Long version = null;
        for (var task : done) {
            // 别人刚报过一行、子单版本变了，会冲突一次：重新问过再报
            for (int attempt = 0; attempt < 2 && !closed(receipt); attempt++) {
                var line = line(receipt, task);
                if (line.fulfilledQty().compareTo(task.getQty()) >= 0) break;
                try {
                    receipt = report(port, reference, row, receipt, task, line, task.getQty());
                    version = receipt.subOrderVersion();
                    break;
                } catch (BizException refused) {
                    log.warn("[beauty-fulfillment] 送审 {} 的任务 {} 记履约被拒：{}", row.getSubmissionNo(),
                            task.getTaskNo(), refused.errorCode());
                    long seen = receipt.subOrderVersion();
                    receipt = progress(port, reference, row);
                    if (receipt.subOrderVersion() == seen) break;
                }
            }
        }
        if (version == null && !closed(receipt)
                && !Long.valueOf(receipt.subOrderVersion()).equals(row.getFulfilledVersion())) {
            for (var task : done) {
                var line = line(receipt, task);
                if (line.fulfilledQty().signum() == 0) continue;
                try {
                    receipt = report(port, reference, row, receipt, task, line, line.fulfilledQty());
                    version = receipt.subOrderVersion();
                } catch (BizException refused) {
                    log.warn("[beauty-fulfillment] 送审 {} 重报履约被拒，等恢复：{}", row.getSubmissionNo(),
                            refused.errorCode());
                }
                break;
            }
        }
        return new Progress(recorded(receipt, done), version, closed(receipt));
    }

    private static IndustryFulfillmentPort.Receipt progress(IndustryFulfillmentPort port,
            IndustryFulfillmentPort.Reference reference, BtyServiceSubmission row) {
        return port.query(reference, StoreSaleCheckout.SYSTEM,
                IdempotencyScope.requestHash("BEAUTY_FULFILLMENT_PROGRESS", row.getSubmissionNo()));
    }

    private static IndustryFulfillmentPort.Receipt report(IndustryFulfillmentPort port,
            IndustryFulfillmentPort.Reference reference, BtyServiceSubmission row,
            IndustryFulfillmentPort.Receipt seen, BtyServiceTask task, IndustryFulfillmentPort.FulfilledLine line,
            BigDecimal cumulative) {
        String quantity = cumulative.stripTrailingZeros().toPlainString();
        return port.fulfill(new IndustryFulfillmentPort.Fulfill(reference, StoreSaleCheckout.SYSTEM,
                        seen.subOrderVersion(), Fulfillments.STORE_VERIFY, task.getTaskNo(), null, null, null, null,
                        List.of(new IndustryFulfillmentPort.ItemTarget(line.orderItemId(), line.sourceComponentRef(),
                                new BigDecimal(quantity), line.unit()))),
                IdempotencyScope.requestHash("BEAUTY_FULFILLMENT", row.getSubmissionNo(), task.getTaskNo(), quantity,
                        Long.toString(seen.subOrderVersion())));
    }

    private static BigDecimal recorded(IndustryFulfillmentPort.Receipt receipt, List<BtyServiceTask> done) {
        return done.stream().map(task -> line(receipt, task).fulfilledQty().min(task.getQty()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static IndustryFulfillmentPort.FulfilledLine line(IndustryFulfillmentPort.Receipt receipt,
            BtyServiceTask task) {
        String ref = componentRef(task.getTaskNo());
        return receipt.lines().stream().filter(line -> ref.equals(line.sourceComponentRef())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Retail order misses task " + task.getTaskNo()));
    }

    private static boolean closed(IndustryFulfillmentPort.Receipt receipt) {
        return !FULFILLABLE.contains(receipt.subOrderStatus());
    }

    // ------------------------------------------------------------------

    private StoreSaleCheckout.Frozen frozen(BtyServiceSubmission row) {
        return StoreSaleCheckout.frozen(db, row);
    }

    private Pricing pricing(BtyServiceSubmission row) {
        return frozen(row).pricing();
    }

    private PricingSourceRef source(BtyServiceSubmission row) {
        return source(row.getWorkOrderNo(), pricing(row).sourceVersion());
    }

    private static PricingSourceRef source(String workOrder, long version) {
        return new PricingSourceRef(StoreSaleCheckout.CALLER, SOURCE_TYPE, workOrder, version, null, null);
    }

    private static PricingSourceFactsPort.Scope scope(BtyServiceSubmission row) {
        return scope(row.getEntityNo(), row.getStoreNo());
    }

    private static PricingSourceFactsPort.Scope scope(String entity, String store) {
        return new PricingSourceFactsPort.Scope(BeautyTenant.NO, entity, store);
    }
}
