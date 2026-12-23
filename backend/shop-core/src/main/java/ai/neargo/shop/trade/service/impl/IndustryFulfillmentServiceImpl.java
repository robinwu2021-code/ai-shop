package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.Snapshot;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.State;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Receipt;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.VerifyPickup;
import ai.neargo.shop.trade.event.SubOrderCompletion;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.trade.entity.OrdChannelImport;
import ai.neargo.shop.trade.entity.OrdIndustryFulfillment;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.IndustryFulfillmentMapper;
import ai.neargo.shop.trade.mapper.IndustryPartialFulfillmentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.ChannelImportMapper;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.service.IndustryFulfillmentService;
import ai.neargo.shop.trade.stock.IndustryStockHolds;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Durable source-authorized pickup verification. External inventory issue never holds a platform
 * order lock.
 */
@Service
public class IndustryFulfillmentServiceImpl implements IndustryFulfillmentService {
    private final IndustryFulfillmentMapper journal;
    private final IndustryOrderSourceMapper sources;
    private final PaymentMapper orders;
    private final StoreOrderMapper subs;
    private final OrderItemMapper items;
    private final CreateIntentMapper intents;
    private final StatusCasMapper locks;
    private final IndustrySourceRegistry industries;
    private final MerchantScopeFactsPort owners;
    private final ObjectProvider<InventoryReservationPort> inventory;
    private final TradeStatusWriter writer;
    private final OutboxEventBus events;
    private final ObjectMapper json;
    private final TransactionTemplate write;
    private IndustryPartialFulfillmentMapper partials;
    private ObjectProvider<InventoryDemandPlanPort> exactInventory;

    @Autowired
    public void configurePartial(
            IndustryPartialFulfillmentMapper partials,
            ObjectProvider<InventoryDemandPlanPort> exactInventory) {
        this.partials = partials;
        this.exactInventory = exactInventory;
    }

    private IndustryChannelOrderStore channelOrders;
    private ChannelFulfillmentEvidenceStore channelFulfillmentEvidence;
    private ChannelImportMapper channelImports;

    @Autowired(required = false)
    void channelImports(ChannelImportMapper mapper) {
        this.channelImports = mapper;
    }

    /**
     * New retail handovers must seal original per-action deltas in the final primary transaction.
     */
    @Autowired(required = false)
    public void channelFulfillmentEvidence(ChannelFulfillmentEvidenceStore evidence) {
        this.channelFulfillmentEvidence = evidence;
    }

    /**
     * Only the original channel ledger can grant its independent receivable fulfillment authority.
     */
    @Autowired(required = false)
    public void channelOrderLedger(IndustryChannelOrderStore store) {
        this.channelOrders = store;
    }

    /** 履约方式：到店服务完成沿用门店订单的 STORE_VERIFY，它不占库存，也就没有需求计划 */
    private static final Set<String> KINDS =
            Set.of("PICKUP", "DINE_IN", "DELIVERY_HANDOVER", Fulfillments.STORE_VERIFY);

    private record Facts(
            OrdIndustryOrderSource source,
            OrdOrder order,
            OrdSubOrder sub,
            List<OrdItem> items,
            OrdCreateIntent intent,
            boolean openAfterSale) {}

    public IndustryFulfillmentServiceImpl(
            IndustryFulfillmentMapper journal,
            IndustryOrderSourceMapper sources,
            PaymentMapper orders,
            StoreOrderMapper subs,
            OrderItemMapper items,
            CreateIntentMapper intents,
            MerchantScopeFactsPort owners,
            ObjectProvider<InventoryReservationPort> inventory,
            TradeStatusWriter writer,
            OutboxEventBus events,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            StatusCasMapper locks,
            IndustrySourceRegistry industries) {
        this.journal = journal;
        this.sources = sources;
        this.orders = orders;
        this.subs = subs;
        this.items = items;
        this.intents = intents;
        this.locks = locks;
        this.industries = industries;
        this.owners = owners;
        this.inventory = inventory;
        this.writer = writer;
        this.events = events;
        this.json = json;
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public Receipt fulfill(IndustryFulfillmentPort.Fulfill c, String key) {
        outside();
        if (c == null
                || c.expectedVersion() < 0
                || c.expectedVersion() == Long.MAX_VALUE
                || c.lines().isEmpty()
                || c.lines().size() > 1000
                || !KINDS.contains(Objects.toString(c.kind(), ""))
                || Fulfillments.STORE_VERIFY.equals(c.kind()) && c.planHash() != null
                || c.sourceOperationRef() == null
                || c.sourceOperationRef().isBlank()
                || c.sourceOperationRef().length() > 64) throw bad();
        authorize(c.reference(), c.actorNo(), key);
        var ref = c.reference();
        String operation = operation(ref, key), hash = PricingSnapshotHash.of(c);
        var prepared =
                tx(
                        () -> {
                            var f = facts(ref, true);
                            var prior = byKey(ref, operation, true);
                            if (prior != null) {
                                same(prior, ref, c.actorNo(), hash);
                                return prior;
                            }
                            exactEligible(f, c, false);
                            if (c.expectedVersion() != f.sub().getVersion()) throw conflict();
                            if (!journal.selectList(
                                            Wrappers.<OrdIndustryFulfillment>lambdaQuery()
                                                    .eq(
                                                            OrdIndustryFulfillment::getTenantNo,
                                                            ref.scope().tenantNo())
                                                    .eq(
                                                            OrdIndustryFulfillment::getSubOrderNo,
                                                            ref.subOrderNo())
                                                    .in(
                                                            OrdIndustryFulfillment::getStatus,
                                                            List.of("PREPARED", "UNKNOWN")))
                                    .isEmpty()) throw conflict();
                            var row = new OrdIndustryFulfillment();
                            stamp(row, c.actorNo());
                            row.setFulfillmentNo(BizKey.next("IFUL"));
                            row.setEntityNo(ref.scope().entityNo());
                            row.setStoreNo(ref.scope().storeNo());
                            row.setOrderNo(ref.orderNo());
                            row.setSubOrderNo(ref.subOrderNo());
                            row.setSourceSystem(ref.source().sourceSystem());
                            row.setSourceType(ref.source().sourceType());
                            row.setSourceNo(ref.source().sourceNo());
                            row.setSourceVersion(ref.source().sourceVersion());
                            row.setSourceHash(f.source().getSourceHash());
                            row.setActorNo(c.actorNo());
                            row.setOperationKey(operation);
                            row.setRequestHash(hash);
                            row.setExpectedSubVersion(c.expectedVersion());
                            row.setVerifyCodeHash(
                                    c.verifyCode() == null
                                            ? codeHash("NO_CODE")
                                            : codeHash(c.verifyCode()));
                            row.setFulfillmentKind(c.kind());
                            row.setPlanHash(c.planHash());
                            row.setCommandSnapshot(json.writeValueAsString(c));
                            // 没有需求计划的不在这里动库存：记命令与推进度在同一个事务里做完，失败整笔回滚，不留未决记录。
                            // 占了整件的，订单完成后由出库那一步按冻结的数量出
                            row.setStatus(f.source().getDemandPlanHash() == null ? unplanned(f, c) : "PREPARED");
                            journal.insert(row);
                            return row;
                        });
        if (terminal(prepared)) return exactProject(prepared, sql(() -> facts(ref, false)));
        return executeExact(prepared, ref, c);
    }

    private Receipt executeExact(
            OrdIndustryFulfillment prepared, Reference ref, IndustryFulfillmentPort.Fulfill c) {
        try {
            var f = sql(() -> facts(ref, false));
            exactEligible(f, c, false);
            var plan = exactPlan(f);
            var provider = exactProvider(f,plan);
            var proof = provider.query(plan.scope());
            var targets = exactTargets(f, c, plan);
            if (!targets.isEmpty())
                proof =
                        provider.issueTo(
                                plan.scope(),
                                prepared.getFulfillmentNo(),
                                plan.planHash(),
                                "HANDOVER",
                                targets);
            return exactFinish(prepared, ref, proof);
        } catch (RuntimeException uncertain) {
            markUnknown(prepared, "PARTIAL_FULFILLMENT_RECONCILIATION_REQUIRED");
            throw uncertain;
        }
    }

    @Override
    public int recover(int limit) {
        outside();
        if (limit < 1 || limit > 200) throw bad();
        if (partials == null) return 0;
        var pending = sql(() -> partials.pending(limit));
        int complete = 0;
        for (var row : pending)
            try {
                var command =
                        json.readValue(
                                row.getCommandSnapshot(), IndustryFulfillmentPort.Fulfill.class);
                var receipt = executeExact(row, command.reference(), command);
                if (!receipt.pending()) complete++;
            } catch (RuntimeException unresolved) {
                LoggerFactory.getLogger(getClass())
                        .warn(
                                "Original fulfillment remains pending: {}",
                                row.getFulfillmentNo(),
                                unresolved);
            }
        return complete;
    }

    private ai.neargo.shop.trade.stock.IndustryStockOwnerRouter stockOwners;
    @Autowired(required=false)
    public void stockOwnerRouter(ai.neargo.shop.trade.stock.IndustryStockOwnerRouter router){this.stockOwners=router;}
    private InventoryDemandPlanPort exactProvider(Facts facts,InventoryDemandPlanPort.Plan plan) {
        if(stockOwners!=null)return stockOwners.exact(facts.source().getInventoryOwner(),plan,
                Set.of("POSTPAY","CHANNEL").contains(facts.source().getOrderMode())?3:2);
        return exactProvider();
    }
    private InventoryDemandPlanPort exactProvider() {
        if (exactInventory == null) throw unsupported();
        var ps = exactInventory.orderedStream().limit(2).toList();
        if (ps.size() != 1) throw unsupported();
        return ps.getFirst();
    }

    private InventoryDemandPlanPort.Plan exactPlan(Facts f) {
        if (f.source().getDemandPlanHash() == null || f.source().getDemandPlanSnapshot() == null)
            throw unsupported();
        var p =
                json.readValue(
                        f.source().getDemandPlanSnapshot(), InventoryDemandPlanPort.Plan.class);
        try {
            InventoryDemandPlanFacts.validate(p);
        } catch (IllegalArgumentException malformed) {
            throw conflict();
        }
        boolean channel = "CHANNEL".equals(f.source().getOrderMode());
        if (channel && (channelOrders == null || !p.equals(channelOrders.acceptedPlan(f.source()))))
            throw conflict();
        if (!p.planHash().equals(f.source().getDemandPlanHash())
                || !p.planNo().equals(f.source().getDemandPlanNo())
                || !channel && !p.scope().externalRef().equals(f.order().getPayGroupNo())
                || !p.scope().entityNo().equals(f.source().getEntityNo())) throw conflict();
        return p;
    }

    private void exactEligible(Facts f, IndustryFulfillmentPort.Fulfill c, boolean completed) {
        boolean service = Fulfillments.STORE_VERIFY.equals(c.kind());
        boolean channel = "CHANNEL".equals(f.source().getOrderMode());
        if (channel || f.source().getDemandPlanHash() != null) exactPlan(f);
        if (partials == null
                || partials.pendingAmendments(
                                f.source().getTenantNo(),
                                f.source().getEntityNo(),
                                f.sub().getStoreOrderNo())
                        > 0) throw conflict();
        if (!channel
                        && (f.intent() == null
                                || !OrdCreateIntent.COMMITTED.equals(f.intent().getStatus()))
                || f.openAfterSale()
                || !Objects.equals(c.planHash(), f.source().getDemandPlanHash())
                || !(service ? Set.of(2) : Set.of(2, 3))
                        .contains(f.sub().getInventoryLifecycleVersion())) throw conflict();
        if (!Set.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING).contains(f.sub().getStatus())
                && !(completed && OrdSubOrder.COMPLETED.equals(f.sub().getStatus()))
                && !servedAfterReturn(f, c))
            throw conflict();
        if (f.sub().getInventoryLifecycleVersion() == 2) {
            if (!Set.of("BOUND", "ACCEPTED").contains(f.source().getStatus())
                    || !"PREPAY".equals(f.source().getOrderMode())
                    || !OrdOrder.PAID.equals(f.order().getStatus())
                    || f.order().getPaidAt() == null) throw conflict();
        } else if (channel) {
            if (!"ACCEPTED".equals(f.source().getStatus())
                    || !OrdOrder.WAIT_CHANNEL_PAY.equals(f.order().getStatus())
                    || f.order().getPaidAt() != null
                    || f.order().getPayTradeNo() != null) throw conflict();
        } else if (!"POSTPAY".equals(f.source().getOrderMode())
                || !"ACCEPTED".equals(f.source().getStatus())
                || !Set.of(OrdOrder.WAIT_PAY, OrdOrder.PAID).contains(f.order().getStatus()))
            throw conflict();
        String expected =
                switch (c.kind()) {
                    case "PICKUP" -> Fulfillments.STORE_PICKUP;
                    case "DINE_IN" -> Fulfillments.DINE_IN;
                    case Fulfillments.STORE_VERIFY -> Fulfillments.STORE_VERIFY;
                    default ->
                            channel
                                    ? Fulfillments.CHANNEL_DELIVERY
                                    : Fulfillments.MERCHANT_DELIVERY;
                };
        if (!expected.equals(f.sub().getFulfillment())) throw conflict();
        if ("PICKUP".equals(c.kind())
                && (c.verifyCode() == null
                        || !c.verifyCode().matches("[0-9]{6}")
                        || !c.verifyCode().equals(f.sub().getVerifyCode()))) throw conflict();
        // 服务由员工记完成，不强制顾客出码；出了码就得是这一单的
        if (service && c.verifyCode() != null && !c.verifyCode().equals(f.sub().getVerifyCode())) throw conflict();
        if ("DELIVERY_HANDOVER".equals(c.kind())
                && (c.recipientNo() == null
                        || c.recipientNo().isBlank()
                        || c.recipientNo().length() > 64
                        || c.recipientRef() == null
                        || c.recipientRef().isBlank()
                        || c.recipientRef().length() > 128)) throw bad();
        var seen = new HashSet<Long>();
        for (var target : c.lines()) {
            if (target == null || target.orderItemId() == null || !seen.add(target.orderItemId()))
                throw bad();
            var item =
                    f.items().stream()
                            .filter(i -> target.orderItemId().equals(i.getId()))
                            .findFirst()
                            .orElseThrow(IndustryFulfillmentServiceImpl::conflict);
            if (item.getSaleQuantity() == null
                    || item.getSourceComponentRef() == null
                    || !item.getSourceComponentRef().equals(target.sourceComponentRef())
                    || !Objects.equals(item.getQuantityUnit(), target.unit())) throw conflict();
            var qty = InventoryDemandPlanFacts.quantity(target.cumulativeQty(), true);
            // 先付的菜退的可能正是上过的那份，剩下的还要上：上限按买的份数，不按还欠的份数
            var most = prepaidGoods(f) ? item.getSaleQuantity() : effectiveQuantity(f, item);
            if (qty.compareTo(most) > 0
                    || qty.compareTo(fulfilled(f, item)) < 0) throw conflict();
        }
    }

    private BigDecimal effectiveQuantity(Facts f, OrdItem item) {
        // 先付的单没有改单减量，退掉的份数就是不用再做的；已经做完的份数不因退款倒退
        if (prepaid(f)) return ServiceLineRefunds.owed(item).max(fulfilled(f, item));
        var reduced =
                partials.physicalReduction(
                        f.source().getTenantNo(),
                        f.source().getEntityNo(),
                        f.sub().getStoreOrderNo(),
                        item.getId());
        var result = item.getSaleQuantity().subtract(reduced == null ? BigDecimal.ZERO : reduced);
        if (result.signum() < 0) throw conflict();
        return result;
    }

    private static boolean prepaid(Facts f) {
        return "PREPAY".equals(f.source().getOrderMode());
    }

    private static boolean prepaidGoods(Facts f) {
        return prepaid(f) && !Fulfillments.STORE_VERIFY.equals(f.sub().getFulfillment());
    }

    /** 退的是上过的那份时，单已经按「还欠的都上了」完成，同一行剩下的照样能记 */
    private static boolean servedAfterReturn(Facts f, IndustryFulfillmentPort.Fulfill c) {
        return prepaidGoods(f) && OrdSubOrder.COMPLETED.equals(f.sub().getStatus())
                && f.items().stream().anyMatch(i -> i.getRefundedQty() != null && i.getRefundedQty() > 0
                        && c.lines().stream().anyMatch(t -> i.getId().equals(t.orderItemId())));
    }

    private BigDecimal fulfilled(Facts f, OrdItem item) {
        if (partials == null) throw unsupported();
        var qty =
                partials.quantity(
                        f.source().getTenantNo(),
                        f.source().getEntityNo(),
                        f.sub().getStoreOrderNo(),
                        item.getId(),
                        item.getSourceComponentRef());
        return qty == null ? BigDecimal.ZERO : qty;
    }

    private List<InventoryDemandPlanPort.Target> exactTargets(
            Facts f, IndustryFulfillmentPort.Fulfill c, InventoryDemandPlanPort.Plan p) {
        var targets = new ArrayList<InventoryDemandPlanPort.Target>();
        for (var item : c.lines()) {
            var bs =
                    p.branches().stream()
                            .filter(
                                    b ->
                                            b.sourceComponentRef().equals(item.sourceComponentRef())
                                                    && b.fulfillmentRef()
                                                            .equals(f.sub().getStoreOrderNo())
                                                    && b.storeNo().equals(f.sub().getStoreNo()))
                            .toList();
            if (bs.isEmpty()) {
                container(f, c, item, p);
                continue;
            }
            if (bs.size() != 1) throw conflict();
            var b = bs.getFirst();
            if ("BUNDLE_MODIFIERS".equals(b.kind())) container(f, c, item, p);
            if (!b.unit().equals(item.unit())) throw conflict();
            for (var leaf : b.leaves()) {
                final BigDecimal qty;
                try {
                    qty =
                            leaf.quantity()
                                    .multiply(item.cumulativeQty())
                                    .divide(b.quantity(), 6, RoundingMode.UNNECESSARY);
                } catch (ArithmeticException impossiblePrecision) {
                    throw conflict();
                }
                if ("FINISHED_SKU".equals(InventoryDemandPlanFacts.sourceKind(b, leaf)))
                    targets.add(new InventoryDemandPlanPort.Target(leaf.leafRef(), qty));
            }
        }
        return targets;
    }

    private void container(
            Facts f,
            IndustryFulfillmentPort.Fulfill command,
            IndustryFulfillmentPort.ItemTarget target,
            InventoryDemandPlanPort.Plan plan) {
        var allocations =
                ai.neargo.shop.trade.policy.IndustryOrderAllocationPolicy.read(
                        json, f.source().getAllocationsJson());
        var parent =
                allocations.stream()
                        .filter(
                                a ->
                                        a.orderItemId() == target.orderItemId()
                                                && a.componentRef()
                                                        .equals(target.sourceComponentRef()))
                        .findFirst()
                        .orElseThrow(IndustryFulfillmentServiceImpl::conflict);
        var children =
                allocations.stream()
                        .filter(
                                a ->
                                        a.sourceLineNo().equals(parent.sourceLineNo())
                                                && !a.componentRef().equals(parent.componentRef())
                                                && plan.branches().stream()
                                                        .anyMatch(
                                                                b ->
                                                                        b.sourceComponentRef()
                                                                                .equals(
                                                                                        a
                                                                                                .componentRef())))
                        .toList();
        // 清单里既没有它、也没有它的下级：不记库存的菜，没有要核对的
        if (children.isEmpty() && plan.branches().stream()
                .noneMatch(b -> b.sourceComponentRef().equals(target.sourceComponentRef()))) return;
        if (children.isEmpty()
                || parent.saleQuantity() == null
                || parent.saleQuantity().signum() <= 0) throw conflict();
        for (var child : children) {
            var q =
                    command.lines().stream()
                            .filter(t -> t.orderItemId() == child.orderItemId())
                            .findFirst()
                            .orElseThrow(IndustryFulfillmentServiceImpl::conflict);
            if (q.cumulativeQty()
                            .multiply(parent.saleQuantity())
                            .compareTo(target.cumulativeQty().multiply(child.saleQuantity()))
                    < 0) throw conflict();
        }
    }

    private Receipt exactFinish(
            OrdIndustryFulfillment original, Reference ref, InventoryDemandPlanPort.Receipt proof) {
        return tx(
                () -> {
                    var f = facts(ref, true);
                    var row = byKey(ref, original.getOperationKey(), true);
                    if (terminal(row)) return exactProject(row, f);
                    var c =
                            json.readValue(
                                    row.getCommandSnapshot(),
                                    IndustryFulfillmentPort.Fulfill.class);
                    exactEligible(f, c, false);
                    var p = exactPlan(f);
                    if (!row.getSourceHash().equals(f.source().getSourceHash())) throw conflict();
                    if (!p.scope().equals(proof.scope())
                            || !p.planHash().equals(proof.planHash())
                            || proof.lifecycleVersion() != f.sub().getInventoryLifecycleVersion()
                            || !Set.of("ACCEPTED_UNPAID", "ALLOCATED").contains(proof.status())
                            || !row.getExpectedSubVersion().equals(f.sub().getVersion()))
                        throw conflict();
                    boolean retail =
                            "CHANNEL".equals(f.source().getOrderMode())
                                    && "RETAIL".equals(f.source().getSourceSystem());
                    if (retail && channelFulfillmentEvidence == null) throw unsupported();
                    var before = new HashMap<Long, BigDecimal>();
                    if (retail) {
                        for (var target : c.lines()) {
                            var originalItem =
                                    f.items().stream()
                                            .filter(
                                                    item ->
                                                            item.getId()
                                                                    .equals(target.orderItemId()))
                                            .findFirst()
                                            .orElseThrow(IndustryFulfillmentServiceImpl::conflict);
                            before.put(originalItem.getId(), fulfilled(f, originalItem));
                        }
                    }
                    for (var target : c.lines()) {
                        var branch =
                                p.branches().stream()
                                        .filter(
                                                b ->
                                                        b.sourceComponentRef()
                                                                .equals(
                                                                        target
                                                                                .sourceComponentRef()))
                                        .findFirst()
                                        .orElse(null);
                        if (branch == null) {
                            container(f, c, target, p);
                            partials.advance(
                                    ref.scope().tenantNo(),
                                    ref.scope().entityNo(),
                                    ref.subOrderNo(),
                                    target.orderItemId(),
                                    target.sourceComponentRef(),
                                    target.cumulativeQty(),
                                    target.unit(),
                                    c.planHash(),
                                    c.actorNo());
                            continue;
                        }
                        if ("BUNDLE_MODIFIERS".equals(branch.kind())) container(f, c, target, p);
                        for (var leaf : branch.leaves()) {
                            var got =
                                    proof.lines().stream()
                                            .filter(l -> l.leafRef().equals(leaf.leafRef()))
                                            .findFirst()
                                            .orElseThrow(IndustryFulfillmentServiceImpl::conflict);
                            if (!got.kind()
                                            .equals(
                                                    InventoryDemandPlanFacts.sourceKind(
                                                            branch, leaf))
                                    || !got.unit().equals(leaf.unit())
                                    || !got.definitionHash().equals(leaf.definitionHash())
                                    || got.issuedQty()
                                                    .multiply(branch.quantity())
                                                    .compareTo(
                                                            leaf.quantity()
                                                                    .multiply(
                                                                            target.cumulativeQty()))
                                            < 0) throw conflict();
                        }
                        partials.advance(
                                ref.scope().tenantNo(),
                                ref.scope().entityNo(),
                                ref.subOrderNo(),
                                target.orderItemId(),
                                target.sourceComponentRef(),
                                target.cumulativeQty(),
                                target.unit(),
                                c.planHash(),
                                c.actorNo());
                    }
                    boolean complete = complete(f);
                    // Seal the validated receipt and line progress in this transaction before
                    // authorizing a channel status transition. The intermediate state is never
                    // committed: the terminal journal update below succeeds or everything rolls back.
                    if (complete && "CHANNEL".equals(f.source().getOrderMode())
                            && (!"DELIVERY_HANDOVER".equals(c.kind())
                                    || OrdSubOrder.WAIT_FULFILL.equals(f.sub().getStatus()))) {
                        row.setInventoryReceiptJson(json.writeValueAsString(proof));
                        row.setStatus(OrdIndustryFulfillment.PROOF_VALIDATED);
                        row.setUpdatedAt(LocalDateTime.now());
                        if (journal.updateById(row) != 1) throw conflict();
                    }
                    if (OrdSubOrder.COMPLETED.equals(f.sub().getStatus())) {
                        advanceVersion(f.sub());
                        row.setStatus("VERIFIED");
                    } else if (complete && !"DELIVERY_HANDOVER".equals(c.kind())) {
                        if ("CHANNEL".equals(f.source().getOrderMode())) {
                            writer.channelFulfillment(f.sub(), row.getFulfillmentNo(), c.kind(),
                                    c.actorNo(), "行业原行交付完成", buyerConfirm(f.sub()));
                        } else {
                            writer.order(
                                    f.sub(), OrderEvent.VERIFIED, Actor.MERCHANT, c.actorNo(),
                                    "行业原行交付完成", OrderContext.authorizedOnly()
                                            .withRequireBuyerConfirm(buyerConfirm(f.sub())));
                        }
                        SubOrderCompletion.publishIfCompleted(events, f.sub());
                        row.setStatus(verifiedStatus(f.sub()));
                    } else {
                        if (complete
                                && "DELIVERY_HANDOVER".equals(c.kind())
                                && OrdSubOrder.WAIT_FULFILL.equals(f.sub().getStatus())) {
                            if ("CHANNEL".equals(f.source().getOrderMode())) {
                                writer.channelFulfillment(f.sub(), row.getFulfillmentNo(), c.kind(),
                                        c.actorNo(), "骑手已领取", false);
                            } else {
                                writer.order(
                                        f.sub(), OrderEvent.SHIP_BY_MERCHANT, Actor.MERCHANT,
                                        c.actorNo(), "骑手已领取", OrderContext.authorizedOnly());
                            }
                        } else {
                            advanceVersion(f.sub());
                        }
                        row.setStatus(complete ? OrdIndustryFulfillment.HANDOVER_COMPLETE : "PARTIAL");
                    }
                    row.setInventoryReceiptJson(json.writeValueAsString(proof));
                    row.setUpdatedAt(LocalDateTime.now());
                    if (journal.updateById(row) != 1) throw conflict();
                    if (retail)
                        channelFulfillmentEvidence
                                .seal(row, c, proof, before)
                                .ifPresent(events::publish);
                    return exactProject(row, f);
                });
    }

    /** 没有需求计划的单（到店服务、不记库存、整件占用）：记每行累计交了几份，全部交完才推订单状态；返回履约记录的状态 */
    private String unplanned(Facts f, IndustryFulfillmentPort.Fulfill c) {
        // 进度行必须有计划哈希；没有计划的用同样不可变的来源快照哈希占位
        for (var target : c.lines())
            partials.advance(f.source().getTenantNo(), f.source().getEntityNo(), f.sub().getStoreOrderNo(),
                    target.orderItemId(), target.sourceComponentRef(), target.cumulativeQty(), target.unit(),
                    f.source().getSourceHash(), c.actorNo());
        if (OrdSubOrder.COMPLETED.equals(f.sub().getStatus())) {
            advanceVersion(f.sub());
            return "VERIFIED";
        }
        if (!complete(f)) {
            advanceVersion(f.sub());
            return "PARTIAL";
        }
        if ("DELIVERY_HANDOVER".equals(c.kind())) {
            if (OrdSubOrder.WAIT_FULFILL.equals(f.sub().getStatus()))
                writer.order(f.sub(), OrderEvent.SHIP_BY_MERCHANT, Actor.MERCHANT, c.actorNo(), "骑手已领取",
                        OrderContext.authorizedOnly());
            else advanceVersion(f.sub());
            return OrdIndustryFulfillment.HANDOVER_COMPLETE;
        }
        writer.order(f.sub(), OrderEvent.VERIFIED, Actor.MERCHANT, c.actorNo(),
                Fulfillments.STORE_VERIFY.equals(c.kind()) ? "到店服务完成" : "行业原行交付完成",
                OrderContext.authorizedOnly().withRequireBuyerConfirm(buyerConfirm(f.sub())));
        SubOrderCompletion.publishIfCompleted(events, f.sub());
        return verifiedStatus(f.sub());
    }

    private boolean complete(Facts f) {
        return f.items().stream()
                .allMatch(i -> i.getSaleQuantity() != null
                        && fulfilled(f, i).compareTo(effectiveQuantity(f, i)) == 0);
    }

    /** 只记了部分进度、订单状态没变时也推进版本号，让拿着旧版本的并发请求失败 */
    private void advanceVersion(OrdSubOrder sub) {
        if (subs.update(
                        null,
                        Wrappers.<OrdSubOrder>lambdaUpdate()
                                .eq(OrdSubOrder::getId, sub.getId())
                                .eq(OrdSubOrder::getVersion, sub.getVersion())
                                .set(OrdSubOrder::getVersion, sub.getVersion() + 1))
                != 1) throw conflict();
        sub.setVersion(sub.getVersion() + 1);
    }

    private static String verifiedStatus(OrdSubOrder sub) {
        return buyerConfirm(sub) && !OrdSubOrder.COMPLETED.equals(sub.getStatus())
                ? OrdIndustryFulfillment.BUYER_CONFIRM_PENDING
                : "VERIFIED";
    }

    private List<IndustryFulfillmentPort.FulfilledLine> progress(Facts f) {
        return f.items().stream()
                .map(i -> new IndustryFulfillmentPort.FulfilledLine(
                        i.getId(), i.getSourceComponentRef(), fulfilled(f, i), i.getQuantityUnit()))
                .toList();
    }

    private Receipt exactProject(OrdIndustryFulfillment row, Facts f) {
        return new Receipt(
                row.getFulfillmentNo(),
                reference(row),
                row.getStatus(),
                f.sub().getStatus(),
                buyerConfirm(f.sub()),
                !terminal(row),
                f.source().getDemandPlanNo(),
                row.getInventoryReceiptJson() == null ? null : "PLAN_CONFIRMED",
                f.sub().getInventoryLifecycleVersion(),
                f.sub().getVersion(),
                progress(f));
    }

    @Override
    public Receipt verifyPickup(VerifyPickup command, String key) {
        outside();
        if (command == null
                || command.expectedVersion() < 0
                || command.expectedVersion() == Long.MAX_VALUE
                || command.verifyCode() == null
                || !command.verifyCode().matches("[0-9]{6}")) throw bad();
        authorize(command.reference(), command.actorNo(), key);
        var ref = command.reference();
        var exactFacts = sql(() -> facts(ref, false));
        if (exactFacts.source().getDemandPlanHash() != null) {
            var full =
                    exactFacts.items().stream()
                            .map(
                                    i ->
                                            new IndustryFulfillmentPort.ItemTarget(
                                                    i.getId(),
                                                    i.getSourceComponentRef(),
                                                    i.getSaleQuantity(),
                                                    i.getQuantityUnit()))
                            .toList();
            return fulfill(
                    new IndustryFulfillmentPort.Fulfill(
                            ref,
                            command.actorNo(),
                            command.expectedVersion(),
                            "PICKUP",
                            key,
                            exactFacts.source().getDemandPlanHash(),
                            command.verifyCode(),
                            null,
                            null,
                            full),
                    key);
        }
        String operation = operation(ref, key);
        String request =
                PricingSnapshotHash.of(
                        List.of(
                                "INDUSTRY_PICKUP_V1",
                                ref,
                                command.actorNo(),
                                command.expectedVersion(),
                                codeHash(command.verifyCode())));
        OrdIndustryFulfillment prepared;
        try {
            prepared =
                    tx(
                            () -> {
                                var facts = facts(ref, true);
                                var prior = byKey(ref, operation, true);
                                if (prior != null) {
                                    same(prior, ref, command.actorNo(), request);
                                    return prior;
                                }
                                eligible(facts, false);
                                // Legacy pickup is whole-order only; its old unique index
                                // rejected every second operation, including buyer confirmation.
                                // Preserve that behavior under the original order/sub-order lock.
                                if (!journal.selectList(
                                                Wrappers.<OrdIndustryFulfillment>lambdaQuery()
                                                        .eq(OrdIndustryFulfillment::getTenantNo,
                                                                ref.scope().tenantNo())
                                                        .eq(OrdIndustryFulfillment::getSubOrderNo,
                                                                ref.subOrderNo()))
                                        .isEmpty()) throw conflict();
                                if (!command.verifyCode().equals(facts.sub().getVerifyCode())
                                        || command.expectedVersion() != facts.sub().getVersion())
                                    throw conflict();
                                var row = new OrdIndustryFulfillment();
                                stamp(row, command.actorNo());
                                row.setFulfillmentNo(BizKey.next("IFUL"));
                                row.setEntityNo(ref.scope().entityNo());
                                row.setStoreNo(ref.scope().storeNo());
                                row.setOrderNo(ref.orderNo());
                                row.setSubOrderNo(ref.subOrderNo());
                                row.setSourceSystem(ref.source().sourceSystem());
                                row.setSourceType(ref.source().sourceType());
                                row.setSourceNo(ref.source().sourceNo());
                                row.setSourceVersion(ref.source().sourceVersion());
                                row.setSourceHash(facts.source().getSourceHash());
                                row.setActorNo(command.actorNo());
                                row.setOperationKey(operation);
                                row.setRequestHash(request);
                                row.setVerifyCodeHash(codeHash(command.verifyCode()));
                                row.setExpectedSubVersion(command.expectedVersion());
                                row.setStatus("PREPARED");
                                journal.insert(row);
                                return row;
                            });
        } catch (DuplicateKeyException concurrent) {
            prepared = sql(() -> byKey(ref, operation, false));
            if (prepared == null) throw conflict();
            same(prepared, ref, command.actorNo(), request);
        }
        if (terminal(prepared)) return project(prepared, sql(() -> facts(ref, false)));
        try {
            var before = sql(() -> facts(ref, false));
            eligible(before, false);
            original(prepared, before);
            if (!prepared.getExpectedSubVersion().equals(before.sub().getVersion()))
                throw conflict();
            if (holdsNothing(before)) return finish(prepared, ref, null);
            var scope = inventoryScope(ref);
            var known = provider().query(scope);
            inventoryProof(before, known, false);
            // An uncertain earlier issue is queried first; an already issued original child is not
            // reissued.
            Snapshot issued = issued(known) ? known : provider().issue(scope, ref.subOrderNo());
            inventoryProof(before, issued, true);
            return finish(prepared, ref, issued);
        } catch (RuntimeException uncertain) {
            markUnknown(prepared, "PICKUP_RECONCILIATION_REQUIRED");
            if (uncertain instanceof BizException rejected) throw rejected;
            return project(sql(() -> byKey(ref, operation, false)), sql(() -> facts(ref, false)));
        }
    }

    @Override
    public Receipt query(Reference ref, String actor, String key) {
        outside();
        authorize(ref, actor, key);
        var facts = sql(() -> facts(ref, false));
        var row = sql(() -> byKey(ref, operation(ref, key), false));
        if (row == null) {
            boolean planned = facts.source().getDemandPlanHash() != null;
            if (planned || !Fulfillments.STORE_PICKUP.equals(facts.sub().getFulfillment())) {
                return new Receipt(
                        null,
                        ref,
                        "NOT_STARTED",
                        facts.sub().getStatus(),
                        buyerConfirm(facts.sub()),
                        true,
                        planned ? exactPlan(facts).planNo() : null,
                        null,
                        facts.sub().getInventoryLifecycleVersion(),
                        facts.sub().getVersion(),
                        progress(facts));
            }
            eligible(facts, false);
            return new Receipt(
                    null,
                    ref,
                    facts.sub().getVerifyCode() == null ? "NOT_READY_CODE" : "NOT_STARTED",
                    facts.sub().getStatus(),
                    buyerConfirm(facts.sub()),
                    true,
                    null,
                    null,
                    facts.sub().getInventoryLifecycleVersion(),
                    facts.sub().getVersion());
        }
        sameReference(row, ref);
        if (!actor.equals(row.getActorNo())) throw forbidden();
        if (row.getCommandSnapshot() != null) {
            if (terminal(row)) return exactProject(row, facts);
            try {
                return executeExact(
                        row,
                        ref,
                        json.readValue(
                                row.getCommandSnapshot(), IndustryFulfillmentPort.Fulfill.class));
            } catch (RuntimeException uncertain) {
                markUnknown(row, "PARTIAL_FULFILLMENT_QUERY_UNCERTAIN");
                return exactProject(
                        sql(() -> byKey(ref, operation(ref, key), false)),
                        sql(() -> facts(ref, false)));
            }
        }
        if (terminal(row)) return project(row, facts);
        try {
            original(row, facts);
            if (holdsNothing(facts)) return finish(row, ref, null);
            var known = provider().query(inventoryScope(ref));
            inventoryProof(facts, known, false);
            if (issued(known)) return finish(row, ref, known);
        } catch (RuntimeException uncertain) {
            markUnknown(row, "PICKUP_QUERY_UNCERTAIN");
        }
        return project(
                sql(() -> byKey(ref, operation(ref, key), false)), sql(() -> facts(ref, false)));
    }

    private Receipt finish(OrdIndustryFulfillment original, Reference ref, Snapshot proof) {
        return tx(
                () -> {
                    var facts = facts(ref, true);
                    var row = byKey(ref, original.getOperationKey(), true);
                    if (row == null) throw conflict();
                    if (terminal(row)) return project(row, facts);
                    eligible(facts, true);
                    original(row, facts);
                    if (!holdsNothing(facts)) inventoryProof(facts, proof, true);
                    if (!OrdSubOrder.COMPLETED.equals(facts.sub().getStatus())) {
                        if (!row.getExpectedSubVersion().equals(facts.sub().getVersion()))
                            throw conflict();
                        writer.order(
                                facts.sub(),
                                OrderEvent.VERIFIED,
                                Actor.MERCHANT,
                                row.getActorNo(),
                                "门店自提核销",
                                OrderContext.authorizedOnly()
                                        .withRequireBuyerConfirm(buyerConfirm(facts.sub())));
                        SubOrderCompletion.publishIfCompleted(events, facts.sub());
                    }
                    if (proof != null) row.setInventoryReceiptJson(json.writeValueAsString(proof));
                    row.setStatus(verifiedStatus(facts.sub()));
                    row.setUpdatedAt(LocalDateTime.now());
                    if (journal.updateById(row) != 1) throw conflict();
                    return project(row, facts);
                });
    }

    private Facts facts(Reference ref, boolean lock) {
        var scope = ref.scope();
        var source =
                sources.selectOne(
                        Wrappers.<OrdIndustryOrderSource>lambdaQuery()
                                .eq(OrdIndustryOrderSource::getTenantNo, scope.tenantNo())
                                .eq(OrdIndustryOrderSource::getEntityNo, scope.entityNo())
                                .eq(OrdIndustryOrderSource::getStoreNo, scope.storeNo())
                                .eq(OrdIndustryOrderSource::getOrderNo, ref.orderNo())
                                .eq(OrdIndustryOrderSource::getSubOrderNo, ref.subOrderNo()));
        if (source == null) throw missing();
        if (!scope.tenantNo().equals(source.getTenantNo())
                || !scope.entityNo().equals(source.getEntityNo())
                || !scope.storeNo().equals(source.getStoreNo())
                || !ref.orderNo().equals(source.getOrderNo())
                || !ref.subOrderNo().equals(source.getSubOrderNo())) throw forbidden();
        if (!ref.source().sourceSystem().equals(source.getSourceSystem())
                || !ref.source().sourceType().equals(source.getSourceType())
                || !ref.source().sourceNo().equals(source.getSourceNo())
                || ref.source().sourceVersion() != source.getSourceVersion()) throw forbidden();
        var order =
                orders.selectOne(
                        Wrappers.<OrdOrder>lambdaQuery()
                                .eq(OrdOrder::getTenantNo, scope.tenantNo())
                                .eq(OrdOrder::getPayGroupNo, ref.orderNo())
                                .last(lock ? "FOR UPDATE" : ""));
        var sub =
                subs.selectOne(
                        Wrappers.<OrdSubOrder>lambdaQuery()
                                .eq(OrdSubOrder::getTenantNo, scope.tenantNo())
                                .eq(OrdSubOrder::getEntityNo, scope.entityNo())
                                .eq(OrdSubOrder::getStoreNo, scope.storeNo())
                                .eq(OrdSubOrder::getPayGroupNo, ref.orderNo())
                                .eq(OrdSubOrder::getStoreOrderNo, ref.subOrderNo())
                                .last(lock ? "FOR UPDATE" : ""));
        if (order == null
                || sub == null
                || !ref.orderNo().equals(order.getPayGroupNo())
                || !ref.orderNo().equals(sub.getPayGroupNo())
                || !ref.subOrderNo().equals(sub.getStoreOrderNo())
                || !scope.entityNo().equals(sub.getEntityNo())
                || !scope.storeNo().equals(sub.getStoreNo())) throw missing();
        if ("CHANNEL".equals(source.getOrderMode())) {
            if (channelImports == null
                    || !"CHANNEL".equals(order.getCustomerKind())
                    || !"CHANNEL".equals(sub.getCustomerKind())
                    || !"CHANNEL".equals(order.getAdmissionKind())
                    || !"CHANNEL".equals(sub.getAdmissionKind())
                    || order.getUserNo() != null || sub.getUserNo() != null
                    || order.getGuestNo() != null || sub.getGuestNo() != null
                    || order.getIdentityRevision() != null || sub.getIdentityRevision() != null
                    || !Objects.equals(source.getBuyerNo(), "")
                    || !Objects.equals(source.getSourceSystem(), order.getCaller())
                    || !Objects.equals(source.getSourceSystem(), sub.getCaller())
                    || !Objects.equals(scope.entityNo(), order.getEntityNo())
                    || !Objects.equals(scope.storeNo(), order.getStoreNo())
                    || order.getOperationNo() == null) throw missing();
            var admission = channelImports.selectOne(
                    Wrappers.<OrdChannelImport>lambdaQuery()
                            .eq(OrdChannelImport::getTenantNo, scope.tenantNo())
                            .eq(OrdChannelImport::getEntityNo, scope.entityNo())
                            .eq(OrdChannelImport::getStoreNo, scope.storeNo())
                            .eq(OrdChannelImport::getAdmissionNo, order.getOperationNo())
                            .eq(OrdChannelImport::getOrderNo, ref.orderNo())
                            .eq(OrdChannelImport::getSubOrderNo, ref.subOrderNo())
                            .eq(OrdChannelImport::getSourceSystem, source.getSourceSystem())
                            .eq(OrdChannelImport::getSourceNo, source.getSourceNo())
                            .eq(OrdChannelImport::getSourceVersion, source.getSourceVersion())
                            .eq(OrdChannelImport::getStatus, "ACCEPTED"));
            if (admission == null || admission.getAcceptanceReceiptRef() == null) throw missing();
        } else if (!Objects.equals(source.getBuyerNo(), order.getUserNo())
                || !Objects.equals(source.getBuyerNo(), sub.getUserNo())) throw missing();
        var all =
                items.selectList(
                        Wrappers.<OrdItem>lambdaQuery()
                                .eq(OrdItem::getTenantNo, scope.tenantNo())
                                .eq(OrdItem::getPayGroupNo, ref.orderNo())
                                .eq(OrdItem::getStoreOrderNo, ref.subOrderNo()));
        var intent =
                intents.selectOne(
                        Wrappers.<OrdCreateIntent>lambdaQuery()
                                .eq(OrdCreateIntent::getTenantNo, scope.tenantNo())
                                .eq(OrdCreateIntent::getPayNo, ref.orderNo()));
        return new Facts(
                source, order, sub, all, intent, locks.openAfterSaleNo(ref.subOrderNo()) != null);
    }

    private void eligible(Facts facts, boolean allowCompleted) {
        var source = facts.source();
        var sub = facts.sub();
        if (!Fulfillments.STORE_PICKUP.equals(sub.getFulfillment())
                || sub.getInventoryLifecycleVersion() == null
                || !Set.of(2, 3).contains(sub.getInventoryLifecycleVersion())
                || facts.intent() == null
                || !facts.order().getPayGroupNo().equals(facts.intent().getPayNo())
                || !facts.source().getBuyerNo().equals(facts.intent().getUserNo())
                || !OrdCreateIntent.COMMITTED.equals(facts.intent().getStatus())
                || !"INDUSTRY_INVENTORY_V2".equals(facts.intent().getStockAuthority()))
            throw unsupported();
        if (facts.openAfterSale() || facts.items().isEmpty()) throw conflict();
        if (!Set.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING).contains(sub.getStatus())
                && !(allowCompleted && OrdSubOrder.COMPLETED.equals(sub.getStatus())))
            throw conflict();
        if (sub.getInventoryLifecycleVersion() == 2) {
            if (!"PREPAY".equals(source.getOrderMode())
                    || !Set.of("BOUND", "ACCEPTED").contains(source.getStatus())
                    || !OrdOrder.PAID.equals(facts.order().getStatus())
                    || facts.order().getPaidAt() == null) throw conflict();
        } else if (!"POSTPAY".equals(source.getOrderMode())
                || !"ACCEPTED".equals(source.getStatus())
                || !(OrdOrder.WAIT_PAY.equals(facts.order().getStatus())
                        || OrdOrder.PAID.equals(facts.order().getStatus()))) {
            throw conflict();
        }
        for (var item : facts.items())
            if (item.getRefundedQty() != null && item.getRefundedQty() > 0) throw conflict();
    }

    private void original(OrdIndustryFulfillment row, Facts facts) {
        if (!row.getSourceHash().equals(facts.source().getSourceHash())
                || !row.getVerifyCodeHash().equals(codeHash(facts.sub().getVerifyCode())))
            throw conflict();
    }

    private void inventoryProof(Facts facts, Snapshot proof, boolean requireIssued) {
        var scope =
                new InventoryReservationPort.Scope(
                        facts.source().getTenantNo(),
                        facts.source().getEntityNo(),
                        facts.source().getOrderNo());
        if (proof == null
                || !scope.equals(proof.scope())
                || proof.reservationId() == null
                || proof.lifecycleVersion() != facts.sub().getInventoryLifecycleVersion())
            throw conflict();
        if (proof.lifecycleVersion() == 2
                && (!proof.paymentAcknowledged()
                        || !Set.of(State.ALLOCATED, State.COMMITTED).contains(proof.state())))
            throw conflict();
        if (proof.lifecycleVersion() == 3) {
            boolean paid =
                    OrdOrder.PAID.equals(facts.order().getStatus())
                            && facts.order().getPaidAt() != null;
            if (proof.paymentAcknowledged() != paid
                    || !(paid
                                    ? Set.of(State.ALLOCATED, State.COMMITTED)
                                    : Set.of(State.ACCEPTED_UNPAID, State.ISSUED_UNPAID))
                            .contains(proof.state())) throw conflict();
        }
        if (requireIssued && !issued(proof)) throw conflict();
        var sold = new HashMap<String, Integer>();
        for (var item : facts.items()) {
            if (item.getQty() == null || item.getQty() <= 0 || item.getSkuNo() == null)
                throw conflict();
            sold.merge(item.getSkuNo(), item.getQty(), Math::addExact);
        }
        var actual = new HashMap<String, Integer>();
        for (var line : proof.originalLines()) {
            if (!facts.sub().getStoreOrderNo().equals(line.fulfillmentRef())) throw conflict();
            actual.merge(line.skuNo(), line.qty(), Math::addExact);
        }
        var original = IndustryStockHolds.pieces(json, facts.intent());
        var retained = new HashMap<String, Integer>();
        for (var line : original) {
            if (!facts.sub().getStoreNo().equals(line.storeNo())
                    || !facts.sub().getStoreOrderNo().equals(line.fulfillmentRef())
                    || line.lifecycleVersion() != proof.lifecycleVersion()) throw conflict();
            retained.merge(line.skuNo(), line.qty(), Math::addExact);
        }
        // 占的正是下单时冻结的那几件；卖出的里面多出来的不记库存
        if (!retained.equals(actual) || !sold.entrySet().containsAll(retained.entrySet())) throw conflict();
    }

    private boolean holdsNothing(Facts facts) {
        return IndustryStockHolds.nothing(json, facts.source(), facts.intent());
    }

    private Receipt project(OrdIndustryFulfillment row, Facts facts) {
        Snapshot snapshot =
                row.getInventoryReceiptJson() == null
                        ? null
                        : json.readValue(row.getInventoryReceiptJson(), Snapshot.class);
        String status = row.getStatus();
        if (OrdIndustryFulfillment.BUYER_CONFIRM_PENDING.equals(status)
                && OrdSubOrder.COMPLETED.equals(facts.sub().getStatus())) status = "VERIFIED";
        return new Receipt(
                row.getFulfillmentNo(),
                reference(row),
                status,
                facts.sub().getStatus(),
                buyerConfirm(facts.sub()),
                !terminal(row),
                snapshot == null ? null : snapshot.reservationId(),
                snapshot == null ? null : snapshot.state().name(),
                facts.sub().getInventoryLifecycleVersion(),
                facts.sub().getVersion());
    }

    private OrdIndustryFulfillment byKey(Reference ref, String operation, boolean lock) {
        return journal.selectOne(
                Wrappers.<OrdIndustryFulfillment>lambdaQuery()
                        .eq(OrdIndustryFulfillment::getTenantNo, ref.scope().tenantNo())
                        .eq(OrdIndustryFulfillment::getEntityNo, ref.scope().entityNo())
                        .eq(OrdIndustryFulfillment::getStoreNo, ref.scope().storeNo())
                        .eq(OrdIndustryFulfillment::getOperationKey, operation)
                        .last(lock ? "FOR UPDATE" : ""));
    }

    private void markUnknown(OrdIndustryFulfillment row, String code) {
        tx(
                () -> {
                    var current = byKey(reference(row), row.getOperationKey(), true);
                    if (current != null && !terminal(current)) {
                        current.setStatus("UNKNOWN");
                        current.setErrorCode(code);
                        current.setUpdatedAt(LocalDateTime.now());
                        if (journal.updateById(current) != 1) throw conflict();
                    }
                    return null;
                });
    }

    private void authorize(Reference ref, String actor, String key) {
        if (ref == null
                || ref.scope() == null
                || ref.source() == null
                || !"MAIN".equals(ref.scope().tenantNo())
                || !industries.admits(IndustrySourceRegistry.Use.FULFILLMENT, ref.source())
                || ref.source().scopeNo() != null
                || key == null
                || key.isBlank()
                || key.length() > 128) throw bad();
        try {
            PricingSourceFacts.key(actor);
            PricingSourceFacts.key(ref.orderNo());
            PricingSourceFacts.key(ref.subOrderNo());
            PricingSourceFacts.key(ref.scope().entityNo());
            PricingSourceFacts.key(ref.scope().storeNo());
        } catch (IllegalArgumentException malformed) {
            throw bad();
        }
        if (!owners.entityActive("MAIN", ref.scope().entityNo())
                || !owners.storesOwned(
                        "MAIN", ref.scope().entityNo(), Set.of(ref.scope().storeNo())))
            throw forbidden();
    }

    private InventoryReservationPort provider() {
        var providers = inventory.orderedStream().limit(2).toList();
        if (providers.size() != 1) throw unsupported();
        return providers.getFirst();
    }

    private <T> T tx(Supplier<T> action) {
        return sql(() -> write.execute(tx -> action.get()));
    }

    private static <T> T sql(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }

    private static void same(
            OrdIndustryFulfillment row, Reference ref, String actor, String request) {
        sameReference(row, ref);
        if (!actor.equals(row.getActorNo()) || !request.equals(row.getRequestHash()))
            throw conflict();
    }

    private static void sameReference(OrdIndustryFulfillment row, Reference ref) {
        if (!reference(row).equals(ref)) throw conflict();
    }

    private static Reference reference(OrdIndustryFulfillment row) {
        return new Reference(
                new Scope(row.getTenantNo(), row.getEntityNo(), row.getStoreNo()),
                new PricingSourceRef(
                        row.getSourceSystem(),
                        row.getSourceType(),
                        row.getSourceNo(),
                        row.getSourceVersion(),
                        null,
                        null),
                row.getOrderNo(),
                row.getSubOrderNo());
    }

    private static InventoryReservationPort.Scope inventoryScope(Reference ref) {
        return new InventoryReservationPort.Scope(
                ref.scope().tenantNo(), ref.scope().entityNo(), ref.orderNo());
    }

    private static String operation(Reference ref, String key) {
        return PricingSnapshotHash.of(List.of("INDUSTRY_FULFILLMENT_KEY_V1", ref.scope(), key));
    }

    private static String codeHash(String code) {
        if (code == null) throw conflict();
        return PricingSnapshotHash.of(List.of("PICKUP_CODE_V1", code));
    }

    private static boolean issued(Snapshot proof) {
        return proof != null
                && (proof.state() == State.COMMITTED || proof.state() == State.ISSUED_UNPAID);
    }

    private static boolean terminal(OrdIndustryFulfillment row) {
        return Set.of("VERIFIED", OrdIndustryFulfillment.BUYER_CONFIRM_PENDING, "PARTIAL", OrdIndustryFulfillment.HANDOVER_COMPLETE)
                .contains(row.getStatus());
    }

    private static boolean buyerConfirm(OrdSubOrder sub) {
        return Integer.valueOf(1).equals(sub.getRequireBuyerConfirm());
    }

    private static void stamp(OrdIndustryFulfillment row, String actor) {
        row.setTenantNo("MAIN");
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(LocalDateTime.now());
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Original pickup workflow must run outside a platform transaction");
        }
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException missing() {
        return BizException.of(ErrorCode.NOT_FOUND);
    }

    private static BizException forbidden() {
        return BizException.of(ErrorCode.FORBIDDEN);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static BizException unsupported() {
        return BizException.of(ErrorCode.PAY_MODE_NOT_SUPPORTED);
    }
}
