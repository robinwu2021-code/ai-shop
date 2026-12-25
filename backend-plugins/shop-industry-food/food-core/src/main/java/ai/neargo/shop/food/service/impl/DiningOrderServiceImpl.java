package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.food.service.support.PriceFactsReuse;
import ai.neargo.shop.food.service.support.PickupReceipts;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.ManualDiscounts;
import ai.neargo.shop.food.service.support.UncookedReturns;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.policy.OrderLineDisplay;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.food.service.DiningOrderAuthorityService;
import ai.neargo.shop.food.policy.UnbilledBatchPolicy;
import ai.neargo.shop.food.policy.DishNames;
import ai.neargo.shop.food.service.support.BatchStock;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.service.support.PrepayTableOccupancy;
import ai.neargo.shop.food.spi.DiningOrderPlaced;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.CancelDiningOrderReq;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CreateDiningOrderReq;
import ai.neargo.shop.food.dto.CreateStaffDiningOrderReq;
import ai.neargo.shop.food.dto.DiningBatchItemVO;
import ai.neargo.shop.food.dto.DiningIdentityContracts.StaffPartyReq;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.dto.DiningPlaceAuthority;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.KitchenContracts.FrozenRoutes;
import ai.neargo.shop.food.dto.SalesQuotaClaimSource;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.dto.UnpaidPickupVO;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbCheckCart;
import ai.neargo.shop.food.entity.FnbCoreLineAllocation;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbStorePolicy;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.policy.DiningPricingSourcePolicy;
import ai.neargo.shop.food.policy.ServiceCalendarPolicy;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.food.service.DiningIdentityService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.DiningPricingFactsService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.SalesQuotaClaimService;
import ai.neargo.shop.food.lifecycle.ServiceSlotLifecycle;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.trade.IndustryOrderCompositionFacts;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Result;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.LineVO;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Snapshot;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Durable FOOD intent -> original core order -> immutable source allocation. No financial state is
 * invented.
 */
public class DiningOrderServiceImpl implements DiningOrderService {
    private static final Logger log = LoggerFactory.getLogger(DiningOrderServiceImpl.class);
    private StoreOwnershipWritePort ownershipWrites;
    // Embedded host capability only. Standalone preserves its own original transaction contract;
    // its relink evidence stays incomplete when this capability is absent.
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOwnershipWrites(StoreOwnershipWritePort ownershipWrites) { this.ownershipWrites = ownershipWrites; }

    private final CheckCartService carts;
    private final KitchenTaskService kitchen;
    private final OutboxPublisher publisher;
    private final DiningPricingFactsService facts;
    private final StoreOperationService policies;
    private final SalesQuotaClaimService quotas;
    private final CheckCartMapper cartRows;
    private final StorePolicyMapper policyRows;
    private final OrderBatchMapper batches;
    private final CoreOrderBindingMapper bindings;
    private final OrderLineMapper lines;
    private final OrderComponentMapper components;
    private final OperationReceiptMapper actions;
    private final CoreLineAllocationMapper allocations;
    private final Supplier<IndustryOrderPort> orders;
    private final Supplier<PricingCheckoutPort> pricing;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate write;
    private CheckBusinessGuardService checkGuard;
    private ServiceSlotLifecycle slots;

    /** 订单改造 V2：这桌正在结帐（已建门店订单、收款中）时不再加菜，结帐取消后照常 */
    private ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper checkouts;

    /** 制作任务在行业库，读出品状态用 */
    private FoodIndustryOperationsMapper industry;
    private ReturnItemMapper returnItems;

    /** 没进厨房就退掉的菜要显示成已退，不再是待制作。 */
    @Autowired(required = false)
    public void setReturnItems(ReturnItemMapper returnItems) {
        this.returnItems = returnItems;
    }

    @Autowired(required = false)
    public void setKitchenView(FoodIndustryOperationsMapper industry) {
        this.industry = industry;
    }

    private BatchStock stock;
    private DiningOrderAuthorityService authority;

    /** 缺货时按物料找菜名 */
    @Autowired(required = false)
    public void orderAuthority(@Lazy DiningOrderAuthorityService authority) {
        this.authority = authority;
    }

    /** 不建零售单的批次由它占库存；没装配时这种批次不占 */
    @Autowired(required = false)
    public void batchStock(BatchStock stock) {
        this.stock = stock;
    }

    private DiningPostpayCheckout checkoutDue;
    private boolean takeawayPostpay;

    /**
     * 店员后付外带。
     *
     * @param open 能不能下新单；默认关，零售能收餐饮外带的款之后才开。已有的单不受它影响
     */
    public DiningOrderServiceImpl withTakeawayPostpay(DiningPostpayCheckout checkout, boolean open) {
        this.checkoutDue = checkout;
        this.takeawayPostpay = open;
        return this;
    }

    private boolean prepayComposition;
    private ManualDiscounts discounts;

    /** 先付单的人工折扣：核销店长授权单、记操作记录；没装配时带折扣的报价一律不收 */
    public DiningOrderServiceImpl withManualDiscounts(ManualDiscounts discounts) {
        this.discounts = discounts;
        return this;
    }

    /**
     * 先付单带套餐与收费加料。
     *
     * @param open 能不能下新单；默认关，零售的先付建单放行之后才开。已有的单不受它影响
     */
    public DiningOrderServiceImpl withPrepayComposition(boolean open) {
        prepayComposition = open;
        return this;
    }

    @Autowired(required = false)
    public void setCheckoutGuard(ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper checkouts) {
        this.checkouts = checkouts;
    }

    @Autowired(required = false)
    public void businessLifecycles(
            @Lazy CheckBusinessGuardService checkGuard, @Lazy ServiceSlotLifecycle slots) {
        this.checkGuard = checkGuard;
        this.slots = slots;
    }

    /** 只读不锁：下单的事务不拿预点单的锁，和预点单那边的排队交给 {@link #admit} 的短事务。 */
    private void mutable(FnbOrderBatch batch) {
        if (batch.getCheckNo() != null && checkGuard != null)
            checkGuard.assertMutableNow(batch.getEntityNo(), batch.getStoreNo(), batch.getCheckNo());
    }

    public DiningOrderServiceImpl(
            CheckCartService carts,
            DiningPricingFactsService facts,
            StoreOperationService policies,
            SalesQuotaClaimService quotas,
            CheckCartMapper cartRows,
            StorePolicyMapper policyRows,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            Supplier<IndustryOrderPort> orders,
            Supplier<PricingCheckoutPort> pricing,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager) {
        this(
                carts,
                facts,
                policies,
                quotas,
                cartRows,
                policyRows,
                batches,
                bindings,
                lines,
                allocations,
                orders,
                pricing,
                json,
                clock,
                manager,
                null);
    }

    public DiningOrderServiceImpl(
            CheckCartService carts,
            DiningPricingFactsService facts,
            StoreOperationService policies,
            SalesQuotaClaimService quotas,
            CheckCartMapper cartRows,
            StorePolicyMapper policyRows,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            Supplier<IndustryOrderPort> orders,
            Supplier<PricingCheckoutPort> pricing,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager,
            KitchenTaskService kitchen) {
        this(
                carts,
                facts,
                policies,
                quotas,
                cartRows,
                policyRows,
                batches,
                bindings,
                lines,
                allocations,
                orders,
                pricing,
                json,
                clock,
                manager,
                kitchen,
                null);
    }

    public DiningOrderServiceImpl(
            CheckCartService carts,
            DiningPricingFactsService facts,
            StoreOperationService policies,
            SalesQuotaClaimService quotas,
            CheckCartMapper cartRows,
            StorePolicyMapper policyRows,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            Supplier<IndustryOrderPort> orders,
            Supplier<PricingCheckoutPort> pricing,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager,
            KitchenTaskService kitchen,
            OutboxPublisher publisher) {
        this(
                carts,
                facts,
                policies,
                quotas,
                cartRows,
                policyRows,
                batches,
                bindings,
                lines,
                allocations,
                orders,
                pricing,
                json,
                clock,
                manager,
                kitchen,
                publisher,
                null);
    }

    public DiningOrderServiceImpl(
            CheckCartService carts,
            DiningPricingFactsService facts,
            StoreOperationService policies,
            SalesQuotaClaimService quotas,
            CheckCartMapper cartRows,
            StorePolicyMapper policyRows,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            Supplier<IndustryOrderPort> orders,
            Supplier<PricingCheckoutPort> pricing,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager,
            KitchenTaskService kitchen,
            OutboxPublisher publisher,
            OrderComponentMapper components) {
        this(
                carts,
                facts,
                policies,
                quotas,
                cartRows,
                policyRows,
                batches,
                bindings,
                lines,
                allocations,
                orders,
                pricing,
                json,
                clock,
                manager,
                kitchen,
                publisher,
                components,
                null);
    }

    public DiningOrderServiceImpl(
            CheckCartService carts,
            DiningPricingFactsService facts,
            StoreOperationService policies,
            SalesQuotaClaimService quotas,
            CheckCartMapper cartRows,
            StorePolicyMapper policyRows,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            Supplier<IndustryOrderPort> orders,
            Supplier<PricingCheckoutPort> pricing,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager,
            KitchenTaskService kitchen,
            OutboxPublisher publisher,
            OrderComponentMapper components,
            OperationReceiptMapper actions) {
        this.actions = actions;
        this.components = components;
        this.kitchen = kitchen;
        this.publisher = publisher;
        this.carts = carts;
        this.facts = facts;
        this.policies = policies;
        this.quotas = quotas;
        this.cartRows = cartRows;
        this.policyRows = policyRows;
        this.batches = batches;
        this.bindings = bindings;
        this.lines = lines;
        this.allocations = allocations;
        this.orders = orders;
        this.pricing = pricing;
        this.json = json;
        this.clock = clock;
        this.write = new TransactionTemplate(manager);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    private record Frozen(
            int schema,
            DiningPriceFacts facts,
            QuoteVO quote,
            StoreOperationPolicyResultVO policy,
            FrozenRoutes kitchenRoutes,
            Plan inventoryPlan,
            String tableNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String note,
            @JsonInclude(JsonInclude.Include.NON_NULL) String partyName,
            @JsonInclude(JsonInclude.Include.NON_NULL) ManagerGrantPort.Approval discountApproval) {
        /** 这单的人工折扣是谁授权的；操作人自己能改价时就是他，没有授权单号 */
        Frozen withDiscountApproval(ManagerGrantPort.Approval approval) {
            return new Frozen(schema, facts, quote, policy, kitchenRoutes, inventoryPlan, tableNo, note, partyName,
                    approval);
        }

        Frozen withInventory(Plan plan) {
            return new Frozen(schema, facts, quote, policy, kitchenRoutes, plan, tableNo, note, partyName,
                    discountApproval);
        }

        private Frozen(
                int schema,
                DiningPriceFacts facts,
                QuoteVO quote,
                StoreOperationPolicyResultVO policy,
                FrozenRoutes routes) {
            this(schema, facts, quote, policy, routes, null, null, null, null, null);
        }

        /** 先付堂食没有预点单，桌号冻结在这里，也写到批次的桌号列（TDD-餐饮先付堂食 §2.1）。 */
        private Frozen(
                int schema,
                DiningPriceFacts facts,
                QuoteVO quote,
                StoreOperationPolicyResultVO policy,
                FrozenRoutes routes,
                String tableNo,
                String note,
                String partyName) {
            this(schema, facts, quote, policy, routes, null, tableNo, note, partyName, null);
        }
    }

    private static final List<String> STAFF_SOURCES = List.of("POS", "WAITER");

    /** 后付桌上那辆整桌共用的车：同桌顾客和店员谁都能送，这一批记送的人（TDD-餐饮后付桌共用购物车谁都能送）。 */
    private static boolean sharedCheckCart(FnbCheckCart cart, String payMode) {
        return "POSTPAY".equals(payMode) && cart.getCheckNo() != null && "DINE_IN".equals(cart.getFulfillment());
    }

    /** 店员送的批次。共用车的来源是建车那一方的，要看是谁送的。 */
    private static boolean placedByStaff(FnbOrderBatch batch) {
        return "MERCHANT".equals(batch.getActorRealm())
                && (STAFF_SOURCES.contains(batch.getSource())
                        || batch.getCheckNo() != null && "DINE_IN".equals(batch.getFulfillment()));
    }

    @Override
    public DiningOrderBatchVO staffPlace(
            String entity, String store, String actor, CreateStaffDiningOrderReq req, String key,
            DiningPlaceAuthority authority) {
        return PriceFactsReuse.during(() -> placeStaff(entity, store, actor, req, key, authority));
    }

    private DiningOrderBatchVO placeStaff(
            String entity, String store, String actor, CreateStaffDiningOrderReq req, String key,
            DiningPlaceAuthority authority) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.replayKey(key);
        if (req == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (req.buyerNo() != null && req.partyNo() != null)
            throw BizException.of(ErrorCode.BAD_REQUEST);
        // 顾客与代客方都没给：散客，下面核对过购物车之后由服务端建一个代客方；先付的钱由店员当面收
        final boolean anonymous = req.buyerNo() == null && req.partyNo() == null;
        if (!anonymous) CartInputPolicy.key(req.buyerNo() == null ? req.partyNo() : req.buyerNo());
        request(req.order());
        // 员工代客先付收堂食与外带，都不挂预点单；堂食桌号可不选，外带与后付不收桌号
        final boolean prepay = "PREPAY".equals(req.payMode());
        if (!List.of("POSTPAY", "PREPAY").contains(req.payMode()) || publisher == null || kitchen == null)
            throw unsupported();
        if (req.tableNo() != null) {
            if (!prepay) throw BizException.of(ErrorCode.BAD_REQUEST);
            CartInputPolicy.key(req.tableNo());
        }
        var authorizedResult = carts.getCart(entity, store, req.cartNo());
        if (authorizedResult == null || authorizedResult.cart() == null) throw missing();
        var authorized = authorizedResult.cart();
        if (!store.equals(authorized.storeNo())) throw missing();
        var cart = sql(() -> cart(store, req.cartNo(), false));
        if (!entity.equals(cart.getEntityNo())) throw missing();
        final boolean shared = sharedCheckCart(cart, req.payMode());
        if (!shared && !STAFF_SOURCES.contains(cart.getOrderSource())
                || !List.of("PICKUP", "DINE_IN", "DELIVERY").contains(cart.getFulfillment())
                || "DINE_IN".equals(cart.getFulfillment()) && cart.getCheckNo() == null && !prepay
                || prepay && ("DELIVERY".equals(cart.getFulfillment()) || cart.getCheckNo() != null)
                || !shared && cart.getBuyerNo() != null && !Objects.equals(req.buyerNo(), cart.getBuyerNo())
                || req.partyNo() != null
                        && (!req.partyNo().equals(cart.getSessionNo())
                                || cart.getBuyerNo() != null)) throw unsupported();
        if (req.tableNo() != null && !"DINE_IN".equals(cart.getFulfillment()))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        final boolean pickup = "PICKUP".equals(cart.getFulfillment());
        if (anonymous && (!prepay && !"DINE_IN".equals(cart.getFulfillment()) && !(pickup && takeawayPostpay)
                || !shared && cart.getSessionNo() != null)) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (req.partyName() != null && (!anonymous || cart.getCheckNo() != null))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        // 店员的外带车：零售能收后付外带的钱之前（开关关着）只收先付
        if (pickup && !prepay && !takeawayPostpay && cart.getSessionNo() == null) throw unsupported();
        String requestKey =
                PricingSnapshotHash.of(List.of("FOOD_STAFF_PLACEMENT_KEY_V1", actor, key));
        String hash =
                PricingSnapshotHash.of(
                        List.of("FOOD_STAFF_PLACEMENT_REQUEST_V1", entity, store, actor, req));
        var existing = sql(() -> byKey(entity, store, requestKey));
        FnbOrderBatch batch;
        if (existing != null) {
            replay(existing, hash, req.buyerNo(), req.cartNo());
            // 重放时零售可能不再来要清单，不接着用
            PriceFactsReuse.stop();
            if (!actor.equals(existing.getOperatorNo())
                    || !"MERCHANT".equals(existing.getActorRealm())) {
                throw conflict();
            }
            batch = existing;
        } else {
            if (checkouts != null && cart.getCheckNo() != null
                    && sql(() -> checkouts.activeCheckoutCount(entity, cart.getCheckNo())) != 0)
                throw conflict();
            if ("DINE_IN".equals(cart.getFulfillment()) && cart.getCheckNo() != null)
                carts.requireDiningRoomCart(entity, store, req.cartNo());
            var source = source(req.cartNo(), req.version());
            var evidence = facts.staff(entity, store, req.cartNo(), req.version());
            saleableUnits(evidence, req.payMode());
            var projection =
                    DiningPricingSourcePolicy.project(
                            evidence, new Scope("MAIN", entity, store), source, null);
            IndustryOrderCompositionFacts.require(
                    projection, IndustryOrderPort.Mode.valueOf(req.payMode()));
            var scope = new Scope("MAIN", entity, store);
            var quote = confirmed(
                    () -> pricing().revalidateStaff(scope, actor, source, req.quoteNo(), req.confirmationDigest()),
                    () -> pricing().getStaff(scope, actor, source, req.quoteNo()));
            if (!quote.sourceHash().equals(projection.prices().sourceSnapshotHash()))
                throw conflict();
            if (!prepay) undiscounted(quote);
            var policy = policies.getPolicy(entity, store, new GetPolicyQuery(clock.instant()));
            // 门店付法管堂食和外送；店员代下的外带每张单自己选
            if (!(pickup && (prepay || takeawayPostpay)) && !req.payMode().equals(policy.payPolicy())) throw conflict();
            if (prepay && "DINE_IN".equals(cart.getFulfillment())
                    && (!policy.capabilities().contains(StoreTradingOptions.PREPAY_DINE_IN)
                    || req.tableNo() != null && !carts.activeTable(entity, store, req.tableNo())))
                throw unsupported();
            if (prepay) requireReady(entity, store, req.tableNo());
            var routes = routes(entity, store, evidence.payload());
            if (quote.manual() != null && discounts == null) throw unsupported();
            batch =
                    staged(cart, req.version(), actor, key, () -> {
                        // 授权单用过就没了，所以锁住车再核销：车被别人动过就先被挡下
                        var approval = quote.manual() == null ? null
                                : discounts.approvePlacement(entity, store, quote, authority, requestKey);
                        // 代客方在它自己的事务里建、按本次送单的键幂等；只记在批次上，不写回购物车，所以已确认的报价不变
                        return new Placing(approval, anonymous
                                ? tableParty(entity, store, actor, cart.getCheckNo(), req.partyName(), requestKey)
                                : req.partyNo());
                    }, placing -> prepare(
                                                            cart,
                                                            req.order(),
                                                            requestKey,
                                                            hash,
                                                            actor,
                                                            req.buyerNo(),
                                                            placing.party(),
                                                            "MERCHANT",
                                                            new Frozen(
                                                                    2, evidence, quote, policy,
                                                                    routes, req.tableNo(), req.note(),
                                                                    req.partyName())
                                                                    .withDiscountApproval(placing.approval())));
        }
        if (LOST.contains(batch.getStatus())) return view(batch, null);
        if (FnbReturn.CANCEL_PENDING.equals(batch.getStatus()))
            return recoverOriginal(entity, store, batch.getBatchNo());
        if (binding(batch) != null) {
            if (!prepaid(batch)) return currentStaff(batch);
            return view(reload(batch), prepayRetail(batch, binding(batch)));
        }
        reserveQuota(batch);
        admit(batch);
        var command =
                new Command(
                        identity(batch, batch.getOperatorNo()),
                        source(batch.getCartNo(), batch.getCartVersion()),
                        null,
                        batch.getQuoteRef(),
                        batch.getQuoteHash(),
                        IndustryOrderPort.Mode.valueOf(batch.getPayMode()),
                        null)
                        .withManualApprovedBy(discountApprover(batch));
        if (deferred(batch)) {
            if (!"ACCEPTED".equals(batch.getStatus())) {
                PriceFactsReuse.renew();
                holdStock(batch, command);
                bind(batch, null);
            }
            return view(reload(batch), null);
        }
        final boolean sole = launch(batch);
        if (!sole && LOST.contains(reload(batch).getStatus())) return view(reload(batch), null);
        final Result result;
        try {
            result =
                    "PICKUP".equals(batch.getFulfillment())
                            ? orders().placeForStore(command, batch.getBatchNo())
                            : orders().placeForService(
                                            command,
                                            batch.getBatchNo(),
                                            "DINE_IN".equals(batch.getFulfillment())
                                                    ? Fulfillments.DINE_IN
                                                    : Fulfillments.MERCHANT_DELIVERY,
                                            true);
        } catch (RuntimeException failure) {
            throw unplaced(batch, command, sole, failure);
        }
        if (!committed(result) || !prepaid(batch) && !unpaidReady(result)) {
            unknown(batch, true);
            return view(reload(batch), result);
        }
        bind(batch, result);
        return view(reload(batch), result);
    }

    /** 从批次里读，重送和补做填的都是第一次授权的那个人 */
    private String discountApprover(FnbOrderBatch batch) {
        var approval = json.readValue(batch.getFrozenRequest(), Frozen.class).discountApproval();
        return approval == null ? null : approval.approverNo();
    }

    @Override
    public DiningOrderBatchVO staffCancel(
            String entity,
            String store,
            String actor,
            String number,
            CancelDiningOrderReq request,
            String key) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(number);
        CartInputPolicy.replayKey(key);
        if (actions == null) throw unsupported();
        if (request == null
                || request.version() == null
                || request.version() < 0
                || request.reason() == null
                || request.reason().isBlank()
                || request.reason().length() > 255) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String requestNo =
                PricingSnapshotHash.of(List.of("FOOD_CANCEL_KEY_V1", entity, store, key));
        String hash =
                PricingSnapshotHash.of(
                        List.of("FOOD_CANCEL_REQUEST_V1", entity, store, actor, number, request));
        var original = scopedBatch(entity, store, number);
        if (prepaid(original) && original.getCheckNo() == null) {
            // 先付堂食与外带（第 3b 步）：没付的单先让零售取消；版本照样核对，重放时已撤的原样返回
            if (!"CANCELLED".equals(original.getStatus()) && !request.version().equals(original.getVersion()))
                throw conflict();
            return cancelUnpaidPrepay(original, actor, retailReason(request.reason()));
        }
        sql(
                () ->
                        write.execute(
                                tx -> {
                                    storePolicy(entity, store);
                                    lockBatch(original);
                                    var batch = reload(original);
                                    var prior = cancellation(batch);
                                    if (prior != null) {
                                        if (!requestNo.equals(prior.getRequestNo())
                                                || !hash.equals(prior.getRequestHash())
                                                || !actor.equals(prior.getOperatorNo()))
                                            throw conflict();
                                        return null;
                                    }
                                    if (!"POSTPAY".equals(batch.getPayMode())
                                            || !placedByStaff(batch)
                                            || !List.of("PICKUP", "DINE_IN", "DELIVERY")
                                                    .contains(batch.getFulfillment())
                                            || !List.of("PREPARED", "PLACING", "UNKNOWN")
                                                    .contains(batch.getStatus())
                                            || binding(batch) != null
                                            || !request.version().equals(batch.getVersion()))
                                        throw conflict();
                                    var audit = new FnbOperationReceipt();
                                    stamp(audit, entity, actor);
                                    audit.setEntityNo(entity);
                                    audit.setOperationNo(BizKey.next("FACT"));
                                    audit.setStoreNo(store);
                                    audit.setObjectType("ORDER_BATCH");
                                    audit.setObjectNo(number);
                                    audit.setAction("CANCEL_PLACEMENT");
                                    audit.setOperatorNo(actor);
                                    audit.setRequestNo(requestNo);
                                    audit.setReason(request.reason());
                                    audit.setRequestHash(hash);
                                    audit.setResultHash(batch.getQuoteHash());
                                    if (actions.insert(audit) != 1) throw conflict();
                                    batch.setStatus(FnbReturn.CANCEL_PENDING);
                                    batch.setUpdatedBy(actor);
                                    if (batches.updateById(batch) != 1) throw conflict();
                                    return null;
                                }));
        var current = reload(original);
        return "CANCELLED".equals(current.getStatus())
                ? view(current, null)
                : recoverOriginal(entity, store, number);
    }

    @Override
    public Snapshot authorizeCancellation(Command command, String key, String fulfillment) {
        outside();
        CartInputPolicy.key(key);
        if (command == null || command.identity() == null || command.source() == null)
            throw unsupported();
        var identity = command.identity();
        if (!"MAIN".equals(identity.tenantNo())) throw unsupported();
        var batch = scopedBatch(identity.entityNo(), identity.storeNo(), key);
        if (!"POSTPAY".equals(batch.getPayMode())
                || !FnbReturn.CANCEL_PENDING.equals(batch.getStatus())
                || cancellation(batch) == null
                || binding(batch) != null
                || !placedByStaff(batch)
                || !List.of("PICKUP", "DINE_IN", "DELIVERY").contains(batch.getFulfillment()))
            throw unsupported();
        var expected =
                new Command(
                        identity(batch, batch.getOperatorNo()),
                        source(batch.getCartNo(), batch.getCartVersion()),
                        null,
                        batch.getQuoteRef(),
                        batch.getQuoteHash(),
                        IndustryOrderPort.Mode.POSTPAY,
                        null);
        String originalFulfillment =
                "DINE_IN".equals(batch.getFulfillment())
                        ? Fulfillments.DINE_IN
                        : "DELIVERY".equals(batch.getFulfillment())
                                ? Fulfillments.MERCHANT_DELIVERY
                                : Fulfillments.STORE_PICKUP;
        if (!expected.equals(command) || !originalFulfillment.equals(fulfillment)) throw conflict();
        var frozen = json.readValue(batch.getFrozenRequest(), Frozen.class);
        if (frozen == null
                || frozen.schema() != 2
                || frozen.facts() == null
                || frozen.facts().payload() == null
                || frozen.quote() == null
                || frozen.facts().payload().cart() == null) throw unsupported();
        var cart = frozen.facts().payload().cart();
        if (!batch.getCartNo().equals(cart.cartNo())
                || !batch.getStoreNo().equals(cart.storeNo())
                || !batch.getEntityNo().equals(frozen.facts().payload().entityNo())
                || !batch.getSource().equals(cart.orderSource())
                || !batch.getFulfillment().equals(cart.fulfillment())
                || !Objects.equals(batch.getCartVersion(), cart.version())
                || !batch.getQuoteRef().equals(frozen.quote().quoteNo())
                || !batch.getQuoteHash().equals(frozen.quote().confirmationDigest())
                || batch.getCartVersion() != frozen.quote().sourceVersion()) throw conflict();
        var projection =
                DiningPricingSourcePolicy.project(
                        frozen.facts(),
                        new Scope("MAIN", batch.getEntityNo(), batch.getStoreNo()),
                        command.source(),
                        null);
        if (!frozen.quote().sourceHash().equals(projection.prices().sourceSnapshotHash()))
            throw conflict();
        return projection;
    }

    private FnbOrderBatch scopedBatch(String entity, String store, String number) {
        var row =
                sql(
                        () ->
                                batches.selectOne(
                                        Wrappers.<FnbOrderBatch>lambdaQuery()
                                                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                                                .eq(FnbOrderBatch::getEntityNo, entity)
                                                .eq(FnbOrderBatch::getStoreNo, store)
                                                .eq(FnbOrderBatch::getBatchNo, number)));
        if (row == null) throw missing();
        return row;
    }

    private FnbOperationReceipt cancellation(FnbOrderBatch batch) {
        if (actions == null) return null;
        return sql(
                () ->
                        actions.selectOne(
                                Wrappers.<FnbOperationReceipt>lambdaQuery()
                                        .eq(FnbOperationReceipt::getTenantNo, "MAIN")
                                        .eq(FnbOperationReceipt::getEntityNo, batch.getEntityNo())
                                        .eq(FnbOperationReceipt::getStoreNo, batch.getStoreNo())
                                        .eq(FnbOperationReceipt::getObjectType, "ORDER_BATCH")
                                        .eq(FnbOperationReceipt::getObjectNo, batch.getBatchNo())
                                        .eq(FnbOperationReceipt::getAction, "CANCEL_PLACEMENT")));
    }

    private Result cancelPending(FnbOrderBatch original) {
        var audit = cancellation(original);
        if (audit == null
                || !"MERCHANT".equals(original.getActorRealm())
                || !"POSTPAY".equals(original.getPayMode())) throw unsupported();
        var command =
                new Command(
                        identity(original, original.getOperatorNo()),
                        source(original.getCartNo(), original.getCartVersion()),
                        null,
                        original.getQuoteRef(),
                        original.getQuoteHash(),
                        IndustryOrderPort.Mode.POSTPAY,
                        null);
        try {
            return orders().cancelForStore(
                            command,
                            original.getBatchNo(),
                            fulfillment(original));
        } catch (BizException failure) {
            if (failure.errorCode() != ErrorCode.CONFLICT) throw failure;
            // A committed original won the race. Never cancel an accepted service debt or invent a
            // release.
            var current = orders().queryForStore(command.identity(), original.getBatchNo());
            if (!committed(current) || !unpaidReady(current)) throw failure;
            sql(
                    () ->
                            write.execute(
                                    tx -> {
                                        storePolicy(original.getEntityNo(), original.getStoreNo());
                                        lockBatch(original);
                                        var locked = reload(original);
                                        if (!FnbReturn.CANCEL_PENDING.equals(locked.getStatus()))
                                            return null;
                                        var rejected = new FnbOperationReceipt();
                                        stamp(
                                                rejected,
                                                locked.getEntityNo(),
                                                audit.getOperatorNo());
                                        rejected.setEntityNo(locked.getEntityNo());
                                        rejected.setOperationNo(BizKey.next("FACT"));
                                        rejected.setStoreNo(locked.getStoreNo());
                                        rejected.setObjectType("ORDER_BATCH");
                                        rejected.setObjectNo(locked.getBatchNo());
                                        rejected.setAction("REJECT_CANCEL_PLACEMENT");
                                        rejected.setOperatorNo(audit.getOperatorNo());
                                        rejected.setRequestNo(audit.getRequestNo());
                                        rejected.setReason(
                                                "Original order already committed; use business"
                                                        + " returns");
                                        rejected.setRequestHash(audit.getRequestHash());
                                        rejected.setResultHash(current.orderNo());
                                        if (actions.insert(rejected) != 1) throw conflict();
                                        locked.setStatus("UNKNOWN");
                                        locked.setUpdatedBy(audit.getOperatorNo());
                                        if (batches.updateById(locked) != 1) throw conflict();
                                        return null;
                                    }));
            return current;
        }
    }

    private DiningOrderBatchVO currentStaff(FnbOrderBatch original) {
        var core =
                orders().queryForStore(
                                identity(original, original.getOperatorNo()),
                                original.getBatchNo());
        if (committed(core) && unpaidReady(core)) bind(original, core);
        return view(reload(original), core);
    }

    /**
     * 后付的活动、券、人工折扣都在整桌结帐时算一次，点菜的报价带了就拒，免得折两次
     * （零售-先付单用活动券与整单折扣 §4 第 2 项）。不建点菜单时请求到不了零售，只能在这里拒。
     */
    private static void undiscounted(QuoteVO quote) {
        if (quote.manual() != null || quote.discounts() != null) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private void saleableUnits(DiningPriceFacts evidence, String mode) {
        if (evidence == null
                || evidence.payload() == null
                || evidence.payload().units() == null
                || evidence.payload().units().isEmpty()
                || evidence.payload().units().stream()
                        .anyMatch(
                                u ->
                                        (!"MAIN".equals(u.kind())
                                                        && (!"POSTPAY".equals(mode) && !prepayComposition
                                                                || components == null))
                                                || u.componentRef() == null
                                                || !u.componentRef().matches("[0-9a-f]{64}")
                                                || u.quantity() == null
                                                || u.quantity().signum() <= 0
                                                || u.quantity().stripTrailingZeros().scale() > 6))
            throw unsupported();
    }

    @Override
    public DiningOrderBatchVO customerPlace(
            String store, CartAccess access, CreateDiningOrderReq req, String key) {
        return PriceFactsReuse.during(() -> placeCustomer(store, access, req, key));
    }

    private DiningOrderBatchVO placeCustomer(
            String store, CartAccess access, CreateDiningOrderReq req, String key) {
        outside();
        request(req);
        CartInputPolicy.key(store);
        CartInputPolicy.replayKey(key);
        buyer(access);
        var authorized = carts.customerGetCart(req.cartNo(), access).cart();
        if (!store.equals(authorized.storeNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        var cart = sql(() -> cart(store, req.cartNo(), false));
        // 先付桌车是同桌共用的：谁提交谁付，提交人要登录，不必是建车的人（TDD-餐饮先付堂食 §2.1）。
        String table = "DINE_IN".equals(cart.getFulfillment()) && cart.getCheckNo() == null
                ? carts.prepayTable(cart.getEntityNo(), store, cart.getCartNo()) : null;
        // 后付桌车也是同桌共用，店员也往里加菜：在座的都能送，不看谁建的；人在不在这张桌单上，上面读车时核对过。
        final boolean shared = sharedCheckCart(cart, req.payMode());
        if (!shared && (table == null ? !Objects.equals(access.buyerNo(), cart.getBuyerNo()) : access.buyerNo() == null)
                || !shared && !List.of("H5", "QR", "KIOSK").contains(cart.getOrderSource())
                || !List.of("PICKUP", "DINE_IN", "DELIVERY").contains(cart.getFulfillment())
                || access.buyerNo() == null && !"POSTPAY".equals(req.payMode()))
            throw unsupported();
        // 后付堂食要挂在开着的台帐上；没开台就在这里拒绝，不留下零售单
        if ("DINE_IN".equals(cart.getFulfillment()) && cart.getCheckNo() == null
                && "POSTPAY".equals(req.payMode()))
            throw unsupported();
        String principal = access.buyerNo() == null ? access.sessionNo() : access.buyerNo();
        if ("POSTPAY".equals(req.payMode()) && (publisher == null || kitchen == null))
            throw unsupported();
        String requestKey =
                PricingSnapshotHash.of(List.of("FOOD_PLACEMENT_KEY_V1", principal, key));
        String hash =
                PricingSnapshotHash.of(List.of("FOOD_PLACEMENT_REQUEST_V1", store, principal, req));
        var existing = sql(() -> byKey(cart.getEntityNo(), store, requestKey));
        FnbOrderBatch batch;
        if (existing != null) {
            replay(existing, hash, access.buyerNo(), req.cartNo());
            // 重放时零售可能不再来要清单，不接着用
            PriceFactsReuse.stop();
            batch = existing;
        } else {
            var source = source(req.cartNo(), req.version());
            var sourceFacts = facts.customer(req.cartNo(), access, req.version());
            saleableUnits(sourceFacts, req.payMode());
            var quote = confirmed(
                    () -> pricing().revalidateCustomer(source, credentials(access), req.quoteNo(),
                            req.confirmationDigest()),
                    () -> pricing().getCustomer(source, credentials(access), req.quoteNo()));
            // 人工折扣只有店员能给
            if (quote.manual() != null) throw BizException.of(ErrorCode.BAD_REQUEST);
            if ("POSTPAY".equals(req.payMode())) undiscounted(quote);
            var projection =
                    DiningPricingSourcePolicy.project(
                            sourceFacts,
                            null,
                            source,
                            subject(access, sourceFacts.payload().cart().sessionNo()));
            IndustryOrderCompositionFacts.require(
                    projection, IndustryOrderPort.Mode.valueOf(req.payMode()));
            if (!quote.sourceHash().equals(projection.prices().sourceSnapshotHash()))
                throw conflict();
            var policy =
                    policies.getPolicy(
                            cart.getEntityNo(), store, new GetPolicyQuery(clock.instant()));
            if (!req.payMode().equals(policy.payPolicy())) throw conflict();
            prepayDineIn(cart, table, req.payMode(), policy);
            requireReady(cart.getEntityNo(), store, table);
            var routes = kitchen == null ? null : routes(cart.getEntityNo(), store, sourceFacts.payload());
            batch =
                    staged(cart, req.version(), principal, key, () -> prepare(
                                                            cart,
                                                            req,
                                                            requestKey,
                                                            hash,
                                                            principal,
                                                            access.buyerNo(),
                                                            // 同桌共用一辆车：记提交的人，不是建车的人
                                                            access.sessionNo(),
                                                            "CONSUMER",
                                                            new Frozen(
                                                                    2,
                                                                    sourceFacts,
                                                                    quote,
                                                                    policy,
                                                                    routes,
                                                                    table,
                                                                    req.note(),
                                                                    null)));
        }
        if (LOST.contains(batch.getStatus())) return view(batch, null);
        if (binding(batch) != null) return current(batch, actor(access));
        reserveQuota(batch);
        admit(batch);
        var command =
                new Command(
                        identity(batch, actor(access)),
                        source(batch.getCartNo(), batch.getCartVersion()),
                        credentials(access),
                        batch.getQuoteRef(),
                        batch.getQuoteHash(),
                        IndustryOrderPort.Mode.valueOf(batch.getPayMode()),
                        "H5");
        if (deferred(batch)) {
            if (!"ACCEPTED".equals(batch.getStatus())) {
                PriceFactsReuse.renew();
                holdStock(batch, command);
                bind(batch, null);
            }
            return view(reload(batch), null);
        }
        final boolean sole = launch(batch);
        if (!sole && LOST.contains(reload(batch).getStatus())) return view(reload(batch), null);
        final Result result;
        try {
            result =
                    "PICKUP".equals(batch.getFulfillment())
                            ? orders().place(command, batch.getBatchNo())
                            : orders().placeForService(
                                            command,
                                            batch.getBatchNo(),
                                            "DINE_IN".equals(batch.getFulfillment())
                                                    ? Fulfillments.DINE_IN
                                                    : Fulfillments.MERCHANT_DELIVERY,
                                            false);
        } catch (RuntimeException failure) {
            // A transport error does not prove the core intent absent. Keep the source and quota
            // frozen for recovery.
            throw unplaced(batch, command, sole, failure);
        }
        if (!committed(result) || "POSTPAY".equals(batch.getPayMode()) && !unpaidReady(result)) {
            unknown(batch, true);
            return view(reload(batch), result);
        }
        bind(batch, result);
        return view(reload(batch), result);
    }

    @Override
    public DiningOrderBatchVO customerGet(CartAccess access, String number) {
        outside();
        buyer(access);
        CartInputPolicy.key(number);
        var batch =
                sql(
                        () ->
                                batches.selectOne(
                                        Wrappers.<FnbOrderBatch>lambdaQuery()
                                                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                                                .eq(FnbOrderBatch::getBatchNo, number)
                                                .eq(
                                                        access.buyerNo() != null,
                                                        FnbOrderBatch::getBuyerNo,
                                                        access.buyerNo())
                                                .eq(
                                                        access.buyerNo() == null,
                                                        FnbOrderBatch::getPartyNo,
                                                        access.sessionNo())));
        if (batch == null) throw missing();
        // 登录的下单人凭买家身份就能看，不靠会过期的扫码会话；别的情形照旧核对车和会话
        if (placedBy(batch, access)) carts.keepSession(access);
        else carts.customerGetCart(batch.getCartNo(), access);
        var seen = current(batch, actor(access));
        return placedBy(batch, access) && prepaid(batch) ? ownPrepay(batch, seen) : seen;
    }

    @Override
    public DiningOrderBatchVO staffGet(String entity, String store, String actor, String number) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(number);
        var batch =
                sql(
                        () ->
                                batches.selectOne(
                                        Wrappers.<FnbOrderBatch>lambdaQuery()
                                                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                                                .eq(FnbOrderBatch::getEntityNo, entity)
                                                .eq(FnbOrderBatch::getStoreNo, store)
                                                .eq(FnbOrderBatch::getBatchNo, number)));
        if (batch == null) throw missing();
        // Original money remains undisclosed until the source-bound core read verifies this staff
        // scope.
        var binding = binding(batch);
        var result =
                binding == null
                        ? null
                        : orders().getForStore(
                                        new Scope("MAIN", entity, store),
                                        actor,
                                        binding.getPaymentRootNo());
        var seen = view(batch, result, staffItems(batch));
        if (result == null || checkoutDue == null || !PickupReceipts.matches(batch)) return seen;
        var due = checkoutDue.pickupDue(batch, result);
        return seen.withPickupPayment(new UnpaidPickupVO.Payment(due.collected(), due.dueMinor(), due.currency(),
                due.pickedUp(), due.writtenOff(), due.settlementNo()));
    }

    @Override
    public DiningOrderBatchVO recoverOriginal(String entity, String store, String number) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(number);
        FnbOrderBatch original =
                sql(
                        () ->
                                batches.selectOne(
                                        Wrappers.<FnbOrderBatch>lambdaQuery()
                                                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                                                .eq(FnbOrderBatch::getEntityNo, entity)
                                                .eq(FnbOrderBatch::getStoreNo, store)
                                                .eq(FnbOrderBatch::getBatchNo, number)));
        if (original == null || original.getFrozenRequest() == null) throw missing();
        CartInputPolicy.key(
                original.getPartyNo() == null ? original.getBuyerNo() : original.getPartyNo());
        if (deferred(original)) {
            // 没有零售订单可查。停在「准备中」说明送厨没走完、端上也没拿到成功：作废并解锁购物车，让人重新送。
            // 店员已经撤的（撤单中）也在这里收场：没有零售订单要取消。
            if (List.of("PREPARED", FnbReturn.CANCEL_PENDING).contains(original.getStatus()))
                voidUnbilled(original, original.getStatus());
            return view(reload(original), null);
        }
        // The original key and persisted buyer/source are authority; recovery never asks for a
        // fresh quote or place.
        Result result =
                FnbReturn.CANCEL_PENDING.equals(original.getStatus())
                                && "MERCHANT".equals(original.getActorRealm())
                        ? cancelPending(original)
                        : retail(original);
        if (result == null) return view(original, null);
        if ("RELEASED".equals(result.status())) {
            if ("MERCHANT".equals(original.getActorRealm())
                    && (!original.getPayMode().equals(result.orderMode())
                            || result.inventoryLifecycleVersion()
                                    != ("POSTPAY".equals(original.getPayMode()) ? 3 : 2))) throw conflict();
            if (!Objects.equals(original.getQuoteRef(), result.quoteNo())
                    || original.getCartVersion() == null
                    || original.getCartVersion() != result.sourceVersion()
                    || result.payAmountMinor() != null
                    || !result.allocations().isEmpty()
                    || result.orderNo() == null
                    || result.subOrderNo() == null) throw conflict();
            FnbOrderBatch cancelled =
                    sql(
                            () ->
                                    write.execute(
                                            tx -> {
                                                storePolicy(entity, store);
                                                lockBatch(original);
                                                FnbOrderBatch locked = reload(original);
                                                if (binding(locked) != null) throw conflict();
                                                if ("CANCELLED".equals(locked.getStatus()))
                                                    return locked;
                                                if (!List.of(
                                                                "PREPARED",
                                                                "PLACING",
                                                                "UNKNOWN",
                                                                FnbReturn.CANCEL_PENDING)
                                                        .contains(locked.getStatus())) {
                                                    throw conflict();
                                                }
                                                mutable(locked);
                                                if (slots != null)
                                                    slots.releaseOrder(
                                                            entity,
                                                            store,
                                                            locked.getOperatorNo(),
                                                            number);
                                                locked.setStatus("CANCELLED");
                                                locked.setUpdatedBy("SYSTEM");
                                                if (batches.updateById(locked) != 1)
                                                    throw conflict();
                                                return locked;
                                            }));
            // 作废提交之后再放限量（限量自己的事务）；没放成由补做按批次状态释放。
            sql(() -> write.execute(tx -> quotas.release(entity, store, number)));
            // 批次作废了，车退回「开着」可以继续改；没调成由超时补做兜底。
            carts.reopenPlacement(entity, store, original.getCartNo(), "SYSTEM");
            return view(cancelled, result);
        }
        if (committed(result)
                && (!"POSTPAY".equals(original.getPayMode()) || unpaidReady(result))) {
            bind(original, result);
        }
        return view(reload(original), result);
    }

    private FnbOrderBatch prepare(
            FnbCheckCart original,
            CreateDiningOrderReq req,
            String key,
            String hash,
            String actor,
            String buyer,
            String party,
            String realm,
            Frozen frozen) {
        if (ownershipWrites != null) ownershipWrites.lockAndCheck("MAIN", original.getEntityNo(), original.getStoreNo());
        var currentPolicy = storePolicy(original.getEntityNo(), original.getStoreNo());
        if (original.getCheckNo() != null && checkGuard != null)
            checkGuard.assertMutableNow(
                    original.getEntityNo(), original.getStoreNo(), original.getCheckNo());
        if (!frozen.policy().policyNo().equals(currentPolicy.getPolicyNo())
                || currentPolicy.getVersion() == null
                || frozen.policy().version() != currentPolicy.getVersion()) {
            throw conflict();
        }
        // 车已经由购物车服务锁成「提交中」（见 staged）；这里只读，不锁别的模块的行。
        var cart = cart(original.getStoreNo(), original.getCartNo(), false);
        var replay = byKey(original.getEntityNo(), original.getStoreNo(), key);
        if (replay != null) {
            replay(replay, hash, buyer, req.cartNo());
            if (!actor.equals(replay.getOperatorNo()) || !realm.equals(replay.getActorRealm()))
                throw conflict();
            return replay;
        }
        if (!PLACEABLE.contains(cart.getStatus())
                || !Objects.equals(cart.getVersion(), req.version())
                || cartRows.activePlacementCount(cart.getEntityNo(), cart.getCartNo()) != 0)
            throw conflict();
        var batch = new FnbOrderBatch();
        stamp(batch, cart.getEntityNo(), actor);
        batch.setEntityNo(cart.getEntityNo());
        batch.setBatchNo(BizKey.next("FBAT"));
        batch.setStoreNo(cart.getStoreNo());
        batch.setCheckNo(cart.getCheckNo());
        batch.setTableNo(frozen.tableNo());
        batch.setRequestKey(key);
        batch.setRequestHash(hash);
        batch.setSource(cart.getOrderSource());
        batch.setBuyerNo(buyer);
        batch.setOperatorNo(actor);
        if (buyer == null) {
            CartInputPolicy.key(party);
            batch.setPartyNo(party);
        }
        batch.setScheduledAt(cart.getScheduledAt());
        batch.setStatus("PREPARED");
        batch.setFrozenRequest(json.writeValueAsString(frozen));
        batch.setCartNo(cart.getCartNo());
        batch.setCartVersion(req.version());
        batch.setQuoteRef(req.quoteNo());
        batch.setQuoteHash(req.confirmationDigest());
        batch.setBusinessDate(ServiceCalendarPolicy.businessDate(clock.instant(), frozen.policy()));
        batch.setPolicyNo(frozen.policy().policyNo());
        batch.setFulfillment(cart.getFulfillment());
        batch.setPayMode(req.payMode());
        batch.setActorRealm(realm);
        // 限量在批次提交之后由限量自己的事务占（见 reserveQuota），占到了再把引用补写回来。
        batch.setQuotaClaimRefs("[]");
        batches.insert(batch);
        return batch;
    }

    /** 把报价里这一行的钱记到批次行：应收含加料与套餐内容；单价取主菜，除不尽（称重等）就不记。 */
    private static void price(FnbOrderLine line, QuoteVO quote) {
        var priced = quote == null ? List.<LineVO>of()
                : quote.lines().stream().filter(row -> line.getSourceLineRef().equals(row.sourceLineNo())).toList();
        if (priced.isEmpty()) return;
        line.setCurrency(quote.currency());
        line.setReceivableAmount(priced.stream().mapToLong(LineVO::receivableMinor).reduce(0, Math::addExact));
        long goods = priced.stream().filter(row -> "MAIN".equals(row.kind()))
                .mapToLong(LineVO::goodsMinor).reduce(0, Math::addExact);
        var unit = BigDecimal.valueOf(goods).divideAndRemainder(line.getQty());
        if (goods > 0 && unit[1].signum() == 0) line.setUnitAmount(unit[0].longValueExact());
    }

    private void bind(FnbOrderBatch original, Result result) {
        boolean acceptedBefore = "ACCEPTED".equals(reload(original).getStatus());
        sql(
                () ->
                        write.execute(
                                tx -> {
                                    storePolicy(original.getEntityNo(), original.getStoreNo());
                                    lockBatch(original);
                                    var cart = cart(original.getStoreNo(), original.getCartNo(), false);
                                    var batch = reload(original);
                                    if (binding(batch) != null) {
                                        if ("POSTPAY".equals(batch.getPayMode()))
                                            acceptUnpaid(batch, result);
                                        return null;
                                    }
                                    if (!List.of("PREPARED", "PLACING", "UNKNOWN")
                                            .contains(batch.getStatus())) throw conflict();
                                    // 不建零售订单的批次（见 deferred）：没有零售的回覆可核对，只能从「准备中」直接受理。
                                    final boolean deferred = result == null;
                                    if (deferred && !"PREPARED".equals(batch.getStatus())) throw conflict();
                                    if (!deferred) {
                                        CartInputPolicy.key(result.orderNo());
                                        CartInputPolicy.key(result.subOrderNo());
                                    }
                                    if (!deferred && ("POSTPAY".equals(batch.getPayMode()) && !unpaidReady(result)
                                            || "PREPAY".equals(batch.getPayMode())
                                                    && result.inventoryLifecycleVersion() != 2))
                                        throw conflict();
                                    var frozen =
                                            json.readValue(batch.getFrozenRequest(), Frozen.class);
                                    if ("DINE_IN".equals(batch.getFulfillment()) && !prepaidDineIn(batch))
                                        validateDiningRoomFrozen(batch, cart, frozen);
                                    if (!deferred && (!result.quoteNo().equals(batch.getQuoteRef())
                                            || result.sourceVersion() != batch.getCartVersion()
                                            || result.payAmountMinor()
                                                    != frozen.quote().totals().receivableMinor()
                                            || !result.currency().equals(frozen.quote().currency())))
                                        throw conflict();
                                    var mapped =
                                            new HashMap<String, IndustryOrderPort.Allocation>();
                                    long sum = 0;
                                    for (var allocation : deferred ? List.<IndustryOrderPort.Allocation>of() : result.allocations()) {
                                        if (allocation.componentRef() == null
                                                || !allocation
                                                        .componentRef()
                                                        .matches("[0-9a-f]{64}")
                                                || mapped.put(
                                                                allocation.sourceLineNo()
                                                                        + ":"
                                                                        + allocation.componentRef(),
                                                                allocation)
                                                        != null
                                                || !result.currency().equals(allocation.currency()))
                                            throw unsupported();
                                        sum = Math.addExact(sum, allocation.amountMinor());
                                    }
                                    if (!deferred && (sum != result.payAmountMinor()
                                            || mapped.size()
                                                    != frozen.facts().payload().units().size())) {
                                        throw conflict();
                                    }
                                    for (var input : frozen.facts().payload().cart().lines()) {
                                        var originalUnit =
                                                frozen.facts().payload().units().stream()
                                                        .filter(
                                                                u ->
                                                                        "MAIN".equals(u.kind())
                                                                                && u.sourceLineNo()
                                                                                        .equals(
                                                                                                input
                                                                                                        .sourceLineRef()))
                                                        .findFirst()
                                                        .orElseThrow(
                                                                DiningOrderServiceImpl::conflict);
                                        var allocation =
                                                mapped.get(
                                                        input.sourceLineRef()
                                                                + ":"
                                                                + originalUnit.componentRef());
                                        if (!deferred && (allocation == null
                                                || !originalUnit
                                                        .componentRef()
                                                        .equals(allocation.componentRef())
                                                || input.qty().compareTo(allocation.saleQuantity())
                                                        != 0)) {
                                            throw conflict();
                                        }
                                        var line = new FnbOrderLine();
                                        stamp(line, batch.getEntityNo(), batch.getOperatorNo());
                                        line.setEntityNo(batch.getEntityNo());
                                        line.setFoodLineNo(BizKey.next("FLIN"));
                                        line.setBatchNo(batch.getBatchNo());
                                        line.setGoodsNo(input.goodsNo());
                                        line.setSkuNo(input.skuNo());
                                        line.setQty(input.qty());
                                        line.setSeatNo(input.seatNo());
                                        line.setCourseNo(input.courseNo());
                                        line.setSelectionVersion(
                                                frozen.facts().payload().menus().stream()
                                                        .filter(
                                                                m ->
                                                                        m.menuNo()
                                                                                .equals(
                                                                                        input
                                                                                                .menuNo()))
                                                        .findFirst()
                                                        .orElseThrow(
                                                                DiningOrderServiceImpl::conflict)
                                                        .revision());
                                        line.setDisplaySnapshot(OrderLineDisplay.write(json, input,
                                                frozen.facts().payload().composition().menus(), frozen.note()));
                                        line.setSourceLineRef(input.sourceLineRef());
                                        line.setConfigRevisionNos(
                                                json.writeValueAsString(
                                                        frozen.facts().payload().menus()));
                                        // 计量单位原来取自零售的分摊；不建单时用零售那边缺省的「件」
                                        line.setUnit(deferred ? "EA" : allocation.quantityUnit());
                                        price(line, frozen.quote());
                                        lines.insert(line);
                                        var units =
                                                frozen.facts().payload().units().stream()
                                                        .filter(
                                                                unit ->
                                                                        input.sourceLineRef()
                                                                                .equals(
                                                                                        unit
                                                                                                .sourceLineNo()))
                                                        .toList();
                                        for (var unit : units) {
                                            var part =
                                                    mapped.get(
                                                            unit.sourceLineNo()
                                                                    + ":"
                                                                    + unit.componentRef());
                                            if (!deferred && (part == null
                                                    || unit.quantity()
                                                                    .compareTo(part.saleQuantity())
                                                            != 0)) {
                                                throw conflict();
                                            }
                                            if (units.size() > 1) {
                                                if (components == null) throw unsupported();
                                                var component = new FnbOrderComponent();
                                                stamp(
                                                        component,
                                                        batch.getEntityNo(),
                                                        batch.getOperatorNo());
                                                component.setEntityNo(batch.getEntityNo());
                                                component.setComponentNo(BizKey.next("FCMP"));
                                                component.setFoodLineNo(line.getFoodLineNo());
                                                component.setSkuNo(unit.skuNo());
                                                component.setComponentKind(unit.kind());
                                                component.setSourceComponentRef(
                                                        unit.componentRef());
                                                component.setQty(unit.quantity());
                                                component.setSelectionSnapshot(
                                                        json.writeValueAsString(unit));
                                                components.insert(component);
                                            }
                                            if (deferred) continue;
                                            var coreLine = new FnbCoreLineAllocation();
                                            stamp(
                                                    coreLine,
                                                    batch.getEntityNo(),
                                                    batch.getOperatorNo());
                                            coreLine.setEntityNo(batch.getEntityNo());
                                            coreLine.setAllocationNo(BizKey.next("FCLA"));
                                            coreLine.setFoodLineNo(line.getFoodLineNo());
                                            coreLine.setSourceComponentRef(part.componentRef());
                                            coreLine.setOrderItemId(part.orderItemId());
                                            coreLine.setQty(unit.quantity());
                                            coreLine.setCoreSnapshotHash(part.hash());
                                            coreLine.setCoreAmount(part.amountMinor());
                                            coreLine.setCurrency(part.currency());
                                            coreLine.setUnit(part.quantityUnit());
                                            allocations.insert(coreLine);
                                        }
                                    }
                                    if (!deferred) {
                                        var binding = new FnbCoreOrderBinding();
                                        stamp(binding, batch.getEntityNo(), batch.getOperatorNo());
                                        binding.setEntityNo(batch.getEntityNo());
                                        binding.setBindingNo(BizKey.next("FCOB"));
                                        binding.setBatchNo(batch.getBatchNo());
                                        binding.setPaymentRootNo(result.orderNo());
                                        binding.setStoreOrderNo(result.subOrderNo());
                                        binding.setStatus("BOUND");
                                        bindings.insert(binding);
                                        if (frozen.quote().manual() != null)
                                            discounts.recordPlacement(batch, frozen.quote(), frozen.discountApproval());
                                        batch.setFrozenRequest(
                                                json.writeValueAsString(
                                                        frozen.withInventory(result.inventoryPlan())));
                                        batch.setStatus("BOUND");
                                        batch.setUpdatedBy(batch.getOperatorNo());
                                        if (batches.updateById(batch) != 1) throw conflict();
                                        if ("PREPAY".equals(batch.getPayMode()) && publisher != null)
                                            publisher.publish(new DiningOrderPlaced(batch.getEntityNo(),
                                                            batch.getStoreNo(), batch.getBatchNo(), frozen.tableNo(),
                                                            batch.getFulfillment(), result.subOrderNo(), "PLACED"),
                                                    new PublishOptions("FOOD:BATCH:" + batch.getBatchNo(), 1));
                                    }
                                    if ("POSTPAY".equals(batch.getPayMode()))
                                        acceptUnpaid(batch, result);
                                    if ("DINE_IN".equals(batch.getFulfillment()) && !prepaidDineIn(batch)
                                            && !"ACCEPTED".equals(batch.getStatus()))
                                        throw conflict();
                                    if (!Objects.equals(cart.getVersion(), batch.getCartVersion())
                                            || !PLACEABLE.contains(cart.getStatus())) {
                                        throw conflict();
                                    }
                                    return null;
                                }));
        // 关车是购物车的事：提交后调它的命令。没调成（进程中断）时车停在「提交中」，
        // 改不了、也不会再送一次；超时补做看到批次已受理会把它关掉。
        var bound = reload(original);
        // 先付堂食绑定后还没付：车留在「提交中」，付清受理后关、超时作废时解锁（TDD-餐饮先付堂食 §2.2）。
        if ("ACCEPTED".equals(bound.getStatus())
                || "BOUND".equals(bound.getStatus()) && !prepaidDineIn(bound)) {
            carts.closePlaced(bound.getEntityNo(), bound.getStoreNo(), bound.getCartNo(), bound.getOperatorNo());
        }
        prepayTableChanged(bound);
        // 限量转成已消耗也在受理提交之后、限量自己的事务里；没转成时额度仍是「已占」，可售数量不受影响，由补做转正。
        if ("ACCEPTED".equals(bound.getStatus())) {
            sql(() -> write.execute(tx -> quotas.consume(bound.getEntityNo(), bound.getStoreNo(),
                    bound.getBatchNo())));
        }
        // 受理事务里已经作废过一次看得到的方案；这一次排在预点单行锁后面，收掉当时还没提交的那份。
        if (!acceptedBefore && "ACCEPTED".equals(bound.getStatus()) && bound.getCheckNo() != null
                && checkGuard != null) {
            checkGuard.invalidateSharesAfterAcceptance(bound.getEntityNo(), bound.getStoreNo(),
                    bound.getCheckNo(), bound.getOperatorNo());
        }
    }

    /**
     * 先付堂食的入口（TDD-餐饮先付堂食 §2.7）：在锁车、写批次、占限量之前判断，不合规就直接拒，
     * 不再像原来那样写了批次才在零售被拒。要三样都满足：车是先付桌车（不挂预点单）、门店设定开了
     * {@link StoreTradingOptions#PREPAY_DINE_IN}（零售放开先付堂食之前不开）。先付门店员工开出来的预点单也在这里拒。
     */
    private static void prepayDineIn(FnbCheckCart cart, String table, String payMode,
            StoreOperationPolicyResultVO policy) {
        if (!"PREPAY".equals(payMode) || !"DINE_IN".equals(cart.getFulfillment())) return;
        if (cart.getCheckNo() != null || table == null
                || !policy.capabilities().contains(StoreTradingOptions.PREPAY_DINE_IN)) throw unsupported();
    }

    /**
     * 批次事件记成 {@code CANCELLED} 而不是超时的两种原因。顾客撤单时交给零售，取消事件原样带回来；
     * 店员撤单交给零售的是店员填的原因，由消费方按零售事件写明的「取消」换成这个。
     */
    public static final String CUSTOMER_CANCEL_REASON = "FOOD_CUSTOMER_CANCEL";
    public static final String STAFF_CANCEL_REASON = "FOOD_STAFF_CANCEL";

    @Override
    public UnpaidPrepay unpaidPrepay(String entity, String store, String number) {
        outside();
        var batch = sql(() -> batchOf(entity, store, number));
        if (batch == null || !unpaidPrepaid(batch)) return null;
        var bound = binding(batch);
        if (bound == null) return null;
        var result = prepayRetail(batch, bound);
        return result == null ? null
                : new UnpaidPrepay(result.status(), bound.getPaymentRootNo(), bound.getStoreOrderNo());
    }

    /** 零售订单建好了、还没付的先付单，堂食与自提都算。 */
    private static boolean unpaidPrepaid(FnbOrderBatch batch) {
        return "BOUND".equals(batch.getStatus()) && prepaid(batch);
    }

    private static boolean prepaid(FnbOrderBatch batch) {
        return "PREPAY".equals(batch.getPayMode()) && batch.getCheckNo() == null;
    }

    /** 按下单时的身份读零售：员工代下的用门店口径，顾客下的用顾客（或匿名方）口径。 */
    private Result prepayRetail(FnbOrderBatch batch, FnbCoreOrderBinding bound) {
        return "MERCHANT".equals(batch.getActorRealm())
                ? orders().getForStore(new Scope("MAIN", batch.getEntityNo(), batch.getStoreNo()),
                        batch.getOperatorNo(), bound.getPaymentRootNo())
                : orders().get(identity(batch, placingActor(batch)), bound.getPaymentRootNo());
    }

    private static String placingActor(FnbOrderBatch batch) {
        if ("MERCHANT".equals(batch.getActorRealm())) return batch.getOperatorNo();
        return batch.getBuyerNo() != null ? batch.getBuyerNo() : batch.getPartyNo();
    }

    /**
     * 没付的先付单作废，堂食与自提（TDD-餐饮先付堂食 第 3a、3b 步）：批次 BOUND → CANCELLED 与 {@code DINING_ORDER_PLACED} 同一个事务；
     * 提交后放限量（限量自己的事务）、解锁购物车；自提的车绑定时已关，不重开，预约时段的名额由时段补做按「车已关」放回。没放成、没解成由各自的超时补做按批次状态收尾。
     * 零售订单已关由调用方先读过；结帐单由结帐模块先取消。
     */
    @Override
    public boolean expirePrepaid(String entity, String store, String number, String action) {
        outside();
        if (!List.of("EXPIRED", "CANCELLED").contains(action)) throw BizException.of(ErrorCode.BAD_REQUEST);
        var batch = sql(() -> batchOf(entity, store, number));
        if (batch == null) return false;
        boolean expired = sql(() -> write.execute(tx -> {
            lockBatch(batch);
            var locked = reload(batch);
            if (!unpaidPrepaid(locked)) return false;
            locked.setStatus("CANCELLED");
            locked.setUpdatedBy("SYSTEM");
            if (batches.updateById(locked) != 1) throw conflict();
            if (publisher != null) {
                var bound = binding(locked);
                publisher.publish(new DiningOrderPlaced(locked.getEntityNo(), locked.getStoreNo(),
                                locked.getBatchNo(), json.readValue(locked.getFrozenRequest(), Frozen.class).tableNo(),
                                locked.getFulfillment(), bound == null ? null : bound.getStoreOrderNo(), action),
                        new PublishOptions("FOOD:BATCH:" + locked.getBatchNo(), 1));
            }
            return true;
        }));
        if (!expired) return false;
        sql(() -> write.execute(tx -> quotas.release(entity, store, number)));
        carts.reopenPlacement(entity, store, batch.getCartNo(), "SYSTEM");
        prepayTableChanged(batch);
        return true;
    }

    /** 服务端给散客建的代客方只在送单时核对，时效取身份模块允许的上限，够结果不明时用原键重试。 */
    private static final int TABLE_PARTY_SECONDS = 86400;

    private Supplier<DiningIdentityService> identities = () -> null;

    /** 装上后店员可以给没有顾客、也没有代客方的散客送单；不装时这种送单被拒绝。 */
    public DiningOrderServiceImpl withIdentities(Supplier<DiningIdentityService> identities) {
        this.identities = identities;
        return this;
    }

    private String tableParty(String entity, String store, String actor, String check, String name,
            String requestKey) {
        var service = identities.get();
        if (service == null) throw unsupported();
        return service.createStaffParty(entity, store, actor,
                new StaffPartyReq(check, name != null ? name : check == null ? "散客" : check, TABLE_PARTY_SECONDS), requestKey).party().sessionNo();
    }

    private Supplier<TableOccupancyOperations> tableOps = () -> null;

    /** 装上后先付单不能下到待清的桌子。 */
    public DiningOrderServiceImpl withTables(Supplier<TableOccupancyOperations> tableOps) {
        this.tableOps = tableOps;
        return this;
    }

    private Supplier<PrepayTableOccupancy> prepayTables = () -> null;

    /** 装上后先付堂食单占桌、没付成时放桌。 */
    public DiningOrderServiceImpl withPrepayTables(Supplier<PrepayTableOccupancy> prepayTables) {
        this.prepayTables = prepayTables;
        return this;
    }

    private void prepayTableChanged(FnbOrderBatch batch) {
        var tables = prepaidDineIn(batch) ? prepayTables.get() : null;
        if (tables != null)
            tables.afterBatchChanged(batch.getEntityNo(), batch.getStoreNo(), batch.getFrozenRequest());
    }

    private void requireReady(String entity, String store, String tableNo) {
        var tables = tableOps.get();
        if (tableNo != null && tables != null)
            sql(() -> {
                tables.requireReady(entity, store, tableNo);
                return null;
            });
    }

    private Supplier<DiningCheckoutService> settlements = () -> null;
    private Supplier<BusinessReturnService> returns = () -> null;

    /** 本人看先付单时带出退菜申请单号；不装时不带。 */
    public DiningOrderServiceImpl withReturns(Supplier<BusinessReturnService> returns) {
        this.returns = returns;
        return this;
    }

    /** 装上后撤单当场取消结帐单；不装时结帐单由零售取消事件或恢复轮询收尾。用时才取，避免装配时互相依赖。 */
    public DiningOrderServiceImpl withSettlements(Supplier<DiningCheckoutService> settlements) {
        this.settlements = settlements;
        return this;
    }

    @Override
    public DiningOrderBatchVO customerCancel(CartAccess access, String number) {
        outside();
        buyer(access);
        CartInputPolicy.key(number);
        // 只有下单的顾客本人能撤；先付都要求登录买家，所以按买家找
        if (access.buyerNo() == null) throw missing();
        var batch = sql(() -> batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getBatchNo, number)
                .eq(FnbOrderBatch::getBuyerNo, access.buyerNo())
                .ne(FnbOrderBatch::getActorRealm, "MERCHANT")));
        if (batch == null) throw missing();
        return cancelUnpaidPrepay(batch, null, CUSTOMER_CANCEL_REASON);
    }

    /**
     * 撤掉没付的先付单，堂食与自提（第 3b 步）：零售先取消（关单、放库存与权益、发 {@code STORE_ORDER_CANCELLED}），
     * 再取消结帐单（结帐模块）、作废批次（本模块）。零售已付就拒；已撤过的原样返回。
     *
     * @param staff 撤单的店员，不一定是下单的那位；顾客自己撤为空
     */
    private DiningOrderBatchVO cancelUnpaidPrepay(FnbOrderBatch batch, String staff, String reason) {
        if ("CANCELLED".equals(batch.getStatus()) && prepaid(batch)) return view(batch, null);
        if (!unpaidPrepaid(batch)) throw conflict();
        var bound = binding(batch);
        if (bound == null) throw conflict();
        // 店员撤的按门店口径，不管单是谁下的：零售的顾客口径要求操作人就是顾客
        var result = staff != null
                ? orders().cancelUnpaidForStore(new Scope("MAIN", batch.getEntityNo(), batch.getStoreNo()),
                        staff, bound.getPaymentRootNo(), reason)
                : orders().cancelUnpaid(identity(batch, placingActor(batch)), bound.getPaymentRootNo(), reason);
        if (result == null || !CLOSED_UNPAID.contains(result.status())) throw conflict();
        var checkout = settlements.get();
        if (checkout != null)
            checkout.cancelClosedUnpaid(batch.getEntityNo(), batch.getStoreNo(), bound.getPaymentRootNo());
        // 零售的取消事件可能先一步把批次作废：这时那边还没放好桌，这里也核对一次，返回时桌已空出来
        if (!expirePrepaid(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo(), "CANCELLED")) {
            prepayTableChanged(batch);
        }
        return view(reload(batch), result);
    }

    /** 零售的取消原因最多 64 字，这边收 255 字：超出的截掉，不把一个字拆成两半。 */
    private static String retailReason(String reason) {
        if (reason.length() <= 64) return reason;
        return reason.substring(0, Character.isHighSurrogate(reason.charAt(63)) ? 63 : 64);
    }

    /** 零售订单这两个状态算「没付就关了」：到期自动关单或被取消。 */
    private static final Set<String> CLOSED_UNPAID = Set.of("CANCELLED", "CLOSED");

    private FnbOrderBatch batchOf(String entity, String store, String number) {
        return batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getBatchNo, number));
    }

    /** 报价时用的来源人：带会话的按提交人的会话，不按建车人的（桌车同桌共用）。 */
    private static String subject(CartAccess access, String cartSession) {
        if (access.sessionNo() != null) return access.sessionNo();
        return cartSession == null ? access.buyerNo() : cartSession;
    }

    private static boolean prepaidDineIn(FnbOrderBatch batch) {
        return "PREPAY".equals(batch.getPayMode()) && "DINE_IN".equals(batch.getFulfillment());
    }

    private void validateDiningRoomFrozen(FnbOrderBatch batch, FnbCheckCart cart, Frozen frozen) {
        if (!"POSTPAY".equals(batch.getPayMode())
                || batch.getCheckNo() == null
                || frozen == null
                || frozen.schema() != 2
                || frozen.facts() == null
                || frozen.quote() == null
                || frozen.facts().payload() == null
                || frozen.facts().payload().cart() == null) throw conflict();
        var sourceCart = frozen.facts().payload().cart();
        if (!Objects.equals(batch.getCheckNo(), cart.getCheckNo())
                || !Objects.equals(batch.getCheckNo(), sourceCart.checkNo())
                || !batch.getCartNo().equals(sourceCart.cartNo())
                || !batch.getStoreNo().equals(sourceCart.storeNo())
                || !"DINE_IN".equals(cart.getFulfillment())
                || !"DINE_IN".equals(sourceCart.fulfillment())
                || !Objects.equals(batch.getSource(), cart.getOrderSource())
                || !Objects.equals(batch.getSource(), sourceCart.orderSource())
                || !Objects.equals(batch.getCartVersion(), sourceCart.version())
                || !Objects.equals(batch.getCartVersion(), cart.getVersion())
                || !batch.getEntityNo().equals(frozen.facts().payload().entityNo())
                || !batch.getQuoteRef().equals(frozen.quote().quoteNo())
                || !batch.getQuoteHash().equals(frozen.quote().confirmationDigest())
                || frozen.quote().sourceVersion() != batch.getCartVersion()
                || !frozen.facts()
                        .sourceHash()
                        .equals(PricingSnapshotHash.of(frozen.facts().payload()))) throw conflict();
        var projection =
                DiningPricingSourcePolicy.project(
                        frozen.facts(),
                        new Scope("MAIN", batch.getEntityNo(), batch.getStoreNo()),
                        source(batch.getCartNo(), batch.getCartVersion()),
                        "MERCHANT".equals(batch.getActorRealm())
                                ? null
                                : frozen.facts().payload().subjectNo());
        if (!frozen.quote().sourceHash().equals(projection.prices().sourceSnapshotHash()))
            throw conflict();
    }

    /**
     * Joins the same local transaction as immutable source allocations, quota consumption and
     * dispatch outbox.
     */
    private void acceptUnpaid(FnbOrderBatch batch, Result result) {
        if ("ACCEPTED".equals(batch.getStatus())) return;
        if (result == null) {
            // 不建零售订单：没有对应关系可核对，批次从「准备中」直接受理，事件里的订单号为空。
            if (publisher == null || !"PREPARED".equals(batch.getStatus())) throw conflict();
        } else {
            if (publisher == null || !"BOUND".equals(batch.getStatus()) || !unpaidReady(result))
                throw conflict();
            var bound = binding(batch);
            if (bound == null
                    || !bound.getPaymentRootNo().equals(result.orderNo())
                    || !bound.getStoreOrderNo().equals(result.subOrderNo())
                    || !batch.getQuoteRef().equals(result.quoteNo())
                    || batch.getCartVersion() != result.sourceVersion()) throw conflict();
        }
        mutable(batch);
        if (slots != null && batch.getScheduledAt() != null)
            slots.bindOrder(
                    batch.getEntityNo(),
                    batch.getStoreNo(),
                    batch.getOperatorNo(),
                    batch.getCartNo(),
                    batch.getBatchNo());
        if (checkGuard != null && batch.getCheckNo() != null)
            checkGuard.invalidateShares(
                    batch.getEntityNo(),
                    batch.getStoreNo(),
                    batch.getCheckNo(),
                    batch.getOperatorNo(),
                    "ORDER_ACCEPTED");
        batch.setStatus("ACCEPTED");
        batch.setAcceptedAt(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        batch.setUpdatedBy(batch.getOperatorNo());
        if (batches.updateById(batch) != 1) throw conflict();
        publisher.publish(
                new DiningOrderAccepted(
                        batch.getBatchNo(),
                        batch.getEntityNo(),
                        batch.getStoreNo(),
                        batch.getCheckNo(),
                        result == null ? null : result.orderNo(),
                        result == null ? null : result.subOrderNo(),
                        batch.getBusinessDate(),
                        batch.getFulfillment(),
                        batch.getAcceptedAt().toInstant(ZoneOffset.UTC)),
                new PublishOptions("FOOD:BATCH:" + batch.getBatchNo(), 1));
    }

    private static boolean unpaidReady(Result result) {
        return result != null
                && "POSTPAY".equals(result.orderMode())
                && result.inventoryLifecycleVersion() == 3
                && result.acceptedUnpaid()
                && "WAIT_PAY".equals(result.status())
                && result.fulfillmentStatus() != null
                && List.of(IndustryOrderPort.WAIT_FULFILL, "FULFILLING", "COMPLETED")
                        .contains(result.fulfillmentStatus());
    }

    private DiningOrderBatchVO current(FnbOrderBatch batch, String actor) {
        var bound = binding(batch);
        Result core =
                bound == null
                        ? orders().query(identity(batch, actor), batch.getBatchNo())
                        : orders().get(identity(batch, actor), bound.getPaymentRootNo());
        if (committed(core)
                && (!"POSTPAY".equals(batch.getPayMode()) || unpaidReady(core))
                && (bound == null
                        || "POSTPAY".equals(batch.getPayMode())
                                && !"ACCEPTED".equals(batch.getStatus()))) {
            bind(batch, core);
            batch = reload(batch);
        }
        return view(batch, core, customerItems(batch));
    }

    /** 本人的先付单再带上续付与退菜要的几样；桌码会话看同桌的单没有。 */
    private DiningOrderBatchVO ownPrepay(FnbOrderBatch batch, DiningOrderBatchVO seen) {
        String entity = batch.getEntityNo();
        String store = batch.getStoreNo();
        var refs = sql(() -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, entity)
                .eq(FnbOrderLine::getBatchNo, batch.getBatchNo()))).stream()
                .collect(Collectors.toMap(FnbOrderLine::getFoodLineNo, FnbOrderLine::getSourceLineRef));
        var items = seen.items() == null ? null : seen.items().stream().map(item -> new DiningBatchItemVO(
                item.title(), item.quantity(), item.foodLineNo(), item.goodsNo(), item.skuNo(), item.options(),
                item.kitchenStatus(), item.foodLineNo() == null ? null : refs.get(item.foodLineNo()))).toList();
        var checkout = settlements.get();
        var business = returns.get();
        var returnNos = business == null ? List.<String>of() : business.returnNos(entity, store, batch.getBatchNo());
        return new DiningOrderBatchVO(seen.batchNo(), seen.storeNo(), seen.checkNo(), seen.cartNo(),
                seen.cartVersion(), seen.quoteNo(), seen.status(), seen.payMode(), seen.businessDate(),
                seen.orderNo(), seen.subOrderNo(), seen.coreStatus(), seen.currency(), seen.amountMinor(),
                seen.version(), seen.tableNo(), items,
                checkout == null || seen.orderNo() == null ? null
                        : checkout.openSettlementNo(entity, store, batch.getBuyerNo(), seen.orderNo()),
                batch.getQuoteHash(),
                checkout == null || !"WAIT_PAY".equals(seen.coreStatus()) ? null
                        : checkout.payDeadline(entity, store, batch.getBatchNo()),
                returnNos.isEmpty() ? null : returnNos, null);
    }

    /** 登录的顾客本人下的单；店员代下的不算。 */
    static boolean placedBy(FnbOrderBatch batch, CartAccess access) {
        return access.buyerNo() != null && access.buyerNo().equals(batch.getBuyerNo())
                && !"MERCHANT".equals(batch.getActorRealm());
    }

    /** 顾客看单个批次：行号用来申请退菜，出品状态与店员端同一取值；商品编号、规格不给。 */
    private List<DiningBatchItemVO> customerItems(FnbOrderBatch batch) {
        var dishes = staffItems(batch);
        return dishes == null ? null : dishes.stream().map(dish -> new DiningBatchItemVO(dish.title(), dish.quantity(),
                dish.foodLineNo(), null, null, null, dish.kitchenStatus())).toList();
    }

    private DiningOrderBatchVO view(FnbOrderBatch batch, Result core) {
        return view(batch, core, null);
    }

    /** 店员看单个批次：每道菜带菜品行号与出品状态，先付单没有桌单，退菜只能从这里取行号。还没有菜品行时为空。 */
    private List<DiningBatchItemVO> staffItems(FnbOrderBatch batch) {
        var rows = sql(() -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, batch.getEntityNo())
                .eq(FnbOrderLine::getBatchNo, batch.getBatchNo())
                .orderByAsc(FnbOrderLine::getId)));
        if (rows.isEmpty()) return null;
        var statuses = new HashMap<String, List<String>>();
        if (industry != null)
            for (var task : industry.kitchenTasks(batch.getEntityNo(),
                    rows.stream().map(FnbOrderLine::getFoodLineNo).toList()))
                statuses.computeIfAbsent(task.text("food_line_no"), k -> new ArrayList<>()).add(task.text("status"));
        var cancelled = UncookedReturns.fully(returnItems, batch.getEntityNo(), rows.stream()
                .filter(row -> !statuses.containsKey(row.getFoodLineNo()))
                .collect(Collectors.toMap(FnbOrderLine::getFoodLineNo, FnbOrderLine::getQty)));
        var titles = OrderedSummary.titles(batch.getFrozenRequest());
        return rows.stream().map(row -> new DiningBatchItemVO(titles.get(row.getSourceLineRef()), row.getQty(),
                row.getFoodLineNo(), row.getGoodsNo(), row.getSkuNo(),
                OrderLineDisplay.read(json, row.getDisplaySnapshot()).options(),
                industry == null ? null : cancelled.contains(row.getFoodLineNo()) ? "VOIDED"
                        : CheckServiceImpl.kitchenStatus(
                        statuses.getOrDefault(row.getFoodLineNo(), List.of())))).toList();
    }

    private DiningOrderBatchVO view(FnbOrderBatch batch, Result core, List<DiningBatchItemVO> items) {
        var bound = binding(batch);
        var ordered = OrderedSummary.read(batch.getFrozenRequest());
        return new DiningOrderBatchVO(
                batch.getBatchNo(),
                batch.getStoreNo(),
                batch.getCheckNo(),
                batch.getCartNo(),
                batch.getCartVersion(),
                batch.getQuoteRef(),
                batch.getStatus(),
                batch.getPayMode(),
                batch.getBusinessDate(),
                bound == null ? core == null ? null : core.orderNo() : bound.getPaymentRootNo(),
                bound == null ? core == null ? null : core.subOrderNo() : bound.getStoreOrderNo(),
                core == null ? null : core.status(),
                core == null ? null : core.currency(),
                core == null ? null : core.actualReceivableMinor(),
                batch.getVersion(),
                PrepayDiningBatches.tableOf(batch),
                items == null ? ordered.items() : items,
                null, null, null, null, ordered.partyName());
    }

    private static final List<String> LOST = List.of("CANCELLED", "FAILED");
    private static final List<String> UNSETTLED = List.of("PREPARED", "PLACING", "UNKNOWN");
    /** 送去零售的请求最多当它在途这么久；期间恢复任务不碰这个批次。 */
    private static final Duration IN_FLIGHT = Duration.ofMinutes(5);
    /**
     * 零售的报价会比写着的到期时间早失效：剩余不足一秒就拒，写着的到期又从存报价那一刻起算，
     * 比真正的到期晚了算完到存好的那段时间（联调时整个报价要一到三秒多）。
     */
    private static final Duration EXPIRY_SLACK = Duration.ofSeconds(5);
    /** 恢复任务自己的租约。{@code next_recovery_at} 比这更晚，说明有请求送出去还不到三分钟。 */
    private static final Duration RECOVERY_LEASE = Duration.ofMinutes(2);
    /** 这几种不说明零售拒绝了：请求可能还在那边走。 */
    private static final Set<ErrorCode> INDETERMINATE =
            Set.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE, ErrorCode.INTERNAL_ERROR);
    /** 占库存是整单成或整单不成：回这几种就是没占到。 */
    private static final Set<ErrorCode> NOTHING_HELD =
            Set.of(ErrorCode.STOCK_SHORT_ITEMS, ErrorCode.STOCK_NOT_ENOUGH, ErrorCode.FORBIDDEN, ErrorCode.NOT_FOUND,
                    ErrorCode.FOOD_DISH_STOCK_UNREADY, ErrorCode.FOOD_STORE_STOCK_UNREADY);
    /** 只有笼统说法的原因 */
    private static final Set<ErrorCode> VAGUE =
            Set.of(ErrorCode.STOCK_SHORT_ITEMS, ErrorCode.STOCK_NOT_ENOUGH, ErrorCode.FORBIDDEN, ErrorCode.NOT_FOUND,
                    ErrorCode.CONFLICT, ErrorCode.BAD_REQUEST);

    /**
     * 送零售之前记下「在途」。第一次请求把批次记成 {@code PLACING}，同键再来的记成 {@code UNKNOWN}：
     * 被拒时批次还是 {@code PLACING}，就说明只有这一次请求，可以直接定成失败。
     */
    private boolean launch(FnbOrderBatch batch) {
        var until = utcNow().plus(IN_FLIGHT);
        return sql(() -> write.execute(tx -> {
            if (mark(batch, List.of("PREPARED"), "PLACING", until)) return true;
            mark(batch, List.of("PLACING", "UNKNOWN"), "UNKNOWN", until);
            return false;
        }));
    }

    private boolean mark(FnbOrderBatch batch, List<String> from, String to, LocalDateTime recoverAt) {
        return batches.update(null, Wrappers.<FnbOrderBatch>lambdaUpdate()
                .eq(FnbOrderBatch::getEntityNo, batch.getEntityNo())
                .eq(FnbOrderBatch::getBatchNo, batch.getBatchNo())
                .in(FnbOrderBatch::getStatus, from)
                .set(FnbOrderBatch::getStatus, to)
                .set(FnbOrderBatch::getNextRecoveryAt, recoverAt)) == 1;
    }

    /**
     * 没下成。零售明确拒绝、也没有留下订单和占用的，当场作废，回给人看得懂的原因；别的都当结果不明，留给恢复任务，
     * 原样回原来的错误：端上要当「可能已送」处理。
     */
    private RuntimeException unplaced(FnbOrderBatch batch, Command command, boolean sole, RuntimeException failure) {
        boolean answered = failure instanceof BizException refused && !INDETERMINATE.contains(refused.errorCode());
        if (answered && sole && settled(batch, command, (BizException) failure)) {
            var reason = explained(batch, command, (BizException) failure);
            if (fail(batch, locked -> "PLACING".equals(locked.getStatus()))) return reason;
        }
        log.warn("[food] 批次 {} 送单结果不明，留给补查", batch.getBatchNo(), failure);
        unknown(batch, answered);
        return failure;
    }

    /** 零售那边确实没有这张单，也没有占着库存。只留了建单意图的，先请它取消，好放回占用。 */
    private boolean settled(FnbOrderBatch batch, Command command, BizException refused) {
        final Result seen;
        try {
            seen = retail(batch);
        } catch (BizException answer) {
            return answer.errorCode() == ErrorCode.NOT_FOUND;
        } catch (RuntimeException unavailable) {
            return false;
        }
        if (seen == null || !List.of("PREPARED", "RELEASED").contains(seen.status())) return false;
        return "RELEASED".equals(seen.status()) || cancelledAtRetail(batch, command)
                || NOTHING_HELD.contains(refused.errorCode());
    }

    private boolean cancelledAtRetail(FnbOrderBatch batch, Command command) {
        try {
            var result = "MERCHANT".equals(batch.getActorRealm())
                    ? orders().cancelForStore(command, batch.getBatchNo(), fulfillment(batch))
                    : orders().cancel(command, batch.getBatchNo());
            return result != null && "RELEASED".equals(result.status());
        } catch (RuntimeException refused) {
            log.info("[food] 批次 {} 被拒后零售没有取消成：{}", batch.getBatchNo(), refused.getMessage());
            return false;
        }
    }

    private static String fulfillment(FnbOrderBatch batch) {
        return "DINE_IN".equals(batch.getFulfillment()) ? Fulfillments.DINE_IN
                : "DELIVERY".equals(batch.getFulfillment()) ? Fulfillments.MERCHANT_DELIVERY
                        : Fulfillments.STORE_PICKUP;
    }

    /** 已经作废的送单，把笼统的、带内部编号的原因换成菜名和怎么办；本来就说得清的不动 */
    private BizException explained(FnbOrderBatch batch, Command command, BizException refused) {
        if (refused.errorCode() == ErrorCode.STOCK_SHORT_ITEMS) {
            String dishes = shortDishes(command, refused.args());
            if (!dishes.isEmpty()) return BizException.of(ErrorCode.FOOD_DISH_STOCK_SHORT, dishes);
        }
        if (!VAGUE.contains(refused.errorCode())) return refused;
        // 换成通用说法之后，原来的原因只剩日志里有
        log.warn("[food] 购物车 {} 送单被拒，原因不明确", command.source().sourceNo(), refused);
        if (refused.errorCode() == ErrorCode.CONFLICT && !deferred(batch)
                && expired(json.readValue(batch.getFrozenRequest(), Frozen.class).quote()))
            return BizException.of(ErrorCode.FOOD_QUOTE_EXPIRED);
        return BizException.of(ErrorCode.FOOD_ORDER_NOT_PLACED);
    }

    /** 核对报价；因为过期没过的，说成过期 */
    private QuoteVO confirmed(Supplier<QuoteVO> revalidate, Supplier<QuoteVO> read) {
        try {
            return revalidate.get();
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.CONFLICT) throw refused;
            log.warn("[food] 送单时报价没有通过核对", refused);
            boolean late;
            try {
                late = expired(read.get());
            } catch (RuntimeException unavailable) {
                throw refused;
            }
            throw late ? BizException.of(ErrorCode.FOOD_QUOTE_EXPIRED) : refused;
        }
    }

    /** 被拒时报价是不是到期了；只在被拒之后问，说错了也只是让端上多报一次价 */
    private boolean expired(QuoteVO quote) {
        return quote != null && quote.expiresAt() != null
                && !clock.instant().plus(EXPIRY_SLACK).isBefore(Instant.parse(quote.expiresAt()));
    }

    private String shortDishes(Command command, Object[] items) {
        if (authority == null || items == null) return "";
        try {
            return authority.dishesUsing(command, Arrays.stream(items)
                    .flatMap(item -> Arrays.stream(String.valueOf(item).split(","))).map(String::strip).toList());
        } catch (RuntimeException unavailable) {
            log.warn("[food] 缺货的菜名没有找到", unavailable);
            return "";
        }
    }

    /** 每道菜的出品站；没分配的说出菜名 */
    private FrozenRoutes routes(String entity, String store, DiningPriceFacts.Payload payload) {
        try {
            return kitchen.freezeRoutes(entity, store,
                    payload.units().stream().map(DiningPriceFacts.Unit::skuNo).distinct().toList());
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.FOOD_DISH_STATION_MISSING) throw refused;
            throw BizException.of(ErrorCode.FOOD_DISH_STATION_MISSING, DishNames.of(payload,
                    Arrays.stream(refused.args()).map(String::valueOf).toList()));
        }
    }

    /** {@code answered}：零售已经回话，这次请求不在途了，恢复任务可以马上查；同键还有别的请求在途时不提前。 */
    private void unknown(FnbOrderBatch batch, boolean answered) {
        sql(() -> write.execute(tx -> {
            if (answered && mark(batch, List.of("PLACING"), "UNKNOWN", null)) return null;
            return batches.update(null, Wrappers.<FnbOrderBatch>lambdaUpdate()
                    .eq(FnbOrderBatch::getEntityNo, batch.getEntityNo())
                    .eq(FnbOrderBatch::getBatchNo, batch.getBatchNo())
                    .in(FnbOrderBatch::getStatus, UNSETTLED)
                    .set(FnbOrderBatch::getStatus, "UNKNOWN"));
        }));
    }

    /** 按原请求键查零售，用批次上存的身份。 */
    private Result retail(FnbOrderBatch batch) {
        return "MERCHANT".equals(batch.getActorRealm())
                ? orders().queryForStore(identity(batch, batch.getOperatorNo()), batch.getBatchNo())
                : orders().query(identity(batch,
                        batch.getPartyNo() == null ? batch.getBuyerNo() : batch.getPartyNo()), batch.getBatchNo());
    }

    private boolean absentAtRetail(FnbOrderBatch batch) {
        try {
            retail(batch);
            return false;
        } catch (BizException answer) {
            return answer.errorCode() == ErrorCode.NOT_FOUND;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override
    public boolean settleRejected(String entity, String store, String number) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(number);
        var batch = scopedBatch(entity, store, number);
        if (LOST.contains(batch.getStatus())) return true;
        if (!UNSETTLED.contains(batch.getStatus()) || "CHANNEL".equals(batch.getPayMode())
                || batch.getFrozenRequest() == null || deferred(batch)) return false;
        var now = utcNow();
        var seen = batch.getNextRecoveryAt();
        // 刚写好批次、还没来得及送零售的，或者有请求在途的：等下一轮
        if (seen != null && seen.isAfter(now.plus(RECOVERY_LEASE)) || batch.getCreatedAt() == null
                || batch.getCreatedAt().isAfter(now.minus(IN_FLIGHT.minus(RECOVERY_LEASE)))) return false;
        return absentAtRetail(batch) && fail(batch, locked -> UNSETTLED.contains(locked.getStatus())
                && Objects.equals(seen, locked.getNextRecoveryAt()));
    }

    @Override
    public void recheckPlacement(String entity, String store, String checkNo) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(checkNo);
        var now = utcNow();
        var held = sql(() -> batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getCheckNo, checkNo)
                .isNotNull(FnbOrderBatch::getFrozenRequest)
                // 其余状态可能有请求正在走，由恢复任务收尾
                .in(FnbOrderBatch::getStatus, "UNKNOWN", FnbReturn.CANCEL_PENDING)
                .and(q -> q.isNull(FnbOrderBatch::getNextRecoveryAt)
                        .or().le(FnbOrderBatch::getNextRecoveryAt, now))));
        for (var batch : held) {
            try {
                FoodStuckOrderServiceImpl.recoverOrder(this, entity, store, batch.getBatchNo());
            } catch (RuntimeException still) {
                log.info("[food] 批次 {} 补查后仍没有结果：{}", batch.getBatchNo(), still.getMessage());
            }
        }
    }

    private boolean fail(FnbOrderBatch batch, Predicate<FnbOrderBatch> still) {
        if (!abandon(batch, still, "FAILED")) return false;
        releaseAbandoned(batch, true);
        return true;
    }

    /** 没有零售订单的批次收场；{@code still} 在批次锁里判断还能不能收。 */
    private boolean abandon(FnbOrderBatch batch, Predicate<FnbOrderBatch> still, String status) {
        return sql(() -> write.execute(tx -> {
            lockBatch(batch);
            var locked = reload(batch);
            if (!still.test(locked) || binding(locked) != null) return false;
            if (slots != null) {
                slots.releaseOrder(locked.getEntityNo(), locked.getStoreNo(), locked.getOperatorNo(),
                        locked.getBatchNo());
            }
            locked.setStatus(status);
            locked.setUpdatedBy("SYSTEM");
            if (batches.updateById(locked) != 1) throw conflict();
            if (stock != null) stock.withdrawing(locked);
            return true;
        }));
    }

    /** @param sent 送去过零售：车要换个版本才能再送 */
    private void releaseAbandoned(FnbOrderBatch batch, boolean sent) {
        sql(() -> write.execute(tx -> quotas.release(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo())));
        if (sent) carts.reopenPlacement(batch.getEntityNo(), batch.getStoreNo(), batch.getCartNo(), "SYSTEM");
        else carts.unlockPlacement(batch.getEntityNo(), batch.getStoreNo(), batch.getCartNo(), "SYSTEM");
        if (stock != null) stock.sync(batch);
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private FnbOrderBatch byKey(String entity, String store, String key) {
        return batches.selectOne(
                Wrappers.<FnbOrderBatch>lambdaQuery()
                        .eq(FnbOrderBatch::getTenantNo, "MAIN")
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .eq(FnbOrderBatch::getRequestKey, key));
    }

    private FnbOrderBatch reload(FnbOrderBatch batch) {
        return sql(
                () ->
                        batches.selectOne(
                                Wrappers.<FnbOrderBatch>lambdaQuery()
                                        .eq(FnbOrderBatch::getEntityNo, batch.getEntityNo())
                                        .eq(FnbOrderBatch::getBatchNo, batch.getBatchNo())));
    }

    private FnbCoreOrderBinding binding(FnbOrderBatch batch) {
        return sql(
                () ->
                        bindings.selectOne(
                                Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                                        .eq(FnbCoreOrderBinding::getEntityNo, batch.getEntityNo())
                                        .eq(FnbCoreOrderBinding::getBatchNo, batch.getBatchNo())
                                        .eq(FnbCoreOrderBinding::getStatus, "BOUND")));
    }

    /** 送厨进行中车是「提交中」；改造前已经在途的批次，车还是「开着」，两种都认。 */
    private static final List<String> PLACEABLE = List.of("SUBMITTING", "OPEN");

    /** 车锁住之后、建批次之前办好的：谁准的折扣、代客方 */
    private record Placing(ManagerGrantPort.Approval approval, String party) { }

    /**
     * 送厨的前两步：先让购物车锁车（它自己的事务），再在下单的事务里写批次。
     * 写批次没成就把车解锁——除非这辆车名下已经有在途批次（同一个请求的另一次调用写成了）。
     */
    private FnbOrderBatch staged(FnbCheckCart cart, long version, String actor, String key,
            Supplier<FnbOrderBatch> prepare) {
        return staged(cart, version, actor, key, () -> null, none -> prepare.get());
    }

    /** @param locked 车锁住之后、开事务之前做的事，结果交给建批次那一步；失败就解锁 */
    private <T> FnbOrderBatch staged(FnbCheckCart cart, long version, String actor, String key, Supplier<T> locked,
            Function<T, FnbOrderBatch> prepare) {
        carts.lockForPlacement(cart.getEntityNo(), cart.getStoreNo(), cart.getCartNo(), version, actor, key);
        try {
            T before = locked.get();
            return sql(() -> write.execute(tx -> prepare.apply(before)));
        } catch (RuntimeException failure) {
            if (sql(() -> cartRows.activePlacementCount(cart.getEntityNo(), cart.getCartNo())) == 0) {
                carts.unlockPlacement(cart.getEntityNo(), cart.getStoreNo(), cart.getCartNo(), actor);
            }
            throw failure;
        }
    }

    private boolean deferred(FnbOrderBatch batch) {
        return UnbilledBatchPolicy.matches(batch, json);
    }

    /**
     * 送厨第三步：批次写好并提交之后，问预点单还收不收单（它自己的短事务，见
     * {@link CheckBusinessGuardService#admitPlacement}）。不收就把刚写的批次作废、放掉限量、解锁购物车。
     * 只在批次还是「准备中」时问：同键重试会再问一次，过了这一步的批次不重问。
     */
    private void admit(FnbOrderBatch batch) {
        if (!"PREPARED".equals(batch.getStatus()) || batch.getCheckNo() == null || checkGuard == null) return;
        try {
            checkGuard.admitPlacement(batch.getEntityNo(), batch.getStoreNo(), batch.getCheckNo());
        } catch (BizException refused) {
            voidPrepared(batch);
            throw refused;
        }
    }

    /**
     * 送厨第二步半：批次提交之后占限量，在只写限量表的事务里。售罄或额度不够就作废批次、解锁购物车。
     * 只在批次还是「准备中」时占；同键重试会再调一次，限量按批次号回放，不会占两份。
     */
    private void reserveQuota(FnbOrderBatch batch) {
        if (!"PREPARED".equals(batch.getStatus())) return;
        final String refs;
        try {
            refs = sql(() -> write.execute(tx -> {
                var frozen = json.readValue(batch.getFrozenRequest(), Frozen.class);
                var cart = cart(batch.getStoreNo(), batch.getCartNo(), false);
                return json.writeValueAsString(quotas.reserve(batch.getEntityNo(), batch.getStoreNo(),
                        batch.getBatchNo(), cart.getOrderSource(), batch.getFulfillment(),
                        frozen.facts().payload().units().stream()
                                .map(u -> new SalesQuotaClaimSource(
                                        PricingSnapshotHash.of(List.of(u.sourceLineNo(),
                                                Objects.requireNonNullElse(u.componentRef(), "ROOT"))),
                                        u.skuNo(), u.quantity()))
                                .toList()));
            }));
        } catch (BizException refused) {
            voidPrepared(batch);
            throw refused;
        }
        sql(() -> batches.update(null, Wrappers.<FnbOrderBatch>lambdaUpdate()
                .eq(FnbOrderBatch::getEntityNo, batch.getEntityNo())
                .eq(FnbOrderBatch::getBatchNo, batch.getBatchNo())
                .set(FnbOrderBatch::getQuotaClaimRefs, refs)));
    }

    /**
     * 不建零售单的批次，受理之前由餐饮自己占库存；建单的由零售占。不够、问不到都作废批次、解锁购物车，和限量不够一样。
     * 只在批次还是「准备中」时占；同键重试会再调一次，不会多占。
     */
    private void holdStock(FnbOrderBatch batch, Command command) {
        if (stock == null || !"PREPARED".equals(batch.getStatus())) return;
        try {
            stock.hold(batch, command, plan -> json.writeValueAsString(
                    json.readValue(batch.getFrozenRequest(), Frozen.class).withInventory(plan)));
        } catch (RuntimeException refused) {
            // 先找菜名再作废：作废后购物车就能改了
            var reason = refused instanceof BizException known ? explained(batch, command, known) : refused;
            voidPrepared(batch);
            throw reason;
        }
    }

    /** 还没出过零售订单的批次作废：先在下单的事务里作废批次，提交后再放限量、解锁购物车。 */
    private void voidPrepared(FnbOrderBatch batch) {
        voidUnbilled(batch, "PREPARED");
    }

    private void voidUnbilled(FnbOrderBatch batch, String from) {
        abandon(batch, locked -> from.equals(locked.getStatus()), "CANCELLED");
        if ("CANCELLED".equals(reload(batch).getStatus())) releaseAbandoned(batch, false);
    }

    /**
     * 同一个批次的绑定、取消、恢复之间靠锁批次自己的行排队（原来借的是购物车那一行的锁）。
     * 一辆车同时只有一个在途批次，由锁车保证，所以不需要跨批次的锁。
     */
    private void lockBatch(FnbOrderBatch original) {
        batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, original.getEntityNo())
                .eq(FnbOrderBatch::getBatchNo, original.getBatchNo()).last("FOR UPDATE"));
    }

    private FnbCheckCart cart(String store, String number, boolean lock) {
        var query =
                Wrappers.<FnbCheckCart>lambdaQuery()
                        .eq(FnbCheckCart::getTenantNo, "MAIN")
                        .eq(FnbCheckCart::getStoreNo, store)
                        .eq(FnbCheckCart::getCartNo, number);
        if (lock) query.last("FOR UPDATE");
        var row = cartRows.selectOne(query);
        if (row == null) throw missing();
        return row;
    }

    private FnbStorePolicy storePolicy(String entity, String store) {
        // 门店策略在行业库，订单侧（主库事务）只读不锁（TDD-餐饮域迁移新库 §8-Q3 方案 A）：
        // 限量靠限售规则行与认领行的锁串行，策略按读到的版本落地。
        var policy = policyRows.current(entity, store);
        if (policy == null) throw conflict();
        return policy;
    }

    private void stamp(BaseEntity row, String entity, String actor) {
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        row.setUpdatedAt(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
    }

    private static Identity identity(FnbOrderBatch batch, String actor) {
        return new Identity(
                "MAIN",
                batch.getEntityNo(),
                batch.getStoreNo(),
                batch.getBuyerNo(),
                actor,
                batch.getPartyNo());
    }

    private static PricingSourceRef source(String cart, long version) {
        return new PricingSourceRef("FOOD", "CART", cart, version, null, null);
    }

    private static Credentials credentials(CartAccess access) {
        return new Credentials(access.sessionNo(), access.accessToken(), access.buyerNo());
    }

    private IndustryOrderPort orders() {
        var value = orders.get();
        if (value == null) throw unsupported();
        return value;
    }

    private PricingCheckoutPort pricing() {
        var value = pricing.get();
        if (value == null) throw unsupported();
        return value;
    }

    private static boolean committed(Result result) {
        return result != null
                && result.payAmountMinor() != null
                && result.currency() != null
                && !result.allocations().isEmpty()
                && !List.of("PREPARED", "RELEASED").contains(result.status());
    }

    private static void replay(FnbOrderBatch batch, String hash, String buyer, String cart) {
        if (!hash.equals(batch.getRequestHash())
                || !Objects.equals(buyer, batch.getBuyerNo())
                || !cart.equals(batch.getCartNo())) throw conflict();
    }

    private static void request(CreateDiningOrderReq req) {
        if (req == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        CartInputPolicy.key(req.cartNo());
        CartInputPolicy.key(req.quoteNo());
        if (req.version() < 0
                || req.confirmationDigest() == null
                || !req.confirmationDigest().matches("[0-9a-f]{64}")
                || req.payMode() == null
                || !List.of("PREPAY", "POSTPAY").contains(req.payMode())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    private static void buyer(CartAccess access) {
        if (access == null
                || access.buyerNo() == null
                        && (access.sessionNo() == null || access.accessToken() == null))
            throw unsupported();
    }

    private static String actor(CartAccess access) {
        return access.buyerNo() == null ? access.sessionNo() : access.buyerNo();
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw unsupported();
    }

    private static <T> T sql(Supplier<T> read) {
        return DataScopeContext.executeWithoutScope(read);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static BizException unsupported() {
        return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    private static BizException missing() {
        return BizException.of(ErrorCode.NOT_FOUND);
    }
}
