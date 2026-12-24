package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingFeeAllocation;
import ai.neargo.shop.common.pricing.PricingPortion;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxEngine;
import ai.neargo.shop.common.pricing.TaxLineResult;
import ai.neargo.shop.common.promotion.CouponCalculation;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.FeeScopeAdjustment;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Line;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Receipt;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Reduction;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Release;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.trade.event.SubOrderCompletion;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingFeeScopePort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.trade.delivery.IndustryLineProgress;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows.Journal;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.policy.IndustryOrderAllocationPolicy;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.service.IndustryOrderAmendmentService;
import ai.neargo.shop.trade.stock.IndustryStockHolds;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Append-only unpaid debt corrections; inventory release and source evidence retain their original
 * owners.
 */
@Service
public class IndustryOrderAmendmentServiceImpl implements IndustryOrderAmendmentService {
    private final IndustryOrderAmendmentMapper persistence;
    private final TradeStatusWriter writer;
    private final OutboxEventBus events;
    private final TransactionTemplate tx;
    private final TransactionTemplate projectionRead;
    private final ObjectMapper json;
    private final IndustryOrderSourceMapper sources;
    private final PaymentMapper orders;
    private final StoreOrderMapper subs;
    private final OrderItemMapper items;
    private final MerchantScopeFactsPort merchants;
    private final ObjectProvider<InventoryDemandPlanPort> inventory;
    private final ObjectProvider<IndustryAmendmentSourcePort> evidence;
    private final ObjectProvider<PricingFeeScopePort> fees;
    private final IndustrySourceRegistry industries;
    private final IndustryStockHolds holds;
    private final IndustryLineProgress progress;

    private record Facts(
            OrdIndustryOrderSource source, OrdOrder order, OrdSubOrder sub, List<OrdItem> items) {}

    public IndustryOrderAmendmentServiceImpl(
            IndustryOrderAmendmentMapper persistence,
            TradeStatusWriter writer,
            OutboxEventBus events,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            ObjectMapper json,
            IndustryOrderSourceMapper sources,
            PaymentMapper orders,
            StoreOrderMapper subs,
            OrderItemMapper items,
            MerchantScopeFactsPort merchants,
            ObjectProvider<InventoryDemandPlanPort> inventory,
            ObjectProvider<IndustryAmendmentSourcePort> evidence,
            ObjectProvider<PricingFeeScopePort> fees,
            IndustrySourceRegistry industries,
            IndustryStockHolds holds,
            IndustryLineProgress progress) {
        this.persistence = persistence;
        this.writer = writer;
        this.events = events;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        projectionRead = new TransactionTemplate(manager);
        projectionRead.setReadOnly(true);
        projectionRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.json = json;
        this.sources = sources;
        this.orders = orders;
        this.subs = subs;
        this.items = items;
        this.merchants = merchants;
        this.inventory = inventory;
        this.evidence = evidence;
        this.fees = fees;
        this.industries = industries;
        this.holds = holds;
        this.progress = progress;
    }

    @Override
    public Receipt amend(Command c, String key) {
        outside();
        if (c == null
                || c.lines().isEmpty()
                || c.lines().size() > 1000
                || c.expectedSubVersion() < 0
                || c.expectedSubVersion() == Long.MAX_VALUE
                || !MaterialCatalogFacts.validKey(c.sourceReturnNo(), 32)
                || c.sourceHash() == null
                || !c.sourceHash().matches("[0-9a-f]{64}")
                || c.reason() == null
                || c.reason().isBlank()
                || c.reason().length() > 255) throw bad();
        authorize(c.reference(), c.actorNo(), key);
        var ref = c.reference();
        String operation = operation(ref, key), hash = PricingSnapshotHash.of(c);
        var known = sql(() -> byKey(ref, operation));
        if (known != null) {
            same(known, hash);
            if (known.confirmed()) return sql(() -> project(known, ref));
            return execute(known, c);
        }
        var source = evidence(ref).get(ref, c.sourceReturnNo());
        if (source == null
                || !ref.equals(source.reference())
                || !c.sourceReturnNo().equals(source.returnNo())
                || !c.sourceHash().equals(source.sourceHash())
                || !c.actorNo().equals(source.actorNo())
                || !"HANDLED".equals(source.kitchenStatus())
                || !canonical(c.lines()).equals(canonical(source.lines()))
                || !Objects.equals(c.replacementCartNo(), source.replacementCartNo()))
            throw conflict();
        var prepared =
                write(
                        () -> {
                            var f = facts(ref, true);
                            eligible(f);
                            if (!Objects.equals(f.sub().getVersion(), c.expectedSubVersion())) throw conflict();
                            var prior = byKey(ref, operation);
                            if (prior != null) {
                                same(prior, hash);
                                return prior;
                            }
                            exclusive(f);
                            // 有清单的先核对；整单都不记库存的没有清单，其余没有清单的不开放
                            if (!holds.nothing(f.source())) plan(f);
                            var allocations = allocations(f);
                            var originalFees = originalFeeAllocations(f, ref, allocations);
                            var deltas = new ArrayList<Calculated>();
                            long amount = 0;
                            for (var r : c.lines()) {
                                var original =
                                        f.items().stream()
                                                .filter(
                                                        i ->
                                                                Objects.equals(
                                                                        i.getId(), r.orderItemId()))
                                                .findFirst()
                                                .orElseThrow(
                                                        IndustryOrderAmendmentServiceImpl
                                                                ::conflict);
                                var allocation =
                                        allocations.stream()
                                                .filter(
                                                        a ->
                                                                a.orderItemId() == r.orderItemId()
                                                                        && a.componentRef()
                                                                                .equals(
                                                                                        r
                                                                                                .sourceComponentRef()))
                                                .findFirst()
                                                .orElseThrow(
                                                        IndustryOrderAmendmentServiceImpl
                                                                ::conflict);
                                if (!Objects.equals(
                                                original.getSourceComponentRef(),
                                                r.sourceComponentRef())
                                        || original.getSaleQuantity() == null
                                        || !Objects.equals(original.getQuantityUnit(), r.unit())
                                        || !Objects.equals(allocation.quantityUnit(), r.unit())
                                        || allocation
                                                        .saleQuantity()
                                                        .compareTo(original.getSaleQuantity())
                                                != 0) throw conflict();
                                BigDecimal quantity;
                                try {
                                    quantity =
                                            InventoryDemandPlanFacts.quantity(r.quantity(), false);
                                } catch (IllegalArgumentException invalid) {
                                    throw bad();
                                }
                                if (!Set.of("CANCEL", "LOSS", "KEEP", "COMP", "GIFT")
                                        .contains(r.disposition())) throw bad();
                                var previous = persistence.reduced(ref, original.getId());
                                var cumulative = previous.add(quantity);
                                if (cumulative.compareTo(original.getSaleQuantity()) > 0)
                                    throw conflict();
                                if ("CANCEL".equals(r.disposition())
                                        && quantity.compareTo(outstanding(original)) > 0) throw conflict();
                                long priorMoney = persistence.moneyReduced(ref, original.getId());
                                long goodsBase =
                                        Math.subtractExact(
                                                allocation.amountMinor(),
                                                originalFees
                                                        .getOrDefault(
                                                                allocation.orderItemId(),
                                                                new MoneyBasis(0, 0))
                                                        .gross());
                                if (goodsBase < 0) throw conflict();
                                long entitlement =
                                        BigDecimal.valueOf(goodsBase)
                                                .multiply(cumulative)
                                                .divide(
                                                        original.getSaleQuantity(),
                                                        0,
                                                        RoundingMode.FLOOR)
                                                .longValueExact();
                                long delta = Math.subtractExact(entitlement, priorMoney);
                                if (delta < 0) throw conflict();
                                amount = Math.addExact(amount, delta);
                                var goodsMoney =
                                        originalGoodsMoney(
                                                f,
                                                ref,
                                                allocation,
                                                originalFees.getOrDefault(
                                                        allocation.orderItemId(),
                                                        new MoneyBasis(0, 0)));
                                if (goodsMoney.gross() != goodsBase) throw conflict();
                                long netEntitlement =
                                        goodsBase == 0
                                                ? 0
                                                : BigDecimal.valueOf(goodsMoney.net())
                                                        .multiply(BigDecimal.valueOf(entitlement))
                                                        .divide(
                                                                BigDecimal.valueOf(goodsBase),
                                                                0,
                                                                RoundingMode.FLOOR)
                                                        .longValueExact();
                                long netDelta =
                                        Math.subtractExact(
                                                netEntitlement,
                                                persistence.netReduced(ref, original.getId()));
                                if (netDelta < 0 || netDelta > delta) throw conflict();
                                deltas.add(
                                        new Calculated(
                                                r,
                                                delta,
                                                netDelta,
                                                Math.subtractExact(delta, netDelta)));
                            }
                            var no = BizKey.next("IAMD");
                            long debtDelta = Math.negateExact(amount);
                            if (Math.addExact(
                                            effectiveDebt(ref, f.order().getPayAmount()), debtDelta)
                                    < 0) throw conflict();
                            var draft =
                                    new IndustryOrderAmendmentRows.Draft(
                                            ref,
                                            no,
                                            operation,
                                            hash,
                                            OrdAfterSale.RETURN_DISH,
                                            c.sourceReturnNo(),
                                            false,
                                            c.actorNo(),
                                            c.reason(),
                                            f.order().getCurrency(),
                                            debtDelta,
                                            Math.negateExact(
                                                    deltas.stream().mapToLong(Calculated::net).sum()),
                                            Math.negateExact(
                                                    deltas.stream().mapToLong(Calculated::tax).sum()));
                            persistence.insert(draft);
                            for (var d : deltas)
                                persistence.insertLine(
                                        draft,
                                        new IndustryOrderAmendmentRows.Line(
                                                d.line().orderItemId(),
                                                d.line().quantity(),
                                                d.line().disposition(),
                                                d.money(),
                                                d.net(),
                                                d.tax()));
                            return byKey(ref, operation);
                        });
        return execute(prepared, c);
    }

    private record Calculated(Reduction line, long money, long net, long tax) {}

    /** 还没交付、也没免掉的份数 */
    private BigDecimal outstanding(OrdItem item) {
        var now = progress.of(item);
        var left = item.getSaleQuantity().subtract(now.voided()).subtract(now.done());
        if (left.signum() < 0) throw conflict();
        return left;
    }

    /** 这次退菜免掉几份交付：顾客留着的一份不免；报损的可能是上过的，只免还没交的 */
    private BigDecimal released(OrdItem item, IndustryOrderAmendmentRows.Line line) {
        return switch (line.disposition()) {
            case "CANCEL" -> line.quantity();
            case "LOSS" -> line.quantity().min(outstanding(item));
            default -> BigDecimal.ZERO;
        };
    }

    private Receipt execute(Journal journal, Command c) {
        var ref = c.reference();
        try {
            var f = sql(() -> facts(ref, false));
            if (holds.nothing(f.source())) return confirm(journal, c);
            var p = plan(f);
            var proof = provider(inventory).query(p.scope());
            var targets = new ArrayList<InventoryDemandPlanPort.Target>();
            for (var r : c.lines())
                if ("CANCEL".equals(r.disposition())) {
                    var branches =
                            p.branches().stream()
                                    .filter(
                                            b ->
                                                    b.sourceComponentRef()
                                                            .equals(r.sourceComponentRef()))
                                    .toList();
                    if (branches.isEmpty())
                        continue; // MAIN assembly containers carry no stock leaf.
                    if (branches.size() != 1) throw conflict();
                    var branch = branches.getFirst();
                    var cumulative =
                            sql(() -> persistence.cancelled(ref, r.orderItemId()))
                                    .add(r.quantity());
                    for (var leaf : branch.leaves()) {
                        BigDecimal target;
                        try {
                            target =
                                    leaf.quantity()
                                            .multiply(cumulative)
                                            .divide(branch.quantity(), 6, RoundingMode.UNNECESSARY);
                        } catch (ArithmeticException unsupported) {
                            throw conflict();
                        }
                        targets.add(new InventoryDemandPlanPort.Target(leaf.leafRef(), target));
                    }
                }
            if (!targets.isEmpty())
                proof =
                        provider(inventory)
                                .releaseTo(p.scope(), journal.amendmentNo(), p.planHash(), targets);
            if (!p.scope().equals(proof.scope()) || !p.planHash().equals(proof.planHash()))
                throw conflict();
            for (var target : targets)
                if (proof.lines().stream()
                        .noneMatch(
                                l ->
                                        l.leafRef().equals(target.leafRef())
                                                && l.releasedQty().compareTo(target.cumulativeQty())
                                                        >= 0)) throw conflict();
            return confirm(journal, c);
        } catch (RuntimeException unknown) {
            write(
                    () -> {
                        persistence.unknown(journal.id());
                        return null;
                    });
            throw unknown;
        }
    }

    private Receipt confirm(Journal journal, Command c) {
        var ref = c.reference();
        return write(
                () -> {
                    // 先锁订单再看办没办完：同一个键并发两次时，后到的只能拿回结果，不能再减一遍
                    var locked = facts(ref, true);
                    var current = byKey(ref, journal.operationKey());
                    if (current.confirmed()) return project(current, ref);
                    eligible(locked);
                    for (var line : persistence.lines(current.amendmentNo())) {
                        var item = item(locked, line.orderItemId());
                        var released = released(item, line);
                        if (released.signum() > 0) progress.release(locked.sub(), item, released, c.actorNo());
                    }
                    persistence.confirm(current.id(), c.actorNo());
                    provider(fees)
                            .reconcileOnAmendment(ref, current.amendmentNo(), c.sourceHash());
                    closeSatisfied(locked, c.actorNo());
                    return project(byKey(ref, current.operationKey()), ref);
                });
    }

    @Override
    public Receipt query(Reference ref, String actor, String key) {
        outside();
        authorize(ref, actor, key);
        var row = sql(() -> byKey(ref, operation(ref, key)));
        if (row == null)
            return sql(
                    () -> {
                        var f = facts(ref, false);
                        return new Receipt(
                                null,
                                ref,
                                "NOT_STARTED",
                                true,
                                f.order().getCurrency(),
                                null,
                                effectiveDebt(ref, f.order().getPayAmount()),
                                f.sub().getVersion(),
                                List.of(),
                                null);
                    });
        sameReference(row, ref);
        if (!actor.equals(row.actorNo())) throw forbidden();
        if (!row.confirmed()) return execute(row, resume(row, ref));
        return sql(() -> project(row, ref));
    }

    /** 命令没有另存：行和原因在售后单上，来源摘要与替换单回头问行业要。期望版本用不上，受理时已经核过 */
    private Command resume(Journal row, Reference ref) {
        var source = evidence(ref).get(ref, row.sourceReturnNo());
        var lines = sql(() -> {
            var f = facts(ref, false);
            return persistence.lines(row.amendmentNo()).stream().map(l -> {
                var item = item(f, l.orderItemId());
                return new Reduction(l.orderItemId(), item.getSourceComponentRef(), l.quantity(),
                        item.getQuantityUnit(), l.disposition());
            }).toList();
        });
        return new Command(ref, row.actorNo(), 0, row.sourceReturnNo(), source.sourceHash(), lines, row.reason(),
                source.replacementCartNo());
    }

    private Reference reference(Journal row) {
        var source = sql(() -> sources.selectOne(Wrappers.<OrdIndustryOrderSource>lambdaQuery()
                .eq(OrdIndustryOrderSource::getTenantNo, row.tenantNo())
                .eq(OrdIndustryOrderSource::getEntityNo, row.entityNo())
                .eq(OrdIndustryOrderSource::getStoreNo, row.storeNo())
                .eq(OrdIndustryOrderSource::getOrderNo, row.orderNo())
                .eq(OrdIndustryOrderSource::getSubOrderNo, row.subOrderNo())));
        return reference(source);
    }

    private static Reference reference(OrdIndustryOrderSource source) {
        return new Reference(new Scope(source.getTenantNo(), source.getEntityNo(), source.getStoreNo()),
                new PricingSourceRef(source.getSourceSystem(), source.getSourceType(), source.getSourceNo(),
                        source.getSourceVersion(), null, null),
                source.getOrderNo(), source.getSubOrderNo());
    }

    @Override
    public void waive(String entityNo, String storeNo, String orderNo, String operatorNo, List<Release> waived) {
        write(() -> {
            var source = sources.selectOne(Wrappers.<OrdIndustryOrderSource>lambdaQuery()
                    .eq(OrdIndustryOrderSource::getTenantNo, "MAIN").eq(OrdIndustryOrderSource::getEntityNo, entityNo)
                    .eq(OrdIndustryOrderSource::getStoreNo, storeNo).eq(OrdIndustryOrderSource::getOrderNo, orderNo));
            if (source == null) throw missing();
            var f = facts(reference(source), true);
            if (!"POSTPAY".equals(source.getOrderMode())
                    || Fulfillments.MERCHANT_DELIVERY.equals(f.sub().getFulfillment())) throw bad();
            if (!Set.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING).contains(f.sub().getStatus())) return null;
            // 交付记到一半时改份数或版本，那一次就再也记不完
            exclusive(f);
            boolean changed = false;
            for (var target : waived) {
                var item = f.items().stream()
                        .filter(i -> target.sourceComponentRef().equals(i.getSourceComponentRef())).findFirst()
                        .orElseThrow(IndustryOrderAmendmentServiceImpl::bad);
                var more = target.cancelled().subtract(progress.of(item).voided()).min(outstanding(item));
                if (more.signum() <= 0) continue;
                progress.release(f.sub(), item, more, operatorNo);
                changed = true;
            }
            if (changed) closeSatisfied(f, operatorNo);
            return null;
        });
    }

    private static OrdItem item(Facts f, Long id) {
        return f.items().stream().filter(i -> i.getId().equals(id)).findFirst()
                .orElseThrow(IndustryOrderAmendmentServiceImpl::conflict);
    }

    @Override
    public Receipt adjustFee(FeeScopeAdjustment c, String key) {
        outside();
        if (c == null
                || c.expectedSubVersion() < 0
                || c.targetFeeMinor() < 0
                || c.reason() == null
                || c.reason().isBlank()
                || c.reason().length() > 255) throw bad();
        authorize(c.reference(), c.actorNo(), key);
        var ref = c.reference();
        String operation = operation(ref, key), hash = PricingSnapshotHash.of(c);
        return write(
                () -> {
                    var f = facts(ref, true);
                    var prior = byKey(ref, operation);
                    if (prior != null) {
                        same(prior, hash);
                        return project(prior, ref);
                    }
                    eligible(f);
                    if (!Objects.equals(f.sub().getVersion(), c.expectedSubVersion())) throw conflict();
                    exclusive(f);
                    var authority =
                            provider(fees)
                                    .authorizeAdjustment(
                                            ref.scope(),
                                            c.feeApplicationNo(),
                                            c.targetFeeMinor(),
                                            c.sourceHash());
                    if (!ref.orderNo().equals(authority.orderNo())
                            || !ref.subOrderNo().equals(authority.subOrderNo())
                            || !f.order().getCurrency().equals(authority.currency())
                            || !c.sourceHash().equals(authority.sourceHash())) throw conflict();
                    var feeMoney = feeMoney(f, c, authority);
                    long delta = feeMoney.grossDelta();
                    if (Math.addExact(effectiveDebt(ref, f.order().getPayAmount()), delta) < 0)
                        throw conflict();
                    String no = BizKey.next("IAMD");
                    var draft =
                            new IndustryOrderAmendmentRows.Draft(
                                    ref,
                                    no,
                                    operation,
                                    hash,
                                    OrdAfterSale.AMEND,
                                    null,
                                    true,
                                    c.actorNo(),
                                    c.reason(),
                                    authority.currency(),
                                    delta,
                                    feeMoney.netDelta(),
                                    feeMoney.taxDelta());
                    persistence.insert(draft);
                    for (var line : feeMoney.lines()) persistence.insertFeeLine(draft, line);
                    provider(fees)
                            .completeAdjustment(
                                    ref.scope(),
                                    c.feeApplicationNo(),
                                    c.targetFeeMinor(),
                                    c.sourceHash(),
                                    c.actorNo(),
                                    key);
                    bump(f.sub());
                    return project(byKey(ref, operation), ref);
                });
    }

    @Override
    public int recover(int limit) {
        outside();
        if (limit < 1 || limit > 200) throw bad();
        var pending = sql(() -> persistence.pending(limit));
        int completed = 0;
        for (var row : pending)
            try {
                var r = execute(row, resume(row, reference(row)));
                if (!r.pending()) completed++;
            } catch (RuntimeException unknown) {
                LoggerFactory.getLogger(getClass())
                        .warn(
                                "Unpaid amendment recovery unresolved: {}",
                                row.amendmentNo(),
                                unknown);
            }
        return completed;
    }

    private record FeeMoney(
            long grossDelta,
            long netDelta,
            long taxDelta,
            List<IndustryOrderAmendmentRows.FeeLine> lines) {
        public FeeMoney {
            lines = List.copyOf(lines);
        }
    }

    private FeeMoney feeMoney(
            Facts facts,
            FeeScopeAdjustment command,
            PricingFeeScopePort.AdjustmentAuthority authority) {
        var app = persistence.feeApplication(command.reference(), command.feeApplicationNo());
        if (app == null || !facts.source().getQuoteNo().equals(app.quoteNo())) throw conflict();
        var snapshot = persistence.quoteResult(command.reference(), app.quoteNo());
        if (snapshot == null) throw conflict();
        var result = json.readTree(snapshot);
        var tax = json.treeToValue(result.get("tax"), MerchantTaxSnapshot.class);
        var plan = json.treeToValue(result.get("feePlan"), PricingFeeFacts.Plan.class);
        if (plan == null || !PricingSnapshotHash.of(plan.fees()).equals(plan.planHash()))
            throw conflict();
        var selected =
                plan.fees().stream()
                        .filter(
                                f ->
                                        f.rule().ruleNo().equals(app.ruleNo())
                                                && f.rule().revisionNo().equals(app.revisionNo())
                                                && f.source().scopeNo().equals(app.scopeNo()))
                        .toList();
        if (selected.size() != 1 || selected.getFirst().entries().isEmpty()) throw conflict();
        var resolved = selected.getFirst();
        var first = resolved.entries().getFirst();
        if (resolved.entries().stream()
                        .anyMatch(
                                e ->
                                        !e.invoiceRef().equals(first.invoiceRef())
                                                || e.taxClass() != first.taxClass())
                || resolved.entries().stream().mapToLong(PricingFeeFacts.Entry::amountMinor).sum()
                        != app.feeMinor()) throw conflict();
        PricingUnit source = null;
        for (var node : result.get("lines")) {
            var candidate = json.treeToValue(node.get("source"), PricingUnit.class);
            if (PricingPortion.from(candidate).equals(first.portion())) {
                source = candidate;
                break;
            }
        }
        if (source == null) throw conflict();
        var before =
                feeTax(
                        source,
                        first,
                        tax,
                        authority.currency(),
                        authority.currentFeeMinor(),
                        facts.source().getSourceHash(),
                        facts.source().getSourceVersion());
        var after =
                feeTax(
                        source,
                        first,
                        tax,
                        authority.currency(),
                        authority.targetFeeMinor(),
                        facts.source().getSourceHash(),
                        facts.source().getSourceVersion());
        var original = allocations(facts);
        var beforeShares = feeShares(resolved, before, authority.currentFeeMinor());
        var afterShares = feeShares(resolved, after, authority.targetFeeMinor());
        var lineDeltas = new LinkedHashMap<Long, IndustryOrderAmendmentRows.FeeLine>();
        for (int i = 0; i < resolved.entries().size(); i++) {
            var entry = resolved.entries().get(i);
            var allocation =
                    original.stream()
                            .filter(
                                    o ->
                                            o.sourceLineNo().equals(entry.portion().sourceLineNo())
                                                    && o.componentRef()
                                                            .equals(entry.portion().componentRef()))
                            .findFirst()
                            .orElseThrow(IndustryOrderAmendmentServiceImpl::conflict);
            long delta = Math.subtractExact(afterShares.get(i), beforeShares.get(i));
            var previous = lineDeltas.get(allocation.orderItemId());
            lineDeltas.put(
                    allocation.orderItemId(),
                    new IndustryOrderAmendmentRows.FeeLine(
                            allocation.orderItemId(),
                            Math.addExact(previous == null ? 0 : previous.amountMinor(), delta)));
        }
        long grossDelta = Math.subtractExact(after.gross().minor(), before.gross().minor());
        if (lineDeltas.values().stream()
                        .mapToLong(IndustryOrderAmendmentRows.FeeLine::amountMinor)
                        .sum()
                != grossDelta) throw conflict();
        return new FeeMoney(
                grossDelta,
                Math.subtractExact(after.net().minor(), before.net().minor()),
                Math.subtractExact(after.tax().minor(), before.tax().minor()),
                List.copyOf(lineDeltas.values()));
    }

    private TaxLineResult feeTax(
            PricingUnit original,
            PricingFeeFacts.Entry fee,
            MerchantTaxSnapshot tax,
            String currency,
            long amount,
            String hash,
            long version) {
        String component =
                "FEE:"
                        + PricingSnapshotHash.of(
                                        List.of(fee.portion(), fee.ruleNo(), fee.scopeNo()))
                                .substring(0, 32);
        var money = new MoneyMinor(currency, amount);
        var source =
                new PricingUnit(
                        original.sourceLineNo(),
                        component,
                        original.goodsNo(),
                        original.skuNo(),
                        fee.revisionNo(),
                        fee.invoiceRef(),
                        BigDecimal.ZERO,
                        BigDecimal.ONE,
                        money,
                        money);
        return new TaxEngine()
                .estimateConfigured(
                        List.of(
                                new TaxEngine.Line(
                                        source, fee.taxClass(), tax.priceTaxMode(), money)),
                        tax,
                        hash,
                        version)
                .lines()
                .getFirst();
    }

    private List<Long> feeShares(PricingFeeFacts.Resolved fee, TaxLineResult tax, long price) {
        var prices =
                PricingFeeAllocation.allocate(
                        price,
                        fee.entries().stream().map(PricingFeeFacts.Entry::amountMinor).toList(),
                        fee.step());
        if (tax.priceMode() == PriceTaxMode.INCLUSIVE) return prices;
        var taxes = CouponCalculation.allocate(tax.tax().minor(), prices);
        var gross = new ArrayList<Long>();
        for (int i = 0; i < prices.size(); i++)
            gross.add(Math.addExact(prices.get(i), taxes.get(i)));
        return List.copyOf(gross);
    }

    private record MoneyBasis(long gross, long net) {
        MoneyBasis add(MoneyBasis other) {
            return new MoneyBasis(Math.addExact(gross, other.gross), Math.addExact(net, other.net));
        }
    }

    private MoneyBasis originalGoodsMoney(
            Facts facts, Reference ref, IndustryOrderPort.Allocation allocation, MoneyBasis fee) {
        var result = json.readTree(persistence.quoteResult(ref, facts.source().getQuoteNo()));
        long gross = 0, net = 0;
        int matched = 0;
        for (var line : result.path("lines")) {
            var source = json.treeToValue(line.get("source"), PricingUnit.class);
            if (!allocation.sourceLineNo().equals(source.sourceLineNo())
                    || !allocation.componentRef().equals(source.componentRef())) continue;
            var amounts = line.path("amounts");
            if (!amounts.path("receivableMinor").isIntegralNumber()
                    || !amounts.path("netMinor").isIntegralNumber()) throw conflict();
            gross = Math.addExact(gross, amounts.get("receivableMinor").longValue());
            net = Math.addExact(net, amounts.get("netMinor").longValue());
            matched++;
        }
        if (matched == 0) {
            IndustryOrderAllocationPolicy.requireIncludedZero(
                    json,
                    facts.source().getAllocationsJson(),
                    facts.order().getPayGroupNo(),
                    allocation);
        }
        if (gross != allocation.amountMinor()) throw conflict();
        var basis =
                new MoneyBasis(
                        Math.subtractExact(gross, fee.gross()), Math.subtractExact(net, fee.net()));
        if (basis.net() < 0 || basis.net() > basis.gross()) throw conflict();
        return basis;
    }

    private Map<Long, MoneyBasis> originalFeeAllocations(
            Facts facts, Reference ref, List<IndustryOrderPort.Allocation> original) {
        var snapshot = persistence.quoteResult(ref, facts.source().getQuoteNo());
        if (snapshot == null) throw conflict();
        var result = json.readTree(snapshot);
        var node = result.get("feePlan");
        var totals = new HashMap<Long, MoneyBasis>();
        if (node == null || node.isNull()) return totals;
        var plan = json.treeToValue(node, PricingFeeFacts.Plan.class);
        if (!PricingSnapshotHash.of(plan.fees()).equals(plan.planHash())) throw conflict();
        var tax = json.treeToValue(result.get("tax"), MerchantTaxSnapshot.class);
        for (var fee : plan.fees()) {
            if (fee.entries().isEmpty()) continue;
            var first = fee.entries().getFirst();
            if (fee.entries().stream()
                    .anyMatch(
                            e ->
                                    !e.invoiceRef().equals(first.invoiceRef())
                                            || e.taxClass() != first.taxClass())) throw conflict();
            PricingUnit source = null;
            for (var line : result.get("lines")) {
                var candidate = json.treeToValue(line.get("source"), PricingUnit.class);
                if (PricingPortion.from(candidate).equals(first.portion())) {
                    source = candidate;
                    break;
                }
            }
            if (source == null) throw conflict();
            long amount =
                    fee.entries().stream().mapToLong(PricingFeeFacts.Entry::amountMinor).sum();
            var invoice =
                    feeTax(
                            source,
                            first,
                            tax,
                            facts.order().getCurrency(),
                            amount,
                            facts.source().getSourceHash(),
                            facts.source().getSourceVersion());
            var shares = feeShares(fee, invoice, amount);
            var taxShares =
                    tax.algorithm() == null
                            ? CouponCalculation.allocate(invoice.tax().minor(), shares)
                            : feeTaxInLines(fee, result.get("lines"));
            for (int i = 0; i < fee.entries().size(); i++) {
                var entry = fee.entries().get(i);
                var allocation =
                        original.stream()
                                .filter(
                                        o ->
                                                o.sourceLineNo()
                                                                .equals(
                                                                        entry.portion()
                                                                                .sourceLineNo())
                                                        && o.componentRef()
                                                                .equals(
                                                                        entry.portion()
                                                                                .componentRef()))
                                .findFirst()
                                .orElseThrow(IndustryOrderAmendmentServiceImpl::conflict);
                totals.merge(
                        allocation.orderItemId(),
                        new MoneyBasis(
                                shares.get(i), Math.subtractExact(shares.get(i), taxShares.get(i))),
                        MoneyBasis::add);
            }
        }
        return totals;
    }

    /** 按整张单算税的（台湾），行上的税是摊来的，单独拿费用再算一次会对不上；费用占这一行多少，就占这一行的税多少 */
    private List<Long> feeTaxInLines(PricingFeeFacts.Resolved fee, JsonNode lines) {
        var result = new ArrayList<Long>();
        for (var entry : fee.entries()) {
            long tax = 0;
            for (var line : lines) {
                if (!PricingPortion.from(json.treeToValue(line.get("source"), PricingUnit.class))
                        .equals(entry.portion())) continue;
                long receivable = line.path("amounts").path("receivableMinor").asLong();
                if (receivable > 0)
                    tax = BigDecimal.valueOf(line.path("amounts").path("taxMinor").asLong())
                            .multiply(BigDecimal.valueOf(entry.amountMinor()))
                            .divide(BigDecimal.valueOf(receivable), 0, RoundingMode.FLOOR).longValueExact();
            }
            result.add(tax);
        }
        return result;
    }

    @Override
    public EffectiveProjection effectiveAllocations(
            Reference ref, List<IndustryOrderPort.Allocation> original) {
        if (ref == null || original == null) throw bad();
        return sql(
                () ->
                        projectionRead.execute(
                                status -> {
                                    var f = facts(ref, false);
                                    var authoritative = allocations(f);
                                    if (!authoritative.equals(original)) throw conflict();
                                    var applied = persistence.applied(ref);
                                    if (applied.isEmpty())
                                        return new EffectiveProjection(
                                                original,
                                                null,
                                                persistence.receivableAdjustment(
                                                        ref.scope().tenantNo(),
                                                        ref.scope().entityNo(),
                                                        ref.orderNo()));
                                    String hash =
                                            PricingSnapshotHash.of(
                                                    List.of(
                                                            "INDUSTRY_EFFECTIVE_ALLOCATIONS_V1",
                                                            ref,
                                                            f.source().getSourceHash(),
                                                            original,
                                                            applied.stream()
                                                                    .map(
                                                                            a ->
                                                                                    List.of(
                                                                                            a
                                                                                                    .amendmentNo(),
                                                                                            a.requestHash(),
                                                                                            a.type(),
                                                                                            a
                                                                                                    .receivableDeltaMinor()))
                                                                    .toList()));
                                    var result = new ArrayList<IndustryOrderPort.Allocation>();
                                    for (var line : original) {
                                        var qty =
                                                line.saleQuantity()
                                                        .subtract(
                                                                persistence.reduced(ref, line.orderItemId()));
                                        long amount =
                                                Math.addExact(
                                                        Math.subtractExact(
                                                                line.amountMinor(),
                                                                persistence.moneyReduced(
                                                                        ref, line.orderItemId())),
                                                        persistence.feeLineAdjustment(
                                                                ref, line.orderItemId()));
                                        if (qty.signum() < 0 || amount < 0) throw conflict();
                                        String allocationHash =
                                                PricingSnapshotHash.of(
                                                        List.of(
                                                                "EFFECTIVE_ALLOCATION_V1",
                                                                line.hash(),
                                                                qty.stripTrailingZeros()
                                                                        .toPlainString(),
                                                                amount,
                                                                hash));
                                        result.add(
                                                new IndustryOrderPort.Allocation(
                                                        line.sourceLineNo(),
                                                        line.componentRef(),
                                                        line.orderItemId(),
                                                        line.qty(),
                                                        amount,
                                                        line.currency(),
                                                        allocationHash,
                                                        qty,
                                                        line.quantityUnit()));
                                    }
                                    long adjustment =
                                            persistence.receivableAdjustment(
                                                    ref.scope().tenantNo(),
                                                    ref.scope().entityNo(),
                                                    ref.orderNo());
                                    long expected =
                                            Math.addExact(
                                                    original.stream()
                                                            .mapToLong(
                                                                    IndustryOrderPort.Allocation
                                                                            ::amountMinor)
                                                            .sum(),
                                                    applied.stream()
                                                            .mapToLong(
                                                                    IndustryOrderAmendmentRows
                                                                                    .Applied
                                                                            ::receivableDeltaMinor)
                                                            .sum());
                                    if (result.stream()
                                                    .mapToLong(
                                                            IndustryOrderPort.Allocation
                                                                    ::amountMinor)
                                                    .sum()
                                            != expected) throw conflict();
                                    return new EffectiveProjection(result, hash, adjustment);
                                }));
    }

    private void closeSatisfied(Facts f, String actor) {
        boolean complete = true;
        boolean hasDelivered = false;
        for (var item : f.items()) {
            var now = progress.of(item);
            var target = item.getSaleQuantity().subtract(now.voided());
            var delivered = now.done();
            if (target.signum() < 0 || delivered.compareTo(target) > 0) throw conflict();
            if (delivered.compareTo(target) != 0) complete = false;
            if (delivered.signum() > 0) hasDelivered = true;
        }
        if (OrdSubOrder.COMPLETED.equals(f.sub().getStatus())) {
            if (!complete) throw conflict();
            bump(f.sub());
            return;
        }
        if (complete) {
            writer.order(
                    f.sub(),
                    OrderEvent.VERIFIED,
                    Actor.MERCHANT,
                    actor,
                    OrderLogAction.FULFILLED_AFTER_REDUCTION.note(),
                    OrderContext.authorizedOnly()
                            .withRequireBuyerConfirm(
                                    hasDelivered
                                            && Boolean.TRUE.equals(
                                                    Integer.valueOf(1)
                                                            .equals(
                                                                    f.sub()
                                                                            .getRequireBuyerConfirm()))));
            SubOrderCompletion.publishIfCompleted(events, f.sub());
        } else bump(f.sub());
    }

    private void bump(OrdSubOrder sub) {
        if (subs.update(
                        null,
                        Wrappers.<OrdSubOrder>lambdaUpdate()
                                .eq(OrdSubOrder::getId, sub.getId())
                                .eq(OrdSubOrder::getVersion, sub.getVersion())
                                .set(OrdSubOrder::getVersion, sub.getVersion() + 1))
                != 1) throw conflict();
        sub.setVersion(sub.getVersion() + 1);
    }

    private Facts facts(Reference ref, boolean lock) {
        var source =
                sources.selectOne(
                        Wrappers.<OrdIndustryOrderSource>lambdaQuery()
                                .eq(OrdIndustryOrderSource::getTenantNo, ref.scope().tenantNo())
                                .eq(OrdIndustryOrderSource::getEntityNo, ref.scope().entityNo())
                                .eq(OrdIndustryOrderSource::getStoreNo, ref.scope().storeNo())
                                .eq(OrdIndustryOrderSource::getOrderNo, ref.orderNo())
                                .eq(OrdIndustryOrderSource::getSubOrderNo, ref.subOrderNo()));
        if (source == null
                || !ref.source().sourceSystem().equals(source.getSourceSystem())
                || !ref.source().sourceType().equals(source.getSourceType())
                || !ref.source().sourceNo().equals(source.getSourceNo())
                || ref.source().sourceVersion() != source.getSourceVersion()) throw forbidden();
        var order =
                orders.selectOne(
                        Wrappers.<OrdOrder>lambdaQuery()
                                .eq(OrdOrder::getTenantNo, ref.scope().tenantNo())
                                .eq(OrdOrder::getPayGroupNo, ref.orderNo())
                                .last(lock ? "FOR UPDATE" : ""));
        var sub =
                subs.selectOne(
                        Wrappers.<OrdSubOrder>lambdaQuery()
                                .eq(OrdSubOrder::getTenantNo, ref.scope().tenantNo())
                                .eq(OrdSubOrder::getPayGroupNo, ref.orderNo())
                                .eq(OrdSubOrder::getStoreOrderNo, ref.subOrderNo())
                                .eq(OrdSubOrder::getEntityNo, ref.scope().entityNo())
                                .eq(OrdSubOrder::getStoreNo, ref.scope().storeNo())
                                .last(lock ? "FOR UPDATE" : ""));
        if (order == null || sub == null) throw missing();
        var original =
                items.selectList(
                        Wrappers.<OrdItem>lambdaQuery()
                                .eq(OrdItem::getTenantNo, ref.scope().tenantNo())
                                .eq(OrdItem::getPayGroupNo, ref.orderNo())
                                .eq(OrdItem::getStoreOrderNo, ref.subOrderNo()));
        return new Facts(source, order, sub, original);
    }

    private void eligible(Facts f) {
        if (!"POSTPAY".equals(f.source().getOrderMode())
                || !"ACCEPTED".equals(f.source().getStatus())
                || !OrdOrder.WAIT_PAY.equals(f.order().getStatus())
                || f.order().getPaidAt() != null
                || !Set.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING, OrdSubOrder.COMPLETED)
                        .contains(f.sub().getStatus())) throw conflict();
    }

    private void exclusive(Facts f) {
        if (persistence.pendingAmendments(f.source().getTenantNo(), f.sub().getStoreOrderNo()) > 0
                || persistence.pendingFulfillments(
                                f.source().getTenantNo(), f.sub().getStoreOrderNo())
                        > 0) throw conflict();
    }

    private InventoryDemandPlanPort.Plan plan(Facts f) {
        if (f.source().getDemandPlanSnapshot() == null)
            throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
        var p =
                json.readValue(
                        f.source().getDemandPlanSnapshot(), InventoryDemandPlanPort.Plan.class);
        InventoryDemandPlanFacts.validate(p);
        if (!p.planHash().equals(f.source().getDemandPlanHash())
                || !p.scope().externalRef().equals(f.order().getPayGroupNo())) throw conflict();
        return p;
    }

    private List<IndustryOrderPort.Allocation> allocations(Facts f) {
        return ai.neargo.shop.trade.policy.IndustryOrderAllocationPolicy.read(
                json, f.source().getAllocationsJson());
    }

    private long effectiveDebt(Reference ref, Long base) {
        if (base == null) throw conflict();
        return Math.addExact(
                base,
                persistence.receivableAdjustment(
                        ref.scope().tenantNo(), ref.scope().entityNo(), ref.orderNo()));
    }

    /** 只用在办完的改单上；替换单由行业自己记，这里不返回 */
    private Receipt project(Journal row, Reference ref) {
        var f = facts(ref, false);
        var lines = persistence.lines(row.amendmentNo()).stream().map(l -> {
            var item = item(f, l.orderItemId());
            return new Line(l.orderItemId(), item.getSourceComponentRef(), l.quantity(), released(row, ref, item, l),
                    item.getQuantityUnit(), l.receivableReductionMinor());
        }).toList();
        return new Receipt(row.amendmentNo(), ref, row.confirmed() ? "CONFIRMED" : "PREPARED", !row.confirmed(),
                row.currency(), row.receivableDeltaMinor(), effectiveDebt(ref, f.order().getPayAmount()),
                f.sub().getVersion(), lines, null);
    }

    /** 每张改单免掉几份没有另存，由累计免掉的份数按先后还原：先办的先占满 */
    private BigDecimal released(Journal row, Reference ref, OrdItem item, IndustryOrderAmendmentRows.Line line) {
        if (!Set.of("CANCEL", "LOSS").contains(line.disposition())) return BigDecimal.ZERO;
        return progress.of(item).voided().subtract(persistence.releasableBefore(ref, item.getId(), row.id()))
                .max(BigDecimal.ZERO).min(line.quantity());
    }

    private Journal byKey(Reference ref, String key) {
        return persistence.byKey(ref, key);
    }

    private static List<Reduction> canonical(List<Reduction> lines) {
        if (lines == null) throw bad();
        var seen = new HashSet<Long>();
        var result =
                lines.stream()
                        .map(
                                l -> {
                                    if (l == null
                                            || l.orderItemId() == null
                                            || !seen.add(l.orderItemId())) throw bad();
                                    return new Reduction(
                                            l.orderItemId(),
                                            l.sourceComponentRef(),
                                            InventoryDemandPlanFacts.quantity(l.quantity(), false),
                                            l.unit(),
                                            l.disposition());
                                })
                        .sorted(Comparator.comparing(Reduction::orderItemId))
                        .toList();
        return result;
    }

    private void authorize(Reference ref, String actor, String key) {
        if (ref == null
                || ref.scope() == null
                || ref.source() == null
                || !"MAIN".equals(ref.scope().tenantNo())
                || !industries.admits(IndustrySourceRegistry.Use.AMENDMENT, ref.source())
                || !MaterialCatalogFacts.validKey(actor, 32)
                || key == null
                || key.isBlank()
                || key.length() > 128) throw bad();
        if (!merchants.entityActive("MAIN", ref.scope().entityNo())
                || !merchants.storesOwned(
                        "MAIN", ref.scope().entityNo(), Set.of(ref.scope().storeNo())))
            throw forbidden();
    }

    private static void sameReference(Journal row, Reference ref) {
        if (!ref.orderNo().equals(row.orderNo())
                || !ref.subOrderNo().equals(row.subOrderNo())
                || !ref.scope().entityNo().equals(row.entityNo())
                || !ref.scope().storeNo().equals(row.storeNo())) throw forbidden();
    }

    private static void same(Journal row, String hash) {
        if (!hash.equals(row.requestHash())) throw conflict();
    }

    private static String operation(Reference ref, String key) {
        return PricingSnapshotHash.of(List.of("INDUSTRY_AMENDMENT_KEY_V1", ref.scope(), key));
    }

    /** 每个行业各登记一份改单证据，按来源系统取自己那一份 */
    private IndustryAmendmentSourcePort evidence(Reference ref) {
        return single(evidence.orderedStream()
                .filter(e -> ref.source().sourceSystem().equals(e.sourceSystem())));
    }

    private static <T> T provider(ObjectProvider<T> p) {
        return single(p.orderedStream());
    }

    private static <T> T single(Stream<T> found) {
        var all = found.limit(2).toList();
        if (all.size() != 1) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        return all.getFirst();
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Amendment workflow cannot join a caller transaction");
    }

    private static <T> T sql(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(work);
    }

    private <T> T write(Supplier<T> work) {
        return sql(() -> tx.execute(s -> work.get()));
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static BizException forbidden() {
        return BizException.of(ErrorCode.FORBIDDEN);
    }

    private static BizException missing() {
        return BizException.of(ErrorCode.NOT_FOUND);
    }
}
