package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.PayScenes;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.numbering.DocumentSource;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.marketing.AttributionPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.InvManagedPort;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustryChannelOrderPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.IndustryOrderCompositionFacts;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Allocation;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Mode;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Result;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingFeeRulePort;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Delivery;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Kind;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Party;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Snapshot;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.AdmissionPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.spi.user.UserScopeFactsPort;
import ai.neargo.shop.trade.delivery.SellableKinds;
import ai.neargo.shop.trade.delivery.SellableKinds.Route;
import ai.neargo.shop.trade.dto.PricingPreparation.Prepared;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Benefits;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Context;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.order.transition.impl.StatusLogStore;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.service.CloseRuleService;
import ai.neargo.shop.trade.service.IndustryChannelOrderService;
import ai.neargo.shop.trade.service.IndustryOrderAmendmentService;
import ai.neargo.shop.trade.service.IndustryOrderService;
import ai.neargo.shop.trade.service.PricingCheckoutService;
import ai.neargo.shop.trade.service.PricingPreparationService;
import ai.neargo.shop.trade.service.PriceQuoteService;
import ai.neargo.shop.trade.service.PricingSourceService;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.stock.IndustryStockHolds;
import ai.neargo.shop.trade.support.DerivedNumbers;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import ai.neargo.shop.trade.order.projection.StoreOrderProjection;

/**
 * Frozen industry quote placement into the original order tables. Source/stock calls never run
 * under order locks.
 */
@Service
public class IndustryOrderServiceImpl implements IndustryOrderService {

    /** 订单改造 D2：建单后刷新门店订单的投影列（测试里手工构造时可以没有） */
    private StoreOrderProjection projection;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProjection(StoreOrderProjection projection) {
        this.projection = projection;
    }
    private TradeStatusWriter statusWriter;

    /** 门店订单状态只经状态机改 */
    @Autowired
    public void setStatusWriter(TradeStatusWriter statusWriter) {
        this.statusWriter = statusWriter;
    }

    private StoreOwnershipWritePort ownershipWrites;
    @Autowired
    public void setOwnershipWrites(StoreOwnershipWritePort ownershipWrites) { this.ownershipWrites=ownershipWrites; }

    /** 临时停售与限量（TDD-限量与临时停售 §2.4）；手工构造的测试里没有 */
    private SaleRestrictionPort saleRestrictions;

    @Autowired
    public void setSaleRestrictions(SaleRestrictionPort saleRestrictions) {
        this.saleRestrictions = saleRestrictions;
    }

    /** 报价带的活动与券在建单时占住 */
    private PrepaidOrderBenefits benefits;

    @Autowired
    public void setBenefits(PrepaidOrderBenefits benefits) {
        this.benefits = benefits;
    }

    /** 先付单的开票资料取商品课税别与门店默认（{@link LineInvoiceFacts}）；手工构造的测试里没有 */
    private GoodsPricingPolicyPort goodsPolicies;
    private ObjectProvider<InvoicePort> invoices;

    @Autowired(required = false)
    public void setInvoiceFacts(GoodsPricingPolicyPort goodsPolicies, ObjectProvider<InvoicePort> invoices) {
        this.goodsPolicies = goodsPolicies;
        this.invoices = invoices;
    }

    private ai.neargo.shop.trade.stock.IndustryStockOwnerRouter stockOwners;
    @Autowired(required=false)
    public void stockOwnerRouter(ai.neargo.shop.trade.stock.IndustryStockOwnerRouter router){this.stockOwners=router;}
    private static final String AUTHORITY = "INDUSTRY_INVENTORY_V2";
    private ObjectProvider<InventoryDemandPlanPort> demandProviders;
    private IndustryChannelOrderService channelOrders;

    /** CHANNEL reads use their own source quote and receipt, never ordinary checkout amendments. */
    @Autowired(required = false)
    public void channelOrderProjection(IndustryChannelOrderService service) {
        this.channelOrders = service;
    }

    private ObjectProvider<PricingFeeRulePort> feeProviders;
    private ObjectProvider<OrderService> unpaidCloser;

    /** 先付未付取消走零售关单同一段（M9 步骤 7b）；延迟取，避免与订单服务互相注入 */
    @Autowired
    public void unpaidCloser(ObjectProvider<OrderService> orders) {
        this.unpaidCloser = orders;
    }

    private IndustryOrderAmendmentMapper amendmentRows;
    private IndustryOrderAmendmentService amendments;

    @Autowired(required = false)
    public void amendmentSourceProjection(IndustryOrderAmendmentService service) {
        this.amendments = service;
    }

    @Autowired(required = false)
    public void amendmentProjection(IndustryOrderAmendmentMapper mapper) {
        this.amendmentRows = mapper;
    }

    @Autowired
    public void pricingFeeProviders(ObjectProvider<PricingFeeRulePort> providers) {
        this.feeProviders = providers;
    }

    @Autowired
    public void demandPlanProviders(ObjectProvider<InventoryDemandPlanPort> providers) {
        this.demandProviders = providers;
    }

    private final CreateIntentMapper intents;
    private final IndustryOrderSourceMapper bindings;
    private final PaymentMapper payments;
    private final StoreOrderMapper subOrders;
    private final OrderItemMapper items;
    private final OrderStatusLogMapper statusLogs;
    private final PricingPreparationService preparations;
    private final PricingCheckoutService checkout;
    private final PriceQuoteService quotes;
    private final PricingSourceService sources;
    private final OutboxEventBus events;
    private final ObjectProvider<InventoryReservationPort> inventoryProviders;
    private final DocumentNumberCoordinator numbers;
    private final GoodsQueryPort goods;
    private final MerchantScopeFactsPort ownerScopes;
    private final StoreDirectoryPort stores;
    private final MerchantQueryPort merchants;
    private final UserScopeFactsPort users;
    private final UserQueryPort userDetails;
    private final AdmissionPort admission;
    private final AttributionPort attribution;
    private final PurchaseLimitGuard purchaseLimits;
    private final CloseRuleService closeRules;
    private final PlatformTransactionManager transactionManager;
    private final IndustrySourceRegistry industries;
    private final InvManagedPort managed;
    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${shop.inventory.stock-authority:PLATFORM}")
    private String stockAuthority;

    public IndustryOrderServiceImpl(
            CreateIntentMapper intents,
            IndustryOrderSourceMapper bindings,
            PaymentMapper payments,
            StoreOrderMapper subOrders,
            OrderItemMapper items,
            OrderStatusLogMapper statusLogs,
            PricingPreparationService preparations,
            PricingCheckoutService checkout,
            PriceQuoteService quotes,
            PricingSourceService sources,
            OutboxEventBus events,
            ObjectProvider<InventoryReservationPort> inventoryProviders,
            @Qualifier("coreDocumentNumberCoordinator") DocumentNumberCoordinator numbers,
            GoodsQueryPort goods,
            MerchantScopeFactsPort ownerScopes,
            StoreDirectoryPort stores,
            MerchantQueryPort merchants,
            UserScopeFactsPort users,
            UserQueryPort userDetails,
            AdmissionPort admission,
            AttributionPort attribution,
            PurchaseLimitGuard purchaseLimits,
            CloseRuleService closeRules,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager transactionManager,
            IndustrySourceRegistry industries,
            InvManagedPort managed) {
        this.intents = intents;
        this.bindings = bindings;
        this.payments = payments;
        this.subOrders = subOrders;
        this.items = items;
        this.statusLogs = statusLogs;
        this.preparations = preparations;
        this.checkout = checkout;
        this.quotes = quotes;
        this.sources = sources;
        this.events = events;
        this.inventoryProviders = inventoryProviders;
        this.numbers = numbers;
        this.goods = goods;
        this.ownerScopes = ownerScopes;
        this.stores = stores;
        this.merchants = merchants;
        this.users = users;
        this.userDetails = userDetails;
        this.admission = admission;
        this.attribution = attribution;
        this.purchaseLimits = purchaseLimits;
        this.closeRules = closeRules;
        this.transactionManager = transactionManager;
        this.industries = industries;
        this.managed = managed;
    }

    @Override
    public Result place(Command command, String key) {
        outside();
        validate(command, key);
        return placeOriginal(command, key, false, Fulfillments.STORE_PICKUP);
    }

    /** Staff source resolution never creates consumer credentials or grants payment consent. */
    @Override
    public Result placeForStore(Command command, String key) {
        outside();
        validateStaff(command, key, true);
        return placeOriginal(command, key, true, Fulfillments.STORE_PICKUP);
    }

    /**
     * Dine-in retains the original command schema while giving its distinct fulfillment an
     * immutable request identity.
     */
    @Override
    public Result placeForDiningRoom(Command command, String key) {
        outside();
        validateStaff(command, key, true);
        return placeOriginal(command, key, true, Fulfillments.DINE_IN);
    }

    @Override
    public Result placeForService(Command command, String key, String fulfillment, boolean staff) {
        outside();
        boolean onSite = ON_SITE.contains(Objects.toString(fulfillment, ""));
        if (staff) validateStaff(command, key, onSite);
        else validate(command, key, Fulfillments.DINE_IN.equals(fulfillment));
        // 餐饮点餐 M9 步骤 7a：先付只收在店内完成的 —— 登录顾客（M11）、员工代下（含无买家的匿名方）都收；
        // 员工代下的由店员当面收（步骤 7c；柜台收款认哪些单由 StoreOrderGate 定）
        // 到店服务只收先付：不占库存，后付单靠库存回执确认接单，走不通
        if (command.mode() == Mode.PREPAY
                ? !onSite
                : !Set.of(Fulfillments.DINE_IN, Fulfillments.MERCHANT_DELIVERY)
                        .contains(Objects.toString(fulfillment, ""))) throw unsupported();
        return placeOriginal(command, key, staff, fulfillment);
    }

    /** 在店内完成、员工可以代下先付的履约方式 */
    private static final Set<String> ON_SITE = Set.of(Fulfillments.DINE_IN, Fulfillments.STORE_VERIFY);

    /** 到店服务单不占库存：不预留、不确认、不查库存回执，库存归行业自己的生命周期 */
    private static boolean stocked(String fulfillment) {
        return !Fulfillments.STORE_VERIFY.equals(fulfillment);
    }

    /** 这个来源声明过的履约方式才收 */
    private IndustrySourceDeclaration declaration(Command command, String fulfillment) {
        return industries.find(command.source().sourceSystem())
                .filter(d -> d.fulfillments().contains(fulfillment))
                .orElseThrow(IndustryOrderServiceImpl::unsupported);
    }

    private static String placementHash(Command original, String fulfillment) {
        var command = original.withManualApprovedBy(null);
        if (Fulfillments.DINE_IN.equals(fulfillment))
            return PricingSnapshotHash.of(List.of("INDUSTRY_DINE_IN_PLACEMENT_V1", command));
        if (Fulfillments.MERCHANT_DELIVERY.equals(fulfillment))
            return PricingSnapshotHash.of(List.of("INDUSTRY_DELIVERY_PLACEMENT_V1", command));
        if (Fulfillments.STORE_VERIFY.equals(fulfillment))
            return PricingSnapshotHash.of(List.of("INDUSTRY_STORE_VERIFY_PLACEMENT_V1", command));
        return PricingSnapshotHash.of(command);
    }

    private Result placeOriginal(Command command, String key, boolean staff, String fulfillment) {
        var declaration = declaration(command, fulfillment);
        String hash = placementHash(command, fulfillment);
        var prior = intent(command.identity(), key);
        if (prior != null) {
            exact(prior, command.identity(), hash);
            var binding = binding(command.identity(), prior.getPayNo(), false);
            if ("ACCEPTED".equals(binding.getStatus())) return result(binding);
            if ("BOUND".equals(binding.getStatus()))
                return "POSTPAY".equals(binding.getOrderMode())
                        ? acceptUnpaidOriginal(command.identity(), binding.getOrderNo())
                        : result(binding);
            if (!OrdCreateIntent.PREPARED.equals(prior.getStatus())) throw conflict();
        }
        var prepared = prepareSource(command, staff);
        authorizedSource(command, prepared, staff);
        if (!inventoryOwnsStock() && stocked(fulfillment))
            requireNothingToDeduct(command, prepared.source(), declaration.stockUnsupported());
        var quote = revalidate(command, staff);
        if (quote.manual() != null
                && (command.manualApprovedBy() == null || command.manualApprovedBy().isBlank()))
            throw StoreOrderServiceImpl.forbidden(BizPerms.ORDER_REPRICE);
        String buyer = buyer(command, prepared, staff, quote.discounts() != null);
        var party = command.identity().partyNo() == null ? null : sources.party(command);
        // 匿名方（无买家）只能后付，或员工代下的店内先付、外带先付（没有买家能在线付，只能当面收，步骤 7a/7c）
        if (party != null && command.mode() != Mode.POSTPAY
                && !(staff && (ON_SITE.contains(fulfillment) || Fulfillments.STORE_PICKUP.equals(fulfillment))))
            throw unsupported();
        var delivery =
                Fulfillments.MERCHANT_DELIVERY.equals(fulfillment)
                        ? sources.delivery(command)
                        : null;
        var guard =
                guards(
                        command.identity(),
                        prepared,
                        quote,
                        command.mode(),
                        staff,
                        fulfillment,
                        declaration,
                        party,
                        delivery,
                        buyer);
        var current = confirmSource(command, prepared.preparationHash(), staff);
        authorizedSource(command, current, staff);
        if (prior == null) prior = prepare(command, key, hash, prepared.source(), false, stocked(fulfillment), buyer);
        exact(prior, command.identity(), hash);
        final OrdCreateIntent claim = prior;
        // Claim against cancellation before an external reserve. Recovery owns RECOVERING and
        // blocks placement.
        transaction(
                () -> {
                    var locked = intents.lock(claim.getPayNo());
                    if (locked == null || !OrdCreateIntent.PREPARED.equals(locked.getStatus()))
                        throw conflict();
                    locked.setNextAttemptAt(System.currentTimeMillis() + 120_000);
                    update(locked);
                    return null;
                });
        var binding = binding(command.identity(), prior.getPayNo(), false);
        ai.neargo.shop.trade.stock.IndustryStockOwnerPolicy.same(prior.getInventoryOwner(),binding.getInventoryOwner(),AUTHORITY);
        if (stocked(fulfillment)) reserve(command, prior, binding, prepared.source(), guard);
        // Source is frozen by the industry placement intent; verify again after stock's independent
        // transaction.
        revalidate(command, staff);
        confirmSource(command, prepared.preparationHash(), staff);
        Supplier<Result> write = () -> persist(command, hash, claim.getPayNo(), prepared, quote, guard, staff,
                fulfillment, declaration.ownsSaleLimit());
        // 占用活动要求在主库事务里：与门店销售单一样，由锁门店归属的那一层主库事务包住交易库事务
        var at = command.identity();
        Result created = quote.discounts() == null ? transaction(write)
                : ownershipWrites.withStoreLock(at.tenantNo(), at.entityNo(), at.storeNo(), () -> transaction(write));
        return command.mode() == Mode.POSTPAY
                ? acceptUnpaidOriginal(command.identity(), created.orderNo())
                : created;
    }

    /**
     * 先付单的计划占用由付清、关单明确收尾（发件箱重投），不靠到期：到期后计划不能再占，
     * 付款与到期前后脚到时会变成钱收了、料没留。取库存服务允许的上限。
     */
    private static final long PREPAY_PLAN_HOLD_SECONDS = 86_400;

    /** 按来源的需求计划或整件数量占库存；占到的必须与要求的一模一样 */
    private void reserve(
            Command command, OrdCreateIntent intent, OrdIndustryOrderSource binding, Snapshot source, Guard guard) {
        Plan exactPlan = frozenPlan(command, binding, source);
        // 核对过之后菜才改成记库存的：也不能去占
        if (!inventoryOwnsStock() && (exactPlan != null || !needs(intent).isEmpty())) throw unsupported();
        if (exactPlan != null) {
            var held =
                    demands(binding,exactPlan)
                            .reserve(
                                    exactPlan,
                                    command.mode() == Mode.POSTPAY ? guard.minutes() * 60L : PREPAY_PLAN_HOLD_SECONDS,
                                    command.mode() == Mode.POSTPAY ? 3 : 2);
            demandReceipt(exactPlan, held, Set.of("HELD"));
        } else if (!needs(intent).isEmpty()) {
            var inventory = inventory();
            List<StockPort.SkuQty> needs = needs(intent);
            var stockLines =
                    needs.stream()
                            .map(
                                    n ->
                                            new InventoryReservationPort.Line(
                                                    n.skuNo(),
                                                    n.storeNo(),
                                                    n.qty(),
                                                    n.fulfillmentRef()))
                            .toList();
            var scope = inventoryScope(binding);
            int lifecycle = command.mode() == Mode.POSTPAY ? 3 : 2;
            var reservation =
                    inventory.reserve(scope, stockLines, guard.minutes() * 60L, lifecycle);
            if (reservation == null
                    || !scope.equals(reservation.scope())
                    || reservation.lifecycleVersion() != lifecycle
                    || reservation.state() != InventoryReservationPort.State.HELD
                    || reservation.paymentAcknowledged()) throw conflict();
            var expected =
                    stockLines.stream()
                            .map(
                                    n ->
                                            new InventoryReservationPort.ReservedLine(
                                                    n.skuNo(), n.qty(), n.fulfillmentRef()))
                            .toList();
            var lineOrder =
                    Comparator.comparing(InventoryReservationPort.ReservedLine::skuNo)
                            .thenComparing(InventoryReservationPort.ReservedLine::fulfillmentRef);
            if (!expected.stream()
                    .sorted(lineOrder)
                    .toList()
                    .equals(reservation.originalLines().stream().sorted(lineOrder).toList()))
                throw conflict();
        }
    }

    @Override
    public Result acceptUnpaid(Identity identity, String orderNo) {
        outside();
        identity(identity);
        PricingSourceFacts.key(orderNo);
        return acceptUnpaidOriginal(identity, orderNo);
    }

    private Result acceptUnpaidOriginal(Identity identity, String orderNo) {
        var source = binding(identity, orderNo, false);
        if (!"POSTPAY".equals(source.getOrderMode())) throw unsupported();
        if ("ACCEPTED".equals(source.getStatus())) return result(source);
        if (!"BOUND".equals(source.getStatus())) throw conflict();
        var intent =
                DataScopeContext.executeWithoutScope(
                        () ->
                                intents.selectOne(
                                        Wrappers.<OrdCreateIntent>query()
                                                .eq("tenant_no", identity.tenantNo())
                                                .eq("pay_no", orderNo)
                                                .eq("user_no", identity.buyerNo())
                                                .eq("stock_authority", AUTHORITY)));
        if (intent == null
                || !OrdCreateIntent.COMMITTED.equals(intent.getStatus())
                || !source.getRequestHash().equals(intent.getRequestHash())) throw conflict();
        var scope = inventoryScope(source);
        if (source.getDemandPlanSnapshot() != null) {
            var plan = json.readValue(source.getDemandPlanSnapshot(), Plan.class);
            ai.neargo.shop.trade.stock.IndustryStockOwnerPolicy.same(intent.getInventoryOwner(),source.getInventoryOwner(),AUTHORITY);
            var accepted = demands(source,plan).acceptUnpaid(scope);
            demandReceipt(
                    plan, accepted, Set.of("ACCEPTED_UNPAID", "PARTIAL_UNPAID", "ISSUED_UNPAID"));
            if (accepted.lifecycleVersion() != 3) throw conflict();
        } else if (!needs(intent).isEmpty()) {
            var actual = inventory().acceptUnpaid(scope);
            if (actual == null
                    || !scope.equals(actual.scope())
                    || actual.lifecycleVersion() != 3
                    || actual.paymentAcknowledged()
                    || !Set.of(
                                    InventoryReservationPort.State.ACCEPTED_UNPAID,
                                    InventoryReservationPort.State.PARTIAL_UNPAID,
                                    InventoryReservationPort.State.ISSUED_UNPAID)
                            .contains(actual.state())) throw conflict();
            var originalNeeds = needs(intent);
            if (originalNeeds.stream()
                    .anyMatch(
                            n ->
                                    n.lifecycleVersion() != 3
                                            || !identity.storeNo().equals(n.storeNo())
                                            || !source.getSubOrderNo().equals(n.fulfillmentRef())))
                throw conflict();
            var expected =
                    originalNeeds.stream()
                            .map(
                                    n ->
                                            new InventoryReservationPort.ReservedLine(
                                                    n.skuNo(), n.qty(), n.fulfillmentRef()))
                            .sorted(
                                    Comparator.comparing(
                                                    InventoryReservationPort.ReservedLine::skuNo)
                                            .thenComparing(
                                                    InventoryReservationPort.ReservedLine
                                                            ::fulfillmentRef))
                            .toList();
            var received =
                    actual.originalLines().stream()
                            .sorted(
                                    Comparator.comparing(
                                                    InventoryReservationPort.ReservedLine::skuNo)
                                            .thenComparing(
                                                    InventoryReservationPort.ReservedLine
                                                            ::fulfillmentRef))
                            .toList();
            if (!expected.equals(received)) throw conflict();
        }
        return transaction(
                () -> {
                    var order =
                            payments.selectOne(
                                    Wrappers.<OrdOrder>lambdaQuery()
                                            .eq(OrdOrder::getTenantNo, identity.tenantNo())
                                            .eq(OrdOrder::getPayGroupNo, orderNo)
                                            .eq(OrdOrder::getUserNo, identity.buyerNo())
                                            .last("FOR UPDATE"));
                    var locked = binding(identity, orderNo, true);
                    if ("ACCEPTED".equals(locked.getStatus())) return result(locked);
                    if (!"BOUND".equals(locked.getStatus())
                            || !"POSTPAY".equals(locked.getOrderMode())
                            || !locked.getRequestHash().equals(intent.getRequestHash())
                            || order == null
                            || !OrdOrder.WAIT_PAY.equals(order.getStatus())
                            || order.getPaidAt() != null) throw conflict();
                    var sub =
                            subOrders.selectOne(
                                    Wrappers.<OrdSubOrder>lambdaQuery()
                                            .eq(OrdSubOrder::getTenantNo, identity.tenantNo())
                                            .eq(OrdSubOrder::getEntityNo, identity.entityNo())
                                            .eq(OrdSubOrder::getStoreNo, identity.storeNo())
                                            .eq(OrdSubOrder::getPayGroupNo, orderNo)
                                            .eq(OrdSubOrder::getStoreOrderNo, locked.getSubOrderNo())
                                            .last("FOR UPDATE"));
                    if (sub == null
                            || !Integer.valueOf(3).equals(sub.getInventoryLifecycleVersion())
                            || !Set.of(
                                            OrdSubOrder.WAIT_PAY,
                                            OrdSubOrder.WAIT_FULFILL,
                                            OrdSubOrder.FULFILLING,
                                            OrdSubOrder.COMPLETED)
                                    .contains(sub.getStatus())) throw conflict();
                    if (OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) {
                        statusWriter.order(sub, OrderEvent.ACCEPT_UNPAID, Actor.BUYER, identity.actorNo(),
                                OrderLogAction.ORDER_ACCEPTED_UNPAID.note(), OrderContext.authorizedOnly());
                        sub.setUpdatedBy(identity.actorNo());
                        if (sub.getVerifyCode() == null)
                            sub.setVerifyCode(
                                    OrderServiceImpl.originalOwnerUnusedVerifyCode(subOrders));
                        if (subOrders.updateById(sub) != 1) throw conflict();
                    }
                    locked.setStatus("ACCEPTED");
                    locked.setUpdatedAt(LocalDateTime.now());
                    update(locked);
                    return result(locked);
                });
    }

    @Override
    public Result cancel(Command command, String key) {
        outside();
        validate(command, key, true);
        return cancelOriginal(command, key, false, placedFulfillment(command, key));
    }

    /** 取消入口不带履约方式：按当初留下的请求指纹认。还没有建单记录的按自取留底，同一个键之后怎么下都会被挡 */
    private String placedFulfillment(Command command, String key) {
        var placed = intent(command.identity(), key);
        return Stream.of(Fulfillments.DINE_IN, Fulfillments.MERCHANT_DELIVERY)
                .filter(f -> placed != null && placementHash(command, f).equals(placed.getRequestHash()))
                .findFirst().orElse(Fulfillments.STORE_PICKUP);
    }

    @Override
    public Result cancelForStore(Command command, String key, String fulfillment) {
        outside();
        validateStaff(command, key, true);
        declaration(command, Objects.toString(fulfillment, ""));
        return cancelOriginal(command, key, true, fulfillment);
    }

    private Result cancelOriginal(Command command, String key, boolean staff, String fulfillment) {
        String hash = placementHash(command, fulfillment);
        var intent = intent(command.identity(), key);
        if (intent == null) {
            // Authorize the actual source without demanding currently available rule/funding
            // owners.
            var snapshot =
                    staff
                            ? sources.cancellationForStore(command, key, fulfillment)
                            : sources.customer(command.source(), command.credentials());
            PricingSourceFacts.validate(snapshot);
            var identity = command.identity();
            if (!command.source().equals(snapshot.source())
                    || !staff && snapshot.subjectNo() == null
                    || staff
                            && (snapshot.subjectNo() != null
                                    || !staffChannel(command.mode(), snapshot.channel()))
                    || !identity.tenantNo().equals(snapshot.scope().tenantNo())
                    || !identity.entityNo().equals(snapshot.scope().entityNo())
                    || !identity.storeNo().equals(snapshot.scope().storeNo())) throw unsupported();
            intent = prepare(command, key, hash, snapshot, true, false, identity.buyerNo());
        }
        exact(intent, command.identity(), hash);
        var binding = binding(command.identity(), intent.getPayNo(), false);
        if ("RELEASED".equals(binding.getStatus())) return result(binding);
        if (Set.of("BOUND", "ACCEPTED").contains(binding.getStatus())) throw conflict();
        String orderNo = intent.getPayNo();
        transaction(
                () -> {
                    var locked = intents.lock(orderNo);
                    exact(locked, command.identity(), hash);
                    if (!Set.of(OrdCreateIntent.PREPARED, OrdCreateIntent.RECOVERING)
                            .contains(locked.getStatus())) throw conflict();
                    locked.setStatus(OrdCreateIntent.RECOVERING);
                    locked.setNextAttemptAt(System.currentTimeMillis());
                    update(locked);
                    return null;
                });
        recover(command.identity(), orderNo);
        return result(binding(command.identity(), orderNo, false));
    }

    /**
     * Trusted staff scope is authorized upstream; reads never turn that grant into buyer placement
     * permission.
     */
    @Override
    public Result getForStore(Scope scope, String actorNo, String orderNo) {
        outside();
        PricingSourceFacts.key(actorNo);
        PricingSourceFacts.key(orderNo);
        if (scope == null
                || !"MAIN".equals(scope.tenantNo())
                || !ownerScopes.entityActive(scope.tenantNo(), scope.entityNo())
                || !ownerScopes.storesOwned(
                        scope.tenantNo(), scope.entityNo(), Set.of(scope.storeNo())))
            throw unsupported();
        var binding =
                DataScopeContext.executeWithoutScope(
                        () ->
                                bindings.selectOne(
                                        new QueryWrapper<OrdIndustryOrderSource>()
                                                .eq("tenant_no", scope.tenantNo())
                                                .eq("entity_no", scope.entityNo())
                                                .eq("store_no", scope.storeNo())
                                                .eq("order_no", orderNo)
                                                .eq("deleted", 0)));
        if (binding == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return result(binding);
    }

    @Override
    public Result query(Identity identity, String key) {
        outside();
        identity(identity);
        key(key);
        return queryOriginal(identity, key, false);
    }

    @Override
    public Result queryForStore(Identity identity, String key) {
        outside();
        staffIdentity(identity);
        key(key);
        return queryOriginal(identity, key, true);
    }

    private Result queryOriginal(Identity identity, String key, boolean staff) {
        var intent = intent(identity, key);
        if (intent == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var binding = binding(identity, intent.getPayNo(), false);
        // 渠道单不走这里；员工代下的先付单结果不明时也靠这一段补查
        if (staff && !Set.of("POSTPAY", "PREPAY").contains(binding.getOrderMode())) throw unsupported();
        if ("ACCEPTED".equals(binding.getStatus())) return result(binding);
        if ("BOUND".equals(binding.getStatus()))
            return "POSTPAY".equals(binding.getOrderMode())
                    ? acceptUnpaidOriginal(identity, binding.getOrderNo())
                    : result(binding);
        if (Set.of(OrdCreateIntent.PREPARED, OrdCreateIntent.RECOVERING)
                        .contains(intent.getStatus())
                && intent.getNextAttemptAt() <= System.currentTimeMillis())
            recover(identity, intent.getPayNo());
        return result(binding(identity, intent.getPayNo(), false));
    }

    @Override
    public Result get(Identity identity, String orderNo) {
        outside();
        identity(identity);
        PricingSourceFacts.key(orderNo);
        var bound = binding(identity, orderNo, false);
        return "POSTPAY".equals(bound.getOrderMode()) && "BOUND".equals(bound.getStatus())
                ? acceptUnpaid(identity, orderNo)
                : result(bound);
    }

    @Override
    public Map<String, String> statuses(String tenantNo, String buyerNo, List<String> orderNos) {
        PricingSourceFacts.key(tenantNo);
        PricingSourceFacts.key(buyerNo);
        if (orderNos == null || orderNos.size() > 100) throw bad();
        if (orderNos.isEmpty()) return Map.of();
        return DataScopeContext.executeWithoutScope(() -> payments.selectList(
                        Wrappers.<OrdOrder>lambdaQuery()
                                .select(OrdOrder::getPayGroupNo, OrdOrder::getStatus)
                                .eq(OrdOrder::getTenantNo, tenantNo)
                                .eq(OrdOrder::getUserNo, buyerNo)
                                .in(OrdOrder::getPayGroupNo, orderNos)
                                .eq(OrdOrder::getDeleted, 0)))
                .stream().collect(Collectors.toMap(OrdOrder::getPayGroupNo, OrdOrder::getStatus));
    }

    @Override
    public Result cancelUnpaid(Identity identity, String orderNo, String reason) {
        return closeUnpaid(() -> get(identity, orderNo), reason, closer -> closer.closeUnpaid(orderNo, reason));
    }

    @Override
    public Result cancelUnpaidForStore(Scope scope, String actorNo, String orderNo, String reason) {
        return closeUnpaid(() -> getForStore(scope, actorNo, orderNo), reason,
                closer -> closer.cancelUnpaid(orderNo, reason, actorNo));
    }

    /** {@code read} 负责核对归属；关单前后各读一次 */
    private Result closeUnpaid(Supplier<Result> read, String reason, Consumer<OrderService> close) {
        var current = read.get();
        if (!"PREPAY".equals(current.orderMode())) throw unsupported();
        if (!"WAIT_PAY".equals(current.status())) return current;
        if (reason == null || reason.isBlank() || reason.length() > 64) throw bad();
        var closer = unpaidCloser == null ? null : unpaidCloser.getIfAvailable();
        if (closer == null) throw unsupported();
        // 归属已由上面的 read 核过；合并支付单没有登记商家范围，店员登录时不关掉过滤就查不到单、关不掉
        DataScopeContext.executeWithoutScope(() -> {
            close.accept(closer);
            return null;
        });
        return read.get();
    }

    /** @param buyer 订单的买家（{@link #buyer}）；意图、来源、付款单、门店订单写同一个值，履约与退款要核对它们一致 */
    private OrdCreateIntent prepare(Command command, String key, String hash, Snapshot snapshot, boolean tombstone,
            boolean stocked, String buyer) {
        var pieces = stocked && !requiresDemandPlan(snapshot) ? pieces(snapshot) : Map.<String, Integer>of();
        try {
            return numbers.transaction(
                    Map.of(DocumentType.TRADE_ORDER, 1, DocumentType.TRADE_SUBORDER, 1),
                    () -> {
                        ownershipWrites.lockAndCheck(command.identity().tenantNo(), command.identity().entityNo(), command.identity().storeNo());
                        var order = numbers.takeReserved(DocumentType.TRADE_ORDER);
                        var sub = numbers.takeReserved(DocumentType.TRADE_SUBORDER);
                        var identity = command.identity();
                        var needs =
                                pieces.entrySet().stream()
                                        .map(
                                                e ->
                                                        new StockPort.SkuQty(
                                                                e.getKey(),
                                                                e.getValue(),
                                                                identity.storeNo(),
                                                                sub.value(),
                                                                command.mode() == Mode.POSTPAY
                                                                        ? 3
                                                                        : 2))
                                        .toList();
                        var intent = new OrdCreateIntent();
                        audit(intent, identity);
                        intent.setPayNo(order.value());
                        intent.setUserNo(buyer);
                        if (identity.partyNo() != null) {
                            // 代客方没有会员号：记清是哪家店的哪个行业，库里的约束凭这三项放行
                            intent.setCaller(command.source().sourceSystem());
                            intent.setEntityNo(identity.entityNo());
                            intent.setStoreNo(identity.storeNo());
                        }
                        intent.setIdentityRevision(1L);
                        intent.setEndpoint(endpoint(identity));
                        intent.setIdemKey(key);
                        intent.setRequestHash(hash);
                        intent.setStockAuthority(AUTHORITY);
                        String frozenOwner=ai.neargo.shop.trade.stock.IndustryStockOwnerPolicy.LEGACY;
                        intent.setInventoryOwner(frozenOwner);
                        intent.setStockNeedsJson(json.writeValueAsString(needs));
                        intent.setStatus(
                                tombstone ? OrdCreateIntent.RELEASED : OrdCreateIntent.PREPARED);
                        intent.setNextAttemptAt(System.currentTimeMillis() + 120_000);
                        intents.insert(intent);
                        var binding = new OrdIndustryOrderSource();
                        audit(binding, identity);
                        binding.setInventoryOwner(frozenOwner);
                        binding.setOrderNo(order.value());
                        binding.setSubOrderNo(sub.value());
                        binding.setEntityNo(identity.entityNo());
                        binding.setStoreNo(identity.storeNo());
                        binding.setBuyerNo(buyer);
                        binding.setActorNo(identity.actorNo());
                        binding.setPartyNo(identity.partyNo());
                        binding.setSourceSystem(command.source().sourceSystem());
                        binding.setSourceType(command.source().sourceType());
                        binding.setSourceNo(command.source().sourceNo());
                        binding.setSourceVersion(command.source().sourceVersion());
                        binding.setSourceHash(snapshot.snapshotHash());
                        binding.setSourceSubjectNo(snapshot.subjectNo());
                        binding.setQuoteNo(command.quoteNo());
                        binding.setConfirmationDigest(command.confirmationDigest());
                        binding.setRequestHash(hash);
                        binding.setOrderMode(command.mode().name());
                        binding.setStatus(tombstone ? "RELEASED" : "PREPARED");
                        bindings.insert(binding);
                        numbers.bindReserved(
                                new DocumentSource(
                                        identity.tenantNo(), "CORE", "TRADE_ORDER", order.value()),
                                order);
                        numbers.bindReserved(
                                new DocumentSource(
                                        identity.tenantNo(), "CORE", "TRADE_SUBORDER", sub.value()),
                                sub);
                        return intent;
                    });
        } catch (DuplicateKeyException concurrent) {
            var existing = intent(command.identity(), key);
            if (existing == null) throw conflict();
            exact(existing, command.identity(), hash);
            return existing;
        }
    }

    /** 要占的整件数量：不记库存的不占，库存 0 也能卖。这里定下后不再改，后面付款、交货、放回都认它 */
    private Map<String, Integer> pieces(Snapshot snapshot) {
        var quantities = new LinkedHashMap<String, Integer>();
        snapshot.prices().units()
                .forEach(u -> quantities.merge(u.skuNo(), quantity(u.quantity()), Math::addExact));
        quantities.keySet().retainAll(managed.managedSkus(List.copyOf(quantities.keySet())));
        return quantities;
    }

    private Result persist(
            Command command,
            String hash,
            String orderNo,
            Prepared prepared,
            PricingCheckoutPort.QuoteVO quote,
            Guard guard,
            boolean staff,
            String fulfillment,
            boolean saleLimitTaken) {
        var intent = intents.lock(orderNo);
        exact(intent, command.identity(), hash);
        var binding = binding(command.identity(), orderNo, true);
        if ("BOUND".equals(binding.getStatus())) return result(binding);
        if (!OrdCreateIntent.PREPARED.equals(intent.getStatus())
                || !binding.getSourceHash().equals(prepared.source().snapshotHash())
                || !binding.getRequestHash().equals(hash)) throw conflict();
        var identity = command.identity();
        var order = new OrdOrder();
        audit(order, identity);
        order.setPayGroupNo(orderNo);
        order.setUserNo(binding.getBuyerNo());
        order.setIdentityRevision(1L);
        order.setCommunityNo(guard.communityNo());
        order.setGoodsAmount(quote.totals().goodsMinor());
        order.setFreightAmount(0L);
        order.setFeeMinor(quote.totals().feeMinor() == null ? 0L : quote.totals().feeMinor());
        order.setDiscountAmount(quote.totals().discountMinor());
        order.setPayAmount(quote.totals().receivableMinor());
        order.setCurrency(quote.currency());
        order.setStatus(OrdOrder.WAIT_PAY);
        // 订单属于哪个行业 = 来源系统（TDD-行业订单来源并入商家订单 §2.2）
        order.setCaller(command.source().sourceSystem());
        order.setPayScene(PayScenes.normalize(command.payScene()));
        order.setPointsIntegrated(false);
        // A postpaid service debt has no prepayment timeout; accepting it does not acknowledge
        // money.
        order.setPayDeadlineAt(
                command.mode() == Mode.POSTPAY
                        ? null
                        : System.currentTimeMillis() + guard.minutes() * 60_000L);
        payments.insert(order);
        var sub = new OrdSubOrder();
        audit(sub, identity);
        sub.setPayGroupNo(orderNo);
        sub.setStoreOrderNo(binding.getSubOrderNo());
        sub.setUserNo(binding.getBuyerNo());
        sub.setIdentityRevision(1L);
        sub.setEntityNo(identity.entityNo());
        sub.setStoreNo(identity.storeNo());
        sub.setEntityName(guard.entityName());
        sub.setCommunityNo(guard.communityNo());
        sub.setFulfillment(fulfillment);
        if (guard.delivery() != null) {
            sub.setReceiverName(guard.delivery().receiverName());
            sub.setReceiverPhone(guard.delivery().receiverPhone());
            sub.setReceiverAddress(guard.delivery().address());
            binding.setDeliverySnapshot(
                    json.writeValueAsString(
                            new DeliveryEvidence(guard.delivery(), guard.deliveryOrigin())));
        }
        sub.setInventoryLifecycleVersion(command.mode() == Mode.POSTPAY ? 3 : 2);
        sub.setTrafficSource(guard.trafficSource());
        sub.setGoodsAmount(order.getGoodsAmount());
        sub.setFreightAmount(0L);
        sub.setFeeMinor(order.getFeeMinor());
        sub.setDiscountAmount(order.getDiscountAmount());
        sub.setDiscountPlatform(0L);
        sub.setDiscountMerchant(order.getDiscountAmount());
        sub.setPointsDeduct(0);
        sub.setPointsDeductMinor(0L);
        sub.setPayAmount(order.getPayAmount());
        // 占用优惠紧接着就读它，不能等数据库的默认值
        sub.setCurrency(order.getCurrency());
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setCaller(order.getCaller());
        // 后付点菜单的钱由结账单收，统计不能再算一次
        sub.setOrderKind(command.mode() == Mode.POSTPAY ? StoreOrderService.KIND_DINE_BATCH
                : StoreOrderService.KIND_NORMAL);
        sub.setRequireBuyerConfirm(guard.buyerConfirm() ? 1 : 0);
        sub.setBuyerNickname(guard.buyerNickname());
        ai.neargo.shop.trade.order.StoreOrderWriter.insert(subOrders, projection, sub, staff);
        var allocations = new ArrayList<Allocation>();
        var evidence = new ArrayList<Object>();
        for (var component : prepared.source().composition()) {
            var unit = component.unit();
            var priced =
                    quote.lines().stream()
                            .filter(
                                    line ->
                                            unit.sourceLineNo().equals(line.sourceLineNo())
                                                    && unit.componentRef()
                                                            .equals(line.componentRef()))
                            .findFirst()
                            .orElse(null);
            boolean included = component.kind() == Kind.BUNDLE_INCLUDED;
            if ((priced == null) != included) throw conflict();
            long receivable = included ? 0 : priced.receivableMinor();
            Object priceEvidence =
                    included ? Map.of("kind", "BUNDLE_INCLUDED", "receivableMinor", 0) : priced;
            var sku = guard.skus().get(unit.skuNo());
            var item = new OrdItem();
            audit(item, identity);
            item.setPayGroupNo(orderNo);
            item.setStoreOrderNo(sub.getStoreOrderNo());
            item.setLineNo(DerivedNumbers.line(sub.getStoreOrderNo(), unit.sourceLineNo() + "|" + unit.componentRef()));
            item.setGoodsNo(unit.goodsNo());
            item.setSkuNo(unit.skuNo());
            item.setTitle(sku.title());
            item.setCover(sku.cover());
            item.setSpec(sku.spec());
            item.setPrice(unit.unitPrice().minor());
            item.setQty(billingQuantity(unit.quantity()));
            item.setSaleQuantity(unit.quantity());
            Plan frozenDemand =
                    binding.getDemandPlanSnapshot() == null
                            ? null
                            : json.readValue(binding.getDemandPlanSnapshot(), Plan.class);
            String physicalUnit =
                    frozenDemand == null
                            ? "EA"
                            : frozenDemand.branches().stream()
                                    .filter(b -> unit.componentRef().equals(b.sourceComponentRef()))
                                    .map(b -> b.unit())
                                    .findFirst()
                                    .orElse("EA");
            item.setQuantityUnit(physicalUnit);
            item.setSourceComponentRef(unit.componentRef());
            item.setAmount(unit.baseAmount().minor());
            item.setPaidShareMinor(receivable);
            item.setCategoryType(sku.categoryType());
            item.setCategoryNo(sku.categoryNo());
            item.setSupplyStoreNo(identity.storeNo());
            item.setShippedQty(0);
            item.setIsGift(false);
            item.setWeighed(unit.quantity().stripTrailingZeros().scale() > 0);
            item.setRefundedQty(0);
            item.setRefundedMinor(0L);
            if (guard.invoice() != null) guard.invoice().freeze(item, unit.sourceLineNo());
            items.insert(item);
            if (item.getId() == null) throw conflict();
            String digest =
                    PricingSnapshotHash.of(
                            List.of(
                                    "INDUSTRY_ITEM_ALLOCATION_V1",
                                    orderNo,
                                    item.getId(),
                                    unit,
                                    priceEvidence));
            allocations.add(
                    new Allocation(
                            unit.sourceLineNo(),
                            unit.componentRef(),
                            item.getId(),
                            item.getQty(),
                            receivable,
                            quote.currency(),
                            digest,
                            unit.quantity(),
                            physicalUnit));
            evidence.add(
                    Map.of(
                            "allocation",
                            allocations.getLast(),
                            "source",
                            unit,
                            "price",
                            priceEvidence));
        }
        if (saleRestrictions != null && !saleLimitTaken)
            saleRestrictions.sell(
                    SaleRestrictionPort.Sale.enforced(
                            identity.entityNo(), identity.storeNo(), sub.getStoreOrderNo(),
                            prepared.source().composition().stream()
                                    .map(c -> c.unit())
                                    .map(u -> new SaleRestrictionPort.Line(u.skuNo(),
                                            guard.skus().get(u.skuNo()).title(), billingQuantity(u.quantity())))
                                    .toList()));
        // Existing quote service joins this transaction: quote retain + original rows + binding
        // commit atomically.
        var retained =
                quotes.retain(
                        new Context(
                                identity.tenantNo(),
                                identity.entityNo(),
                                identity.storeNo(),
                                prepared.source().subjectNo(),
                                identity.actorNo()),
                        command.quoteNo(),
                        orderNo);
        if (retained == null || !orderNo.equals(retained.retainedRef())) throw conflict();
        var retainedResult = json.readTree(retained.resultSnapshot());
        var feeNode = retainedResult.get("feePlan");
        if (feeNode != null && !feeNode.isNull()) {
            var feePlan = json.treeToValue(feeNode, PricingFeeFacts.Plan.class);
            var providers =
                    feeProviders == null
                            ? List.<PricingFeeRulePort>of()
                            : feeProviders.orderedStream().limit(2).toList();
            if (providers.size() != 1) throw unsupported();
            providers
                    .getFirst()
                    .applyPlan(
                            new Scope(identity.tenantNo(), identity.entityNo(), identity.storeNo()),
                            identity.actorNo(),
                            orderNo,
                            sub.getStoreOrderNo(),
                            command.quoteNo(),
                            feePlan);
        } else if (order.getFeeMinor() != 0) throw conflict();
        if (retainedResult.has("benefits"))
            occupy(sub, command, json.treeToValue(retainedResult.get("benefits"), Benefits.class), prepared, guard);
        binding.setEconomicsHash(retained.economicsHash());
        if (guard.party() != null) binding.setPartySnapshot(json.writeValueAsString(guard.party()));
        binding.setAllocationsJson(
                json.writeValueAsString(new BoundAllocations(allocations, evidence)));
        binding.setStatus("BOUND");
        binding.setUpdatedAt(LocalDateTime.now());
        update(binding);
        intent.setStatus(OrdCreateIntent.COMMITTED);
        intent.setUpdatedAt(LocalDateTime.now());
        update(intent);
        var log = StatusLogStore.row(sub.getStoreOrderNo(), OrdSubOrder.WAIT_PAY, OrderLogAction.ORDER_PLACED.note(),
                OrdStatusLog.BY_USER, identity.actorNo());
        log.setTenantNo(identity.tenantNo());
        log.setAggregateType("ORDER");
        log.setAggregateNo(sub.getStoreOrderNo());
        statusLogs.insert(log);
        events.publish(
                new OrderEvents.OrderCreated(
                        orderNo,
                        identity.buyerNo(),
                        List.of(sub.getStoreOrderNo()),
                        order.getPayAmount()));
        return new Result(
                orderNo,
                sub.getStoreOrderNo(),
                command.quoteNo(),
                order.getStatus(),
                order.getCurrency(),
                order.getPayAmount(),
                command.source().sourceVersion(),
                command.mode() == Mode.POSTPAY ? 3 : 2,
                allocations,
                command.mode().name(),
                sub.getStatus(),
                false,
                binding.getDemandPlanSnapshot() == null
                        ? null
                        : json.readValue(binding.getDemandPlanSnapshot(), Plan.class));
    }

    /**
     * 这张单的买家是谁：平常就是命令里的那位。店员代下、只给了代客方的先付单，报价算的是哪位会员就是哪位——
     * 只认服务端存的报价，调用方指定不了。选了优惠而报价的会员与下单的人对不上，占库存之前就拒。
     */
    private String buyer(Command command, Prepared prepared, boolean staff, boolean discounted) {
        var identity = command.identity();
        boolean onBehalf = staff && identity.partyNo() != null && command.mode() == Mode.PREPAY;
        if (!onBehalf && !discounted) return identity.buyerNo();
        var stored = quotes.get(new Context(identity.tenantNo(), identity.entityNo(), identity.storeNo(),
                prepared.source().subjectNo(), identity.actorNo()), command.quoteNo());
        var benefits = json.readTree(stored.resultSnapshot()).get("benefits");
        String member = benefits == null || benefits.isNull() ? null
                : json.treeToValue(benefits, Benefits.class).userNo();
        if (member == null || member.equals(identity.buyerNo())) return identity.buyerNo();
        if (onBehalf) return member;
        throw conflict();
    }

    private void occupy(OrdSubOrder order, Command command, Benefits chosen, Prepared prepared, Guard guard) {
        var categories = new HashMap<String, String>();
        guard.skus().forEach((no, sku) -> categories.put(no, sku.categoryNo()));
        benefits.occupy(order, command.quoteNo(), chosen, prepared.source().prices().units(), categories,
                command.manualApprovedBy());
    }

    private Guard guards(
            Identity identity,
            Prepared prepared,
            PricingCheckoutPort.QuoteVO quote,
            Mode mode,
            boolean staff,
            String fulfillment,
            IndustrySourceDeclaration declaration,
            Party party,
            Delivery delivery,
            String buyerNo) {
        if (!ownerScopes.entityActive(identity.tenantNo(), identity.entityNo())
                || !ownerScopes.storesOwned(
                        identity.tenantNo(), identity.entityNo(), Set.of(identity.storeNo())))
            throw unsupported();
        var card = stores.cards(List.of(identity.storeNo())).get(identity.storeNo());
        if (card == null || !card.active() || !identity.entityNo().equals(card.entityNo()))
            throw unsupported();
        var buyer =
                party == null || !buyerNo.isEmpty()
                        ? users.findActive(identity.tenantNo(), buyerNo)
                                .orElseThrow(IndustryOrderServiceImpl::unsupported)
                        : null;
        var merchant =
                merchants
                        .find(identity.entityNo())
                        .filter(m -> m.canSell() && (mode == Mode.POSTPAY || m.canReceive()))
                        .orElseThrow(IndustryOrderServiceImpl::unsupported);
        var units = prepared.source().composition().stream().map(c -> c.unit()).toList();
        var snapshots =
                goods.snapshot(
                        units.stream().map(u -> u.skuNo()).distinct().toList(),
                        Map.of(identity.entityNo(), identity.storeNo()));
        // 到店服务单只装服务，其余履约方式只装实物：服务不占库存，两类不混在一张单里
        var route = stocked(fulfillment) ? Route.INDUSTRY_GOODS : Route.INDUSTRY_SERVICE;
        var quantities = new HashMap<String, Integer>();
        var limits = new HashMap<String, Integer>();
        for (var unit : units) {
            int qty = billingQuantity(unit.quantity());
            var sku = snapshots.get(unit.skuNo());
            if (sku == null
                    || !unit.goodsNo().equals(sku.goodsNo())
                    || !unit.skuNo().equals(sku.skuNo())
                    || !identity.entityNo().equals(sku.merchantNo())
                    || !identity.storeNo().equals(sku.storeNo())
                    || !sku.onSale()
                    || sku.fulfillments() == null
                    || !sku.fulfillments().contains(fulfillment)
                    || sku.activityOnly()
                    || !SellableKinds.sellable(route, sku.categoryType())
                    || sku.saleMode() != null && !"NORMAL".equals(sku.saleMode()))
                throw unsupported();
            quantities.merge(unit.goodsNo(), qty, Math::addExact);
            if (sku.limitPerUser() != null && sku.limitPerUser() > 0)
                limits.put(unit.goodsNo(), sku.limitPerUser());
        }
        var exactQuantities = new HashMap<String, BigDecimal>();
        for (var unit : units)
            exactQuantities.merge(unit.goodsNo(), unit.quantity(), BigDecimal::add);
        // 限购按人数，没有买家就没法数
        if (buyer == null && !limits.isEmpty()) throw unsupported();
        purchaseLimits.requireMeasured(buyerNo, exactQuantities, limits);
        admission.requireOrderAllowed(
                identity.entityNo(), quote.totals().receivableMinor(), () -> paidToday(identity));
        var deliveryOrigin =
                delivery == null
                        ? null
                        : merchants
                                .deliveryOrigin(identity.entityNo(), identity.storeNo())
                                .orElse(null);
        if (deliveryOrigin != null && deliveryOrigin.radiusM() > 0) {
            if (delivery.latE6() == null || delivery.lngE6() == null) throw bad();
            double latitudeMeters =
                    (delivery.latE6() - (double) deliveryOrigin.latE6()) / 1_000_000d * 111_320d;
            double longitudeMeters =
                    (delivery.lngE6() - (double) deliveryOrigin.lngE6())
                            / 1_000_000d
                            * 111_320d
                            * Math.cos(Math.toRadians(deliveryOrigin.latE6() / 1_000_000d));
            if (Math.hypot(latitudeMeters, longitudeMeters) > deliveryOrigin.radiusM())
                throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        boolean buyerConfirm =
                admission.requireFulfillmentAllowed(identity.entityNo(), fulfillment, null);
        // 买家确认、自动收货都认库存回执；服务单没有回执，收下来就永远完成不了
        if (buyerConfirm && !stocked(fulfillment)) throw unsupported();
        // 店员代下的当面收，现金不需要通道，也不问支付服务：它连不上时照样能下（用户 2026-12-25 定）
        if (mode == Mode.PREPAY && !staff) {
            var pay = merchants.payCapabilityOf(identity.entityNo(), identity.storeNo());
            if (pay == null) throw unsupported();
            // 支付方式为空可能只是不知道（near-pay 不回支付方式），再看有没有已生效的收款通道；两样都没有才是没开通收款，
            // 顾客自己下的付不了，不收
            if ((pay.payMethods() == null || pay.payMethods().isEmpty())
                    && merchants.activeChannelsOf(identity.entityNo(), identity.storeNo()).isEmpty())
                throw BizException.of(ErrorCode.STORE_ONLINE_PAY_NOT_OPEN);
            if (pay.wouldExceed(quote.totals().receivableMinor()))
                throw BizException.of(ErrorCode.MERCHANT_QUOTA_EXHAUSTED);
        }
        int minutes = closeRules.unpaidMinutes();
        if (minutes < CloseRuleService.MIN_UNPAID_MINUTES
                || minutes > CloseRuleService.MAX_UNPAID_MINUTES) throw unsupported();
        String traffic =
                party == null
                        ? attribution.resolveTrafficSource(identity.buyerNo(), identity.entityNo())
                        : OrdSubOrder.TRAFFIC_MERCHANT_OWNED;
        if (!Set.of(OrdSubOrder.TRAFFIC_MERCHANT_OWNED, OrdSubOrder.TRAFFIC_PLATFORM)
                .contains(traffic)) throw unsupported();
        // 报价的币别既要与来源价格一致，也要是主体所在市场的币别
        if (!prepared.source().prices().currency().equals(quote.currency())
                || !entityCurrency(identity.entityNo()).equals(quote.currency())
                || quote.totals().discountMinor() < 0
                || quote.totals().discountMinor() > quote.totals().goodsMinor()
                // 后付的优惠在结帐时一次算，点菜单带了就会折两次
                || mode == Mode.POSTPAY && quote.discounts() != null
                || mode == Mode.PREPAY && !declaration.prepaidConcession() && quote.discounts() == null
                        && quote.totals().discountMinor() != 0
                || quote.totals().receivableMinor() < 0
                || quote.lines().size() != prepared.source().prices().units().size())
            throw unsupported();
        return new Guard(
                snapshots,
                merchant.merchantName(),
                buyer != null ? buyer.nickname() : party.displayName(),
                buyerConfirm,
                traffic,
                party == null ? userDetails.communityOf(identity.buyerNo()).orElse(null) : null,
                minutes,
                party,
                delivery,
                deliveryOrigin,
                mode == Mode.PREPAY ? invoiceFacts(identity, prepared.source()) : null);
    }

    /**
     * 加料、套餐里的菜跟着它那道主菜的课税别，与后付结帐单一致：结帐单上一道菜就是一行。
     * 后付的点菜单不开票（开的是结帐单），不照门店订单开票的行业也不取。
     */
    private InvoiceFacts invoiceFacts(Identity identity, Snapshot source) {
        if (goodsPolicies == null || !StoreOrderIndustryPolicy.prepayInvoicedAsSale(source.source().sourceSystem()))
            return null;
        var dishes = source.composition().stream().filter(c -> c.kind() == Kind.MAIN).map(c -> c.unit())
                .collect(Collectors.toMap(u -> u.sourceLineNo(), u -> u.skuNo()));
        var bySku = goodsPolicies.taxClasses(new GoodsPricingPolicyPort.Scope(identity.tenantNo(),
                identity.entityNo(), identity.storeNo()), Set.copyOf(dishes.values()));
        var port = dishes.values().stream().map(bySku::get).allMatch(LineInvoiceFacts::usable) ? null
                : invoices.getIfAvailable();
        var byLine = new HashMap<String, TaxClass>();
        dishes.forEach((line, sku) -> byLine.put(line, bySku.get(sku)));
        return new InvoiceFacts(byLine, port == null ? null : port.storeSettings(new InvoicePort.Scope(
                identity.tenantNo(), identity.entityNo(), identity.storeNo(), identity.actorNo())).defaultTaxType());
    }

    private MarketPort markets;

    @Autowired(required = false)
    public void setMarkets(MarketPort markets) {
        this.markets = markets;
    }

    /** 订单币别只能是主体所在市场的币别；没装市场主数据的部署只有人民币。 */
    private String entityCurrency(String entityNo) {
        if (markets == null) return "CNY";
        return markets.find(merchants.marketOf(entityNo)).map(MarketPort.MarketBrief::currency)
                .orElseThrow(IndustryOrderServiceImpl::unsupported);
    }

    private long paidToday(Identity identity) {
        return DataScopeContext.executeWithoutScope(
                        () ->
                                subOrders.selectList(
                                        Wrappers.<OrdSubOrder>lambdaQuery()
                                                .eq(OrdSubOrder::getTenantNo, identity.tenantNo())
                                                .eq(OrdSubOrder::getEntityNo, identity.entityNo())
                                                .ge(
                                                        OrdSubOrder::getCreatedAt,
                                                        BusinessCalendar.current().todayStartLocal())
                                                .notIn(
                                                        OrdSubOrder::getStatus,
                                                        OrdSubOrder.WAIT_PAY,
                                                        OrdSubOrder.CANCELLED,
                                                        OrdSubOrder.REFUNDED)))
                .stream()
                .filter(s -> !Integer.valueOf(3).equals(s.getInventoryLifecycleVersion()))
                .mapToLong(s -> s.getPayAmount() == null ? 0 : s.getPayAmount())
                .reduce(0, Math::addExact);
    }

    /** 店员代下单的来源。后付桌单的车是顾客和店员共用的，顾客先扫码建的（QR）也由店员送。 */
    private static boolean staffChannel(Mode mode, String channel) {
        return Set.of("POS", "WAITER").contains(channel) || mode == Mode.POSTPAY && "QR".equals(channel);
    }

    private void authorizedSource(Command command, Prepared prepared, boolean staff) {
        var identity = command.identity();
        var source = prepared.source();
        if (!command.source().equals(source.source())
                || !identity.tenantNo().equals(source.scope().tenantNo())
                || !identity.entityNo().equals(source.scope().entityNo())
                || !identity.storeNo().equals(source.scope().storeNo())
                || !staff && source.subjectNo() == null
                || staff
                        && (source.subjectNo() != null
                                || !staffChannel(command.mode(), source.channel()))) {
            throw unsupported();
        }
        IndustryOrderCompositionFacts.require(source, command.mode());
    }

    private void recover(Identity identity, String orderNo) {
        boolean claim =
                transaction(
                        () -> {
                            var intent = intents.lock(orderNo);
                            if (intent == null
                                    || !Set.of(OrdCreateIntent.PREPARED, OrdCreateIntent.RECOVERING)
                                            .contains(intent.getStatus())
                                    || intent.getNextAttemptAt() > System.currentTimeMillis())
                                return false;
                            intent.setStatus(OrdCreateIntent.RECOVERING);
                            intent.setNextAttemptAt(System.currentTimeMillis() + 120_000);
                            update(intent);
                            return true;
                        });
        if (!claim) return;
        var source = binding(identity, orderNo, false);
        if (source.getDemandPlanSnapshot() != null) {
            var plan = json.readValue(source.getDemandPlanSnapshot(), Plan.class);
            // 库存不够时服务那边没有这张单，放回会报「找不到」；撤回两种情况都认，还挡得住迟到的占用
            var withdrawn = demands(source, plan).withdraw(
                    plan, "INTENT_CANCEL:" + orderNo, "POSTPAY".equals(source.getOrderMode()) ? 3 : 2);
            if (withdrawn == null
                    || !plan.scope().equals(withdrawn.scope())
                    || !plan.planHash().equals(withdrawn.planHash())) throw conflict();
        } else if (!IndustryStockHolds.nothing(json, source, frozen(orderNo))) {
            var cancelled = inventory().cancelAll(inventoryScope(source));
            if (cancelled == null
                    || !inventoryScope(source).equals(cancelled.scope())
                    || cancelled.state() != InventoryReservationPort.State.RELEASED
                            && cancelled.state() != InventoryReservationPort.State.EXPIRED)
                throw conflict();
        }
        transaction(
                () -> {
                    var intent = intents.lock(orderNo);
                    if (!OrdCreateIntent.RECOVERING.equals(intent.getStatus())) throw conflict();
                    intent.setStatus(OrdCreateIntent.RELEASED);
                    update(intent);
                    var locked = binding(identity, orderNo, true);
                    locked.setStatus("RELEASED");
                    update(locked);
                    return null;
                });
    }

    private OrdCreateIntent frozen(String orderNo) {
        return DataScopeContext.executeWithoutScope(() -> intents.selectOne(
                Wrappers.<OrdCreateIntent>lambdaQuery().eq(OrdCreateIntent::getPayNo, orderNo)));
    }

    private Result result(OrdIndustryOrderSource binding) {
        if ("CHANNEL".equals(binding.getOrderMode())) {
            if (channelOrders == null || !"CHANNEL_ORDER".equals(binding.getSourceType()))
                throw conflict();
            return channelOrders.industryResult(
                    new IndustryChannelOrderPort.Scope(
                            binding.getTenantNo(), binding.getEntityNo(), binding.getStoreNo()),
                    binding.getOrderNo());
        }
        int lifecycle = "POSTPAY".equals(binding.getOrderMode()) ? 3 : 2;
        if (!Set.of("BOUND", "ACCEPTED").contains(binding.getStatus()))
            return new Result(
                    binding.getOrderNo(),
                    binding.getSubOrderNo(),
                    binding.getQuoteNo(),
                    binding.getStatus(),
                    null,
                    null,
                    binding.getSourceVersion(),
                    lifecycle,
                    List.of(),
                    binding.getOrderMode(),
                    null,
                    false);
        var order =
                DataScopeContext.executeWithoutScope(
                        () ->
                                payments.selectOne(
                                        Wrappers.<OrdOrder>lambdaQuery()
                                                .eq(OrdOrder::getTenantNo, binding.getTenantNo())
                                                .eq(OrdOrder::getPayGroupNo, binding.getOrderNo())
                                                .eq(OrdOrder::getUserNo, binding.getBuyerNo())
                                                .eq(OrdOrder::getDeleted, 0)));
        if (order == null) throw conflict();
        var allocations =
                json.readValue(binding.getAllocationsJson(), BoundAllocations.class).allocations();
        var sub =
                DataScopeContext.executeWithoutScope(
                        () ->
                                subOrders.selectOne(
                                        Wrappers.<OrdSubOrder>lambdaQuery()
                                                .eq(OrdSubOrder::getTenantNo, binding.getTenantNo())
                                                .eq(OrdSubOrder::getEntityNo, binding.getEntityNo())
                                                .eq(OrdSubOrder::getStoreNo, binding.getStoreNo())
                                                .eq(OrdSubOrder::getPayGroupNo, binding.getOrderNo())
                                                .eq(
                                                        OrdSubOrder::getStoreOrderNo,
                                                        binding.getSubOrderNo())));
        boolean accepted = lifecycle == 3 && "ACCEPTED".equals(binding.getStatus());
        if (accepted
                && (sub == null
                        || !Integer.valueOf(3).equals(sub.getInventoryLifecycleVersion())
                        || !Set.of(
                                        OrdSubOrder.WAIT_FULFILL,
                                        OrdSubOrder.FULFILLING,
                                        OrdSubOrder.COMPLETED)
                                .contains(sub.getStatus())
                        || !OrdOrder.WAIT_PAY.equals(order.getStatus())
                        || order.getPaidAt() != null)) throw conflict();
        long adjustment =
                amendmentRows == null
                        ? 0
                        : amendmentRows.receivableAdjustment(
                                binding.getTenantNo(), binding.getEntityNo(), binding.getOrderNo());
        var projection =
                amendments == null
                        ? null
                        : amendments.effectiveAllocations(
                                new Reference(
                                        new Scope(
                                                binding.getTenantNo(),
                                                binding.getEntityNo(),
                                                binding.getStoreNo()),
                                        new PricingSourceRef(
                                                binding.getSourceSystem(),
                                                binding.getSourceType(),
                                                binding.getSourceNo(),
                                                binding.getSourceVersion(),
                                                null,
                                                null),
                                        binding.getOrderNo(),
                                        binding.getSubOrderNo()),
                                allocations);
        Long effective = adjustment == 0 ? null : Math.addExact(order.getPayAmount(), adjustment);
        if (effective != null && effective < 0) throw conflict();
        return new Result(
                order.getPayGroupNo(),
                binding.getSubOrderNo(),
                binding.getQuoteNo(),
                order.getStatus(),
                order.getCurrency(),
                order.getPayAmount(),
                binding.getSourceVersion(),
                lifecycle,
                allocations,
                binding.getOrderMode(),
                sub == null ? null : sub.getStatus(),
                accepted,
                binding.getDemandPlanSnapshot() == null
                        ? null
                        : json.readValue(binding.getDemandPlanSnapshot(), Plan.class),
                effective,
                adjustment == 0 ? null : adjustment,
                projection == null || projection.sourceHash() == null
                        ? null
                        : projection.allocations(),
                projection == null ? null : projection.sourceHash());
    }

    private OrdCreateIntent intent(Identity identity, String key) {
        return DataScopeContext.executeWithoutScope(
                () ->
                        intents.selectOne(
                                new QueryWrapper<OrdCreateIntent>()
                                        .eq("tenant_no", identity.tenantNo())
                                        .eq("endpoint", endpoint(identity))
                                        .eq("idem_key", key)
                                        // 代客方的买家由报价定，命令里没有；身份摘要已含代客方，不会认错单
                                        .eq(identity.partyNo() == null, "user_no", identity.buyerNo())
                                        .eq("stock_authority", AUTHORITY)
                                        .eq("deleted", 0)));
    }

    private OrdIndustryOrderSource binding(Identity identity, String orderNo, boolean lock) {
        var query =
                new QueryWrapper<OrdIndustryOrderSource>()
                        .eq("tenant_no", identity.tenantNo())
                        .eq("entity_no", identity.entityNo())
                        .eq("store_no", identity.storeNo())
                        .eq(identity.partyNo() == null, "buyer_no", identity.buyerNo())
                        .eq("actor_no", identity.actorNo())
                        .eq("order_no", orderNo)
                        .eq(identity.partyNo() != null, "party_no", identity.partyNo())
                        .isNull(identity.partyNo() == null, "party_no")
                        .eq("deleted", 0);
        if (lock) query.last("FOR UPDATE");
        var result = DataScopeContext.executeWithoutScope(() -> bindings.selectOne(query));
        if (result == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return result;
    }

    private List<StockPort.SkuQty> needs(OrdCreateIntent intent) {
        return IndustryStockHolds.pieces(json, intent);
    }

    private InventoryReservationPort inventory() {
        var candidates = inventoryProviders.orderedStream().limit(2).toList();
        if (candidates.size() != 1) throw unsupported();
        return candidates.getFirst();
    }

    private InventoryReservationPort.Scope inventoryScope(OrdIndustryOrderSource binding) {
        return new InventoryReservationPort.Scope(
                binding.getTenantNo(), binding.getEntityNo(), binding.getOrderNo());
    }

    private <T> T transaction(Supplier<T> action) {
        return new TransactionTemplate(transactionManager)
                .execute(status -> DataScopeContext.executeWithoutScope(action));
    }

    private void update(OrdCreateIntent intent) {
        if (intents.updateById(intent) != 1) throw conflict();
    }

    private void update(OrdIndustryOrderSource source) {
        if (bindings.updateById(source) != 1) throw conflict();
    }

    private Prepared prepareSource(Command command, boolean staff) {
        return staff
                ? preparations.staff(scope(command.identity()), command.source())
                : preparations.customer(command.source(), command.credentials());
    }

    private Prepared confirmSource(Command command, String hash, boolean staff) {
        return staff
                ? preparations.confirmStaff(scope(command.identity()), command.source(), hash)
                : preparations.confirmCustomer(command.source(), command.credentials(), hash);
    }

    private PricingCheckoutPort.QuoteVO revalidate(Command command, boolean staff) {
        return staff
                ? checkout.revalidateStaff(
                        scope(command.identity()),
                        command.identity().actorNo(),
                        command.source(),
                        command.quoteNo(),
                        command.confirmationDigest())
                : checkout.revalidateCustomer(
                        command.source(),
                        command.credentials(),
                        command.quoteNo(),
                        command.confirmationDigest());
    }

    private static Scope scope(Identity identity) {
        return new Scope(identity.tenantNo(), identity.entityNo(), identity.storeNo());
    }

    private void validateStaff(Command command, String key) {
        validateStaff(command, key, false);
    }

    /** @param prepayAllowed 员工代下先付堂食、外带；其余员工入口只收后付 */
    private void validateStaff(Command command, String key, boolean prepayAllowed) {
        if (command == null) throw bad();
        staffIdentity(command.identity());
        key(key);
        if (command.mode() != Mode.POSTPAY && !(prepayAllowed && command.mode() == Mode.PREPAY)
                || command.credentials() != null
                || command.source() == null
                || !industries.admits(IndustrySourceRegistry.Use.ORDER, command.source())
                || command.source().scopeNo() != null
                || command.source().scopeVersion() != null) throw unsupported();
        PricingSourceFacts.key(command.quoteNo());
        if (command.confirmationDigest() == null
                || !command.confirmationDigest().matches("[0-9a-f]{64}")) throw bad();
    }

    /**
     * Scope and staff actor are resolved by the authenticated B gateway, never by a consumer
     * request.
     */
    private void staffIdentity(Identity value) {
        if (value == null) throw bad();
        try {
            PricingSourceFacts.key(value.tenantNo());
            PricingSourceFacts.key(value.entityNo());
            PricingSourceFacts.key(value.storeNo());
            if (value.partyNo() == null) PricingSourceFacts.key(value.buyerNo());
            else {
                PricingSourceFacts.key(value.partyNo());
                if (!"".equals(value.buyerNo())) throw bad();
            }
            PricingSourceFacts.key(value.actorNo());
        } catch (IllegalArgumentException invalid) {
            throw bad();
        }
        if (!"MAIN".equals(value.tenantNo())) throw unsupported();
    }

    private void validate(Command command, String key) {
        validate(command, key, false);
    }

    /**
     * @param tableSession 先付堂食：桌车凭扫码会话才读得到，登录顾客下单要连会话凭证一起带来；付款人仍是登录的顾客。
     *     其余先付单不收会话
     */
    private void validate(Command command, String key, boolean tableSession) {
        if (command == null) throw bad();
        identity(command.identity());
        key(key);
        if (command.mode() == null
                || command.credentials() == null
                || command.source() == null
                || !industries.admits(IndustrySourceRegistry.Use.ORDER, command.source())
                || command.source().scopeNo() != null
                || command.mode() == Mode.PREPAY
                        && !tableSession
                        && (command.credentials().sessionNo() != null
                                || command.credentials().accessToken() != null)
                || command.identity().partyNo() == null
                        && !command.identity().buyerNo().equals(command.credentials().buyerNo())
                || command.identity().partyNo() != null
                        && (command.mode() != Mode.POSTPAY
                                || !command.identity()
                                        .partyNo()
                                        .equals(command.credentials().sessionNo())
                                || command.credentials().accessToken() == null
                                || command.credentials().buyerNo() != null)) throw unsupported();
        PricingSourceFacts.key(command.quoteNo());
        if (command.confirmationDigest() == null
                || !command.confirmationDigest().matches("[0-9a-f]{64}")) throw bad();
    }

    private static void identity(Identity identity) {
        if (identity == null) throw bad();
        try {
            PricingSourceFacts.key(identity.tenantNo());
            PricingSourceFacts.key(identity.entityNo());
            PricingSourceFacts.key(identity.storeNo());
            if (identity.partyNo() == null) PricingSourceFacts.key(identity.buyerNo());
            else {
                PricingSourceFacts.key(identity.partyNo());
                if (!"".equals(identity.buyerNo())) throw bad();
            }
            PricingSourceFacts.key(identity.actorNo());
        } catch (IllegalArgumentException invalid) {
            throw bad();
        }
        if (!"MAIN".equals(identity.tenantNo())
                || !(identity.partyNo() == null ? identity.buyerNo() : identity.partyNo())
                        .equals(identity.actorNo())) throw unsupported();
    }

    private static void exact(OrdCreateIntent intent, Identity identity, String hash) {
        if (intent == null
                || identity.partyNo() == null && !identity.buyerNo().equals(intent.getUserNo())
                || !hash.equals(intent.getRequestHash())
                || !AUTHORITY.equals(intent.getStockAuthority())) throw conflict();
    }

    private static String endpoint(Identity identity) {
        return "INDUSTRY_ORDER:" + PricingSnapshotHash.of(identity);
    }

    private static Context quoteContext(Identity identity) {
        return new Context(
                identity.tenantNo(),
                identity.entityNo(),
                identity.storeNo(),
                identity.buyerNo(),
                identity.actorNo());
    }

    private static boolean requiresDemandPlan(Snapshot source) {
        return source.composition().stream()
                .anyMatch(
                        p ->
                                p.kind() != Kind.MAIN && p.kind() != Kind.ADDON
                                        || p.unit().quantity().stripTrailingZeros().scale() > 0);
    }

    private Plan frozenPlan(Command command, OrdIndustryOrderSource original, Snapshot source) {
        if (original.getDemandPlanSnapshot() != null)
            return json.readValue(original.getDemandPlanSnapshot(), Plan.class);
        Plan plan = sources.demandPlan(command, original.getOrderNo(), original.getSubOrderNo());
        if (plan == null) {
            if (requiresDemandPlan(source)) requireUntracked(source, Set.of());
            return null;
        }
        if (!InventoryDemandPlanFacts.hash(plan).equals(plan.planHash())) throw unsupported();
        var parts =
                source.composition().stream()
                        .collect(
                                Collectors.toMap(
                                        p -> p.unit().componentRef(),
                                        p -> p.unit(),
                                        (a, b) -> {
                                            throw conflict();
                                        }));
        var seen = new HashSet<String>();
        for (var branch : plan.branches()) {
            var part = parts.get(branch.sourceComponentRef());
            if (part == null
                    || !seen.add(branch.sourceComponentRef())
                    || part.quantity().compareTo(branch.quantity()) != 0) throw unsupported();
        }
        requireUntracked(source, seen);
        return transaction(
                () -> {
                    var intent = intents.lock(original.getOrderNo());
                    if (!OrdCreateIntent.PREPARED.equals(intent.getStatus())) throw conflict();
                    var locked = binding(command.identity(), original.getOrderNo(), true);
                    if (locked.getDemandPlanSnapshot() != null) {
                        if (!plan.planHash().equals(locked.getDemandPlanHash())) throw conflict();
                        return json.readValue(locked.getDemandPlanSnapshot(), Plan.class);
                    }
                    locked.setDemandPlanNo(plan.planNo());
                    locked.setDemandPlanHash(plan.planHash());
                    locked.setDemandPlanSnapshot(json.writeValueAsString(plan));
                    update(locked);
                    return plan;
                });
    }

    private boolean inventoryOwnsStock() {
        return "INVENTORY".equals(stockAuthority);
    }

    /** 只用来问「有没有要扣的」，不会建单，清单也不留 */
    private static final String STOCK_CHECK = "STOCK_CHECK";

    /**
     * 库存不归库存服务管时，只收整单都不扣库存的：没有记库存的菜，也没有扣料清单（首店-库存归谁管 §3 C1）。
     * 在写建单意图之前判，被拒就没有意图、占用要收。
     */
    private void requireNothingToDeduct(Command command, Snapshot source, ErrorCode refusal) {
        var deducted = tracked(source, Set.of());
        if (deducted.isEmpty()) {
            var plan = sources.demandPlan(command, STOCK_CHECK, STOCK_CHECK);
            if (plan == null) return;
            var planned = plan.branches().stream().map(b -> b.sourceComponentRef()).collect(Collectors.toSet());
            deducted = source.composition().stream().map(part -> part.unit())
                    .filter(unit -> planned.contains(unit.componentRef()))
                    .map(unit -> unit.skuNo()).collect(Collectors.toSet());
        }
        var scope = command.identity();
        var titles = goods.snapshot(deducted.stream().sorted().toList(), Map.of(scope.entityNo(), scope.storeNo()))
                .values().stream().map(SkuSnapshot::title).distinct().sorted().collect(Collectors.joining(", "));
        throw BizException.of(refusal, titles);
    }

    /** 清单里没有的，只能是套餐外壳或不记库存的菜；记库存的少一道都不收 */
    private void requireUntracked(Snapshot source, Set<String> planned) {
        if (!tracked(source, planned).isEmpty()) throw unsupported();
    }

    /** 不在清单里、也不是套餐外壳的，哪几个规格记库存 */
    private Set<String> tracked(Snapshot source, Set<String> planned) {
        var left = source.composition().stream()
                .filter(part -> !planned.contains(part.unit().componentRef()))
                .filter(part -> part.kind() != Kind.MAIN || source.composition().stream().noneMatch(
                        c -> c.unit().sourceLineNo().equals(part.unit().sourceLineNo())
                                && c.kind().name().startsWith("BUNDLE_")))
                .map(part -> part.unit().skuNo()).distinct().toList();
        return left.isEmpty() ? Set.of() : managed.managedSkus(left);
    }

    private InventoryDemandPlanPort demands(OrdIndustryOrderSource source,Plan plan) {
        if(stockOwners!=null)return stockOwners.exact(source.getInventoryOwner(),plan,
                Set.of("POSTPAY","CHANNEL").contains(source.getOrderMode())?3:2);
        return demands();
    }
    private InventoryDemandPlanPort demands() {
        var providers =
                demandProviders == null
                        ? List.<InventoryDemandPlanPort>of()
                        : demandProviders.orderedStream().limit(2).toList();
        if (providers.size() != 1) throw unsupported();
        return providers.getFirst();
    }

    private static void demandReceipt(
            Plan plan, InventoryDemandPlanPort.Receipt receipt, Set<String> states) {
        if (receipt == null
                || !plan.scope().equals(receipt.scope())
                || !plan.planNo().equals(receipt.planNo())
                || !plan.planHash().equals(receipt.planHash())
                || !states.contains(receipt.status())) throw conflict();
        var expected =
                plan.branches().stream()
                        .flatMap(b -> b.leaves().stream())
                        .collect(Collectors.toMap(l -> l.leafRef(), l -> l.quantity()));
        if (receipt.lines().size() != expected.size()) throw conflict();
        for (var line : receipt.lines())
            if (!expected.containsKey(line.leafRef())
                    || expected.get(line.leafRef()).compareTo(line.originalQty()) != 0)
                throw conflict();
    }

    private static int billingQuantity(BigDecimal quantity) {
        if (quantity == null || quantity.signum() <= 0 || quantity.stripTrailingZeros().scale() > 6)
            throw unsupported();
        return quantity.stripTrailingZeros().scale() > 0 ? 1 : quantity(quantity);
    }

    private static int quantity(BigDecimal quantity) {
        try {
            int value = quantity.intValueExact();
            if (value <= 0) throw unsupported();
            return value;
        } catch (ArithmeticException invalid) {
            throw unsupported();
        }
    }

    private static void audit(BaseEntity row, Identity identity) {
        row.setTenantNo(identity.tenantNo());
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(LocalDateTime.now());
        row.setCreatedBy(identity.actorNo());
        row.setUpdatedBy(identity.actorNo());
    }

    private static void key(String key) {
        if (key == null || key.isBlank() || key.length() > 128) throw bad();
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw unsupported();
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException unsupported() {
        return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private record Guard(
            Map<String, SkuSnapshot> skus,
            String entityName,
            String buyerNickname,
            boolean buyerConfirm,
            String trafficSource,
            String communityNo,
            int minutes,
            Party party,
            Delivery delivery,
            MerchantQueryPort.DeliveryOrigin deliveryOrigin,
            InvoiceFacts invoice) {}

    /** @param taxClasses 来源行 → 那道主菜的商品课税别 */
    private record InvoiceFacts(Map<String, TaxClass> taxClasses, String defaultTaxType) {
        void freeze(OrdItem item, String sourceLineNo) {
            item.setLineKind(OrdItem.LINE_SKU);
            if (LineInvoiceFacts.goods(item, item.getTitle(), taxClasses.get(sourceLineNo)))
                LineInvoiceFacts.storeDefault(item, defaultTaxType);
        }
    }

    private record DeliveryEvidence(Delivery source, MerchantQueryPort.DeliveryOrigin origin) {}

    private record BoundAllocations(List<Allocation> allocations, List<Object> evidence) {}
}
