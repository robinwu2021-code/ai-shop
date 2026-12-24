package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CreateDiningSettlementReq;
import ai.neargo.shop.food.dto.DiningCheckoutBenefit;
import ai.neargo.shop.food.dto.DiningCheckoutConfirm;
import ai.neargo.shop.food.dto.DiningCheckoutQuoteVO;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import ai.neargo.shop.food.dto.DiningSettlementVO.PayMethod;
import ai.neargo.shop.food.dto.DiningSettlementVersionReq;
import ai.neargo.shop.food.dto.PayDiningSettlementReq;
import ai.neargo.shop.food.entity.FnbChargeIntent;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.ChargeIntentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.policy.ReturnOrigins;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.food.service.SalesQuotaClaimService;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.OrderBatchLock;
import ai.neargo.shop.food.service.support.PrepaidBatchAcceptance;
import ai.neargo.shop.food.service.support.PrepayTableOccupancy;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort.PayCommand;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort.PaymentVO;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort.View;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One full original root, one original payment attempt, then separately proved kitchen acceptance.
 */
public class DiningCheckoutServiceImpl implements DiningCheckoutService {
    private static final Logger LOG = LoggerFactory.getLogger(DiningCheckoutServiceImpl.class);
    private Supplier<IndustryOrderPort> businessSources;

    @Autowired(required = false)
    public void setBusinessSources(ObjectProvider<IndustryOrderPort> sources) {
        businessSources = sources::getIfAvailable;
    }

    private void requireUnamended(FnbOrderBatch batch) {
        if (businessSources == null) return;
        var owner = businessSources.get();
        if (owner == null) throw conflict();
        var current =
                owner.getForStore(
                        new Scope("MAIN", batch.getEntityNo(), batch.getStoreNo()),
                        "SYSTEM",
                        // 顾客建结帐单也走这里，登录顾客的数据范围里没有绑定表
                        sql(() -> binding(batch)).getPaymentRootNo());
        if (current.amendmentSourceHash() != null
                || current.receivableAdjustmentMinor() != null
                        && current.receivableAdjustmentMinor() != 0) throw conflict();
    }

    private CheckBusinessGuardService businessGuard;

    /** 订单改造 V2：后付一桌结帐（没装配时结帐回 503） */
    private DiningPostpayCheckout postpay;

    public void setPostpay(DiningPostpayCheckout postpay) {
        this.postpay = postpay;
    }

    private Supplier<PrepayTableOccupancy> prepayTables = () -> null;

    /** 装上后，先付堂食付清时马上核对这张桌的占用（入座时开的空帐单转给先付单），不必等后台扫描。 */
    public void setPrepayTables(Supplier<PrepayTableOccupancy> prepayTables) {
        this.prepayTables = prepayTables;
    }

    private FnbOrderBatch accepted(FnbOrderBatch batch, String orderNo, String subOrderNo) {
        var accepted = sql(() -> acceptance.accept(batch, orderNo, subOrderNo));
        var tables = prepaidDineIn(accepted) ? prepayTables.get() : null;
        if (tables != null)
            tables.afterBatchChanged(accepted.getEntityNo(), accepted.getStoreNo(), accepted.getFrozenRequest());
        return accepted;
    }

    @Override
    public DiningSettlementVO staffCheckout(
            String entity, String store, String actor, String checkNo, String key, DiningCheckoutBenefit benefit,
            DiningCheckoutConfirm confirm) {
        if (postpay == null) throw unsupported();
        return postpay.checkout(entity, store, actor, checkNo, key, benefit, confirm);
    }

    @Override
    public DiningCheckoutQuoteVO staffQuote(String entity, String store, String actor, String checkNo,
            DiningCheckoutBenefit benefit) {
        if (postpay == null) throw unsupported();
        return postpay.quote(entity, store, actor, checkNo, benefit);
    }

    @Override
    public DiningCheckoutQuoteVO staffBatchQuote(String entity, String store, String actor, String batchNo,
            long version, DiningCheckoutBenefit benefit) {
        if (postpay == null) throw unsupported();
        return postpay.quoteBatch(entity, store, actor, batchNo, version, benefit);
    }

    @Override
    public DiningSettlementVO staffBatchCheckout(String entity, String store, String actor, String batchNo,
            long version, String key, DiningCheckoutBenefit benefit, DiningCheckoutConfirm confirm) {
        if (postpay == null) throw unsupported();
        return postpay.checkoutBatch(entity, store, actor, batchNo, version, key, benefit, confirm);
    }

    @Override
    public DiningSettlementVO staffCancel(String entity, String store, String actor, String settlementNo,
            long version, String reason) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(settlementNo);
        CartInputPolicy.version(version);
        if (postpay == null) throw unsupported();
        var source = sql(() -> settlement(entity, store, settlementNo, null, false));
        if (!DiningPostpayCheckout.owns(source)) throw missing();
        return postpay.cancel(source, actor, version, reason);
    }

    private ReturnOrigins returnOrigins = ReturnOrigins.of(List.of());

    /** 付完能跳回哪些来源；没设就不收跳回地址 */
    public void setReturnOrigins(ReturnOrigins returnOrigins) {
        this.returnOrigins = returnOrigins;
    }

    @Autowired(required = false)
    public void setBusinessGuard(CheckBusinessGuardService guard) {
        businessGuard = guard;
    }

    private final CheckCartService carts;
    private final OrderBatchMapper batches;
    private final CoreOrderBindingMapper bindings;
    private final SettlementMapper settlements;
    private final SettlementItemMapper items;
    private final ChargeIntentMapper intents;
    private final SalesQuotaClaimService quotas;
    private final Supplier<IndustryCheckoutPort> core;
    private final OutboxPublisher publisher;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate write;
    private final OrderBatchLock batchLock;
    private final PrepaidBatchAcceptance acceptance;

    /** 单库：订单表与本模块的表同一个事务管理器。 */
    public DiningCheckoutServiceImpl(
            CheckCartService carts,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            SettlementMapper settlements,
            SettlementItemMapper items,
            ChargeIntentMapper intents,
            SalesQuotaClaimService quotas,
            Supplier<IndustryCheckoutPort> core,
            OutboxPublisher publisher,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager) {
        this(carts, batches, bindings, settlements, items, intents, quotas, core, publisher, json, clock, manager,
                manager);
    }

    /** @param orderManager 批次、预点单所在库（行业库）的事务管理器；{@code manager} 是本模块表所在库（交易库）的 */
    public DiningCheckoutServiceImpl(
            CheckCartService carts,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            SettlementMapper settlements,
            SettlementItemMapper items,
            ChargeIntentMapper intents,
            SalesQuotaClaimService quotas,
            Supplier<IndustryCheckoutPort> core,
            OutboxPublisher publisher,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager,
            PlatformTransactionManager orderManager) {
        this.carts = carts;
        this.batches = batches;
        this.bindings = bindings;
        this.settlements = settlements;
        this.items = items;
        this.intents = intents;
        this.quotas = quotas;
        this.core = core;
        this.publisher = publisher;
        this.json = json;
        this.clock = clock;
        this.write = new TransactionTemplate(manager);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.batchLock = new OrderBatchLock(batches, orderManager);
        this.acceptance = new PrepaidBatchAcceptance(batches, bindings, settlements, quotas, publisher, clock, orderManager);
    }

    private record Frozen(
            int schema,
            String batchNo,
            String buyerNo,
            String root,
            String sub,
            String quote,
            long sourceVersion,
            String sourceHash,
            String economicsHash,
            String confirmationDigest,
            String currency,
            long amountMinor,
            long deadlineAt) {}

    private record PayFrozen(int schema, PayDiningSettlementReq request, PayCommand command) {}

    @Override
    public DiningSettlementVO customerCreate(
            CartAccess access, String batchNo, CreateDiningSettlementReq request, String key) {
        outside();
        buyer(access);
        CartInputPolicy.key(batchNo);
        CartInputPolicy.replayKey(key);
        if (request == null) throw bad();
        hash(request.confirmationDigest());
        var batch = customerBatch(access, batchNo);
        var binding = sql(() -> binding(batch));
        String requestKey =
                PricingSnapshotHash.of(List.of("FOOD_SETTLEMENT_KEY_V1", access.buyerNo(), key));
        String requestHash =
                PricingSnapshotHash.of(
                        List.of(
                                "FOOD_SETTLEMENT_REQUEST_V1",
                                batch.getBatchNo(),
                                access.buyerNo(),
                                request));
        var replay = sql(() -> byKey(batch, requestKey));
        if (replay != null) {
            replay(replay, requestHash, access.buyerNo());
            return withPayMethods(view(replay, batch, null, false), payMethods(batch, binding));
        }
        requireUnamended(batch);
        var actual = core().get(identity(batch), binding.getPaymentRootNo());
        validate(batch, binding, actual);
        if (!request.confirmationDigest().equals(actual.confirmationDigest())
                || !request.confirmationDigest().equals(batch.getQuoteHash())
                || actual.payDeadlineAt() == null) throw conflict();
        if (!Set.of("WAIT_PAY", "PAID").contains(actual.orderStatus())) throw conflict();
        var frozen =
                new Frozen(
                        1,
                        batch.getBatchNo(),
                        access.buyerNo(),
                        actual.orderNo(),
                        actual.subOrderNo(),
                        actual.quoteNo(),
                        actual.sourceVersion(),
                        actual.sourceHash(),
                        actual.economicsHash(),
                        actual.confirmationDigest(),
                        actual.currency(),
                        actual.amountMinor(),
                        actual.payDeadlineAt());
        // 同一批次的冻结排队：先锁预点单、再由下单模块锁批次（订单对应只在锁批次时改），锁里开结帐自己的事务
        Runnable checksFirst =
                businessGuard == null
                        ? null
                        : () -> businessGuard.lockBatchChecks(
                                batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo());
        var saved =
                sql(() -> batchLock.hold(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo(), checksFirst,
                        ignored -> write.execute(status -> {
                            var lockedBinding = binding(batch);
                            if (!binding.getPaymentRootNo()
                                    .equals(lockedBinding.getPaymentRootNo())) throw conflict();
                            var existing = byKey(batch, requestKey);
                            if (existing != null) {
                                replay(existing, requestHash, access.buyerNo());
                                return existing;
                            }
                            String scope = actual.orderNo() + ":FULL";
                            if (items.activeFullScopeCount(
                                            batch.getEntityNo(),
                                            batch.getStoreNo(),
                                            actual.orderNo(),
                                            scope)
                                    != 0) throw conflict();
                            var settlement = new FnbSettlement();
                            stamp(settlement, batch.getEntityNo(), access.buyerNo());
                            settlement.setSettlementNo(BizKey.next("FSET"));
                            settlement.setEntityNo(batch.getEntityNo());
                            settlement.setStoreNo(batch.getStoreNo());
                            settlement.setCurrency(frozen.currency());
                            settlement.setDueAmount(frozen.amountMinor());
                            settlement.setStatus("FROZEN");
                            settlement.setScopeHash(PricingSnapshotHash.of(frozen));
                            settlement.setQuoteRef(frozen.quote());
                            settlement.setCoreCashierRef(frozen.root());
                            settlement.setExpiresAt(
                                    LocalDateTime.ofInstant(
                                            Instant.ofEpochMilli(frozen.deadlineAt()),
                                            ZoneOffset.UTC));
                            settlement.setRequestKey(requestKey);
                            settlement.setRequestHash(requestHash);
                            settlement.setBuyerNo(access.buyerNo());
                            settlement.setRequestSnapshot(json.writeValueAsString(frozen));
                            settlements.insert(settlement);
                            var item = new FnbSettlementItem();
                            stamp(item, batch.getEntityNo(), access.buyerNo());
                            item.setEntityNo(batch.getEntityNo());
                            item.setScopeNo(BizKey.next("FSCP"));
                            item.setSettlementNo(settlement.getSettlementNo());
                            item.setCheckNo(batch.getCheckNo());
                            item.setPaymentRootNo(actual.orderNo());
                            item.setStoreOrderNo(actual.subOrderNo());
                            item.setAllocationRef(actual.economicsHash());
                            item.setDueAmount(actual.amountMinor());
                            item.setCoreVersion(actual.economicsHash());
                            item.setScopeKey(scope);
                            items.insert(item);
                            settlementChanged(settlement, batch, actual.subOrderNo(), "STARTED");
                            return settlement;
                        })));
        return view(saved, batch, actual, false);
    }

    @Override
    public DiningSettlementVO customerGet(CartAccess access, String number) {
        outside();
        var source = customerSettlement(access, number);
        var batch = customerBatch(access, frozen(source).batchNo());
        var actual = core().get(identity(batch), frozen(source).root());
        exact(source, batch, actual);
        return view(source, batch, actual, false);
    }

    @Override
    public DiningSettlementVO customerPay(
            CartAccess access, String number, PayDiningSettlementReq request, String key) {
        outside();
        buyer(access);
        CartInputPolicy.replayKey(key);
        if (request == null) throw bad();
        CartInputPolicy.version(request.version());
        hash(request.confirmationDigest());
        CartInputPolicy.key(request.payChannel());
        returnOrigins.require(request.returnUrl());
        var source = customerSettlement(access, number);
        var batch = customerBatch(access, frozen(source).batchNo());
        requireUnamended(batch);
        var frozen = frozen(source);
        if (!frozen.confirmationDigest().equals(request.confirmationDigest())) throw conflict();
        String requestKey =
                PricingSnapshotHash.of(List.of("FOOD_CHARGE_KEY_V1", access.buyerNo(), key));
        String digest =
                PricingSnapshotHash.of(
                        // 跳回地址不算付款内容：重放换了地址仍回到同一笔，用第一次的地址
                        List.of("FOOD_CHARGE_REQUEST_V1", number, access.buyerNo(), request.withoutReturnUrl()));
        var command =
                new PayCommand(
                        identity(batch),
                        frozen.root(),
                        frozen.quote(),
                        new PricingSourceRef(
                                "FOOD",
                                "CART",
                                batch.getCartNo(),
                                batch.getCartVersion(),
                                null,
                                null),
                        frozen.confirmationDigest(),
                        request.payChannel(),
                        request.returnUrl());
        var existingCharge = sql(() -> byChargeKey(source, requestKey));
        if (existingCharge == null) {
            var available = core().get(identity(batch), frozen.root());
            exact(source, batch, available);
            if (frozen.amountMinor() != 0
                    && available.channels().stream()
                            .noneMatch(
                                    c ->
                                            c.available()
                                                    && request.payChannel().equals(c.payChannel())))
                throw unsupported();
        }
        var intent =
                transaction(
                        () -> {
                            var locked =
                                    settlement(
                                            source.getEntityNo(),
                                            source.getStoreNo(),
                                            number,
                                            access.buyerNo(),
                                            true);
                            var original = byChargeKey(locked, requestKey);
                            if (original != null) {
                                if (!digest.equals(original.getRequestHash())) throw conflict();
                                return original;
                            }
                            if (!"FROZEN".equals(locked.getStatus())
                                    || !Objects.equals(locked.getVersion(), request.version())
                                    || chargeCount(locked) != 0) throw conflict();
                            var row = new FnbChargeIntent();
                            stamp(row, locked.getEntityNo(), access.buyerNo());
                            row.setEntityNo(locked.getEntityNo());
                            row.setIntentNo(BizKey.next("FCHG"));
                            row.setSettlementNo(number);
                            row.setKind("PAY");
                            row.setRequestKey(requestKey);
                            row.setRequestHash(digest);
                            row.setStatus("PREPARED");
                            row.setRequestSnapshot(
                                    json.writeValueAsString(new PayFrozen(1, request, command)));
                            intents.insert(row);
                            locked.setStatus("COLLECTING");
                            update(locked);
                            return row;
                        });
        // 同一次付款再点一遍也交给交易核心：它先查单，未付时才按支付侧的能力重取同一笔的参数，不会多出一笔
        boolean confirmed =
                transaction(
                        () -> {
                            var locked = charge(source, intent.getIntentNo(), true);
                            if ("PREPARED".equals(locked.getStatus())) {
                                locked.setStatus("SENT");
                                update(locked);
                            }
                            return "CONFIRMED".equals(locked.getStatus());
                        });
        final View actual;
        try {
            actual =
                    confirmed
                            ? core().queryPayment(identity(batch), frozen.root())
                            : core().pay(
                                    json.readValue(intent.getRequestSnapshot(), PayFrozen.class)
                                            .command());
        } catch (RuntimeException unknown) {
            LOG.warn("[food] 结帐单 {} 发起付款没有结果，记为未知：{}", source.getSettlementNo(), unknown.toString(), unknown);
            transaction(
                    () -> {
                        var locked = charge(source, intent.getIntentNo(), true);
                        if (!"CONFIRMED".equals(locked.getStatus())) {
                            locked.setStatus("UNKNOWN");
                            update(locked);
                        }
                        return null;
                    });
            return pending(reload(source), batch, intent);
        }
        financial(source, batch, actual);
        return view(reload(source), batch, actual, false);
    }

    @Override
    public DiningSettlementVO customerQuery(CartAccess access, String number) {
        outside();
        var source = customerSettlement(access, number);
        var batch = customerBatch(access, frozen(source).batchNo());
        var actual = core().queryPayment(identity(batch), frozen(source).root());
        financial(source, batch, actual);
        return view(reload(source), batch, actual, false);
    }

    @Override
    public DiningSettlementVO customerFinalize(CartAccess access, String number) {
        outside();
        var source = customerSettlement(access, number);
        var batch = customerBatch(access, frozen(source).batchNo());
        var actual = core().finalizeCheckout(identity(batch), frozen(source).root());
        exact(source, batch, actual);
        financial(source, batch, actual);
        if (!actual.readyToAccept() || !cashSuccess(actual))
            return view(reload(source), batch, actual, false);
        // 结帐单「已结清」是终态（只有已冻结的能取消）：锁外确认，受理交给下单模块
        var settled = sql(() -> settlement(source.getEntityNo(), source.getStoreNo(), number, access.buyerNo(), false));
        if (!"SETTLED".equals(settled.getStatus())) throw conflict();
        var accepted = accepted(batch, actual.orderNo(), actual.subOrderNo());
        // 先付堂食付清受理后才关车（绑定时没关，见 TDD-餐饮先付堂食 §2.2）。没关成时车停在「提交中」，
        // 购物车的超时补做看到批次已受理会关掉。
        if (prepaidDineIn(accepted)) {
            try {
                carts.closePlaced(accepted.getEntityNo(), accepted.getStoreNo(), accepted.getCartNo(),
                        accepted.getBuyerNo());
            } catch (RuntimeException later) {
                LOG.warn("[food] 先付堂食受理后关车没成，交给超时补做：{} {}", accepted.getBatchNo(), later.toString());
            }
        }
        return view(reload(source), accepted, actual, true);
    }

    @Override
    public DiningSettlementVO customerCancel(
            CartAccess access, String number, DiningSettlementVersionReq request) {
        outside();
        if (request == null) throw bad();
        CartInputPolicy.version(request.version());
        var source = customerSettlement(access, number);
        var batch = customerBatch(access, frozen(source).batchNo());
        if ("CANCELLED".equals(source.getStatus())) return view(source, batch, null, false);
        var actual = core().get(identity(batch), frozen(source).root());
        exact(source, batch, actual);
        if (actual.payment() == null
                || !"NOT_STARTED".equals(actual.payment().status())
                || actual.payment().outTradeNo() != null
                || !"WAIT_PAY".equals(actual.orderStatus())) throw conflict();
        var cancelled =
                transaction(
                        () -> {
                            var locked =
                                    settlement(
                                            source.getEntityNo(),
                                            source.getStoreNo(),
                                            number,
                                            access.buyerNo(),
                                            true);
                            if ("CANCELLED".equals(locked.getStatus())) return locked;
                            if (!"FROZEN".equals(locked.getStatus())
                                    || !Objects.equals(locked.getVersion(), request.version())
                                    || chargeCount(locked) != 0) throw conflict();
                            locked.setStatus("CANCELLED");
                            update(locked);
                            settlementChanged(locked, batch, actual.subOrderNo(), "CANCELLED");
                            return locked;
                        });
        return view(cancelled, batch, actual, false);
    }

    /**
     * 先付超时（TDD-餐饮先付堂食 §2.7 第 3a 步）：零售订单已关，冻结或收款中的结帐单取消，只写结帐单表。
     * 已有确认收款的不动（零售已付就不会关单，到这里是账不平，要人看）。
     */
    @Override
    public String openSettlementNo(String entity, String store, String buyerNo, String root) {
        var row = sql(() -> settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getBuyerNo, buyerNo)
                .eq(FnbSettlement::getCoreCashierRef, root)
                .ne(FnbSettlement::getStatus, "CANCELLED")
                .orderByDesc(FnbSettlement::getId)
                .last("LIMIT 1")));
        return row == null ? null : row.getSettlementNo();
    }

    @Override
    public Instant payDeadline(String entity, String store, String batchNo) {
        outside();
        try {
            var batch = sql(() -> batch(entity, store, batchNo));
            var root = sql(() -> binding(batch)).getPaymentRootNo();
            var deadline = core().get(identity(batch), root).payDeadlineAt();
            return deadline == null ? null : Instant.ofEpochMilli(deadline);
        } catch (RuntimeException unavailable) {
            // 截止时间只是展示，读不到不挡看单
            LOG.warn("先付单付款截止读不到 batch={} reason={}", batchNo, unavailable.toString());
            return null;
        }
    }

    @Override
    public int cancelClosedUnpaid(String entity, String store, String root) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(root);
        return transaction(() -> {
            int cancelled = 0;
            for (var row : settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                    .eq(FnbSettlement::getTenantNo, "MAIN")
                    .eq(FnbSettlement::getEntityNo, entity)
                    .eq(FnbSettlement::getStoreNo, store)
                    .eq(FnbSettlement::getCoreCashierRef, root)
                    .in(FnbSettlement::getStatus, "FROZEN", "COLLECTING")
                    .last("FOR UPDATE"))) {
                if (intents.selectCount(Wrappers.<FnbChargeIntent>lambdaQuery()
                        .eq(FnbChargeIntent::getTenantNo, "MAIN")
                        .eq(FnbChargeIntent::getEntityNo, entity)
                        .eq(FnbChargeIntent::getSettlementNo, row.getSettlementNo())
                        .eq(FnbChargeIntent::getStatus, "CONFIRMED")) != 0) throw conflict();
                row.setStatus("CANCELLED");
                update(row);
                var frozen = frozen(row);
                settlementChanged(row, batch(entity, store, frozen.batchNo()), frozen.sub(), "CANCELLED");
                cancelled++;
            }
            return cancelled;
        });
    }

    /**
     * 先付堂食、自提已在零售付清、不经顾客结帐单（第 5 步：店员当面收，或顾客扫店员出的码）：顾客还没开始付的结帐单取消，
     * 受理批次（下单模块的受理，在批次库的事务里），再关车。顾客线上付着的结帐单不动，照常由完成付款收尾。
     * 顾客自己下的自提：只有店员当面收清、库存也确认给它了才在这里受理，线上付的仍由结帐单收尾。
     */
    @Override
    public boolean acceptPaidPrepay(String entity, String store, String batchNo, String root, String storeOrderNo) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(batchNo);
        CartInputPolicy.key(root);
        CartInputPolicy.key(storeOrderNo);
        var batch = sql(() -> batch(entity, store, batchNo));
        if (!"PREPAY".equals(batch.getPayMode()) || !Set.of("DINE_IN", "PICKUP").contains(batch.getFulfillment())
                || batch.getCheckNo() != null) throw conflict();
        if ("PICKUP".equals(batch.getFulfillment()) && !"MERCHANT".equals(batch.getActorRealm())
                && !core().counterPaidReady(identity(batch), root)) return false;
        transaction(() -> {
            for (var row : settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                    .eq(FnbSettlement::getTenantNo, "MAIN")
                    .eq(FnbSettlement::getEntityNo, entity)
                    .eq(FnbSettlement::getStoreNo, store)
                    .eq(FnbSettlement::getCoreCashierRef, root)
                    .eq(FnbSettlement::getStatus, "FROZEN")
                    .last("FOR UPDATE"))) {
                if (chargeCount(row) != 0) continue;
                row.setStatus("CANCELLED");
                update(row);
                settlementChanged(row, batch, storeOrderNo, "CANCELLED");
            }
            return null;
        });
        var accepted = accepted(batch, root, storeOrderNo);
        try {
            // 与绑定时关车同一个操作人（下单的人）
            carts.closePlaced(entity, store, accepted.getCartNo(), accepted.getOperatorNo());
        } catch (RuntimeException later) {
            LOG.warn("[food] 先付堂食受理后关车没成，交给超时补做：{} {}", accepted.getBatchNo(), later.toString());
        }
        return true;
    }

    @Override
    public DiningSettlementVO staffGet(String entity, String store, String actor, String number) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(number);
        var source = sql(() -> settlement(entity, store, number, null, false));
        if (DiningPostpayCheckout.owns(source)) {
            if (postpay == null) throw unsupported();
            return postpay.get(source);
        }
        var batch = sql(() -> batch(entity, store, frozen(source).batchNo()));
        return view(
                source, batch, null,
                false); // Staff read never receives a consumer's gateway credentials.
    }

    @Override
    public DiningSettlementVO recoverOriginal(String entity, String store, String number) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(number);
        FnbSettlement original = sql(() -> settlement(entity, store, number, null, false));
        if (DiningPostpayCheckout.owns(original)) {
            if (postpay == null) throw unsupported();
            return postpay.recover(original);
        }
        CartInputPolicy.key(original.getBuyerNo());
        frozen(original); // Original consent/full scope must still verify before any owner query
        // or projection.
        // These are the persisted consenting buyer's credentials, not a synthetic login or a new
        // pay request.
        return customerFinalize(new CartAccess(null, null, original.getBuyerNo()), number);
    }

    private void financial(FnbSettlement source, FnbOrderBatch batch, View actual) {
        exact(source, batch, actual);
        if ("CANCELLED".equals(source.getStatus())) return;
        transaction(
                () -> {
                    var locked =
                            settlement(
                                    source.getEntityNo(),
                                    source.getStoreNo(),
                                    source.getSettlementNo(),
                                    source.getBuyerNo(),
                                    true);
                    if ("CANCELLED".equals(locked.getStatus())) return null;
                    var charges =
                            intents.selectList(
                                    Wrappers.<FnbChargeIntent>lambdaQuery()
                                            .eq(FnbChargeIntent::getTenantNo, "MAIN")
                                            .eq(FnbChargeIntent::getEntityNo, source.getEntityNo())
                                            .eq(
                                                    FnbChargeIntent::getSettlementNo,
                                                    source.getSettlementNo())
                                            .last("FOR UPDATE"));
                    if (charges.size() > 1) throw conflict();
                    if (cashSuccess(actual)) {
                        if (!"SETTLED".equals(locked.getStatus())) {
                            locked.setStatus("SETTLED");
                            update(locked);
                            settlementChanged(locked, batch, actual.subOrderNo(), "SETTLED");
                        }
                        for (var charge : charges) {
                            if (charge.getCoreReference() != null
                                    && !charge.getCoreReference()
                                            .equals(actual.payment().outTradeNo()))
                                throw conflict();
                            charge.setCoreReference(actual.payment().outTradeNo());
                            charge.setStatus("CONFIRMED");
                            update(charge);
                        }
                    } else {
                        for (var charge : charges)
                            if (!"CONFIRMED".equals(charge.getStatus())) {
                                if (actual.payment() != null
                                        && actual.payment().outTradeNo() != null) {
                                    if (charge.getCoreReference() != null
                                            && !charge.getCoreReference()
                                                    .equals(actual.payment().outTradeNo()))
                                        throw conflict();
                                    charge.setCoreReference(actual.payment().outTradeNo());
                                }
                                charge.setStatus("UNKNOWN");
                                update(charge);
                            }
                    }
                    return null;
                });
    }

    private FnbOrderBatch customerBatch(CartAccess access, String number) {
        buyer(access);
        CartInputPolicy.key(number);
        var batch =
                sql(
                        () ->
                                batches.selectOne(
                                        Wrappers.<FnbOrderBatch>lambdaQuery()
                                                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                                                .eq(FnbOrderBatch::getBatchNo, number)
                                                .eq(FnbOrderBatch::getBuyerNo, access.buyerNo())));
        if (batch == null) throw missing();
        if (!"PREPAY".equals(batch.getPayMode())
                || !Set.of("BOUND", "ACCEPTED").contains(batch.getStatus())) throw unsupported();
        if (prepaidDineIn(batch)) {
            // 先付堂食（TDD-餐饮先付堂食 §2.8 第 2 步）：桌车是同桌共用、凭桌码会话看的，付款人不一定建过车，
            // 恢复作业也没有会话凭证；批次按提交人（买家）查到就是本人，不再回头核对车。
            if (batch.getCheckNo() != null) throw unsupported();
            return batch;
        }
        var cart = carts.customerGetCart(batch.getCartNo(), access).cart();
        if (cart == null
                || !batch.getStoreNo().equals(cart.storeNo())
                || !"H5".equals(batch.getSource())
                || !"PICKUP".equals(batch.getFulfillment())) throw unsupported();
        return batch;
    }

    private FnbSettlement customerSettlement(CartAccess access, String number) {
        buyer(access);
        CartInputPolicy.key(number);
        var source =
                sql(
                        () ->
                                settlements.selectOne(
                                        Wrappers.<FnbSettlement>lambdaQuery()
                                                .eq(FnbSettlement::getTenantNo, "MAIN")
                                                .eq(FnbSettlement::getSettlementNo, number)
                                                .eq(FnbSettlement::getBuyerNo, access.buyerNo())));
        if (source == null || source.getRequestSnapshot() == null) throw missing();
        return source;
    }

    private FnbSettlement settlement(
            String entity, String store, String number, String buyer, boolean lock) {
        var query =
                Wrappers.<FnbSettlement>lambdaQuery()
                        .eq(FnbSettlement::getTenantNo, "MAIN")
                        .eq(FnbSettlement::getEntityNo, entity)
                        .eq(FnbSettlement::getStoreNo, store)
                        .eq(FnbSettlement::getSettlementNo, number);
        if (buyer != null) query.eq(FnbSettlement::getBuyerNo, buyer);
        if (lock) query.last("FOR UPDATE");
        var source = settlements.selectOne(query);
        if (source == null || source.getRequestSnapshot() == null) throw missing();
        return source;
    }

    private FnbOrderBatch batch(String entity, String store, String number) {
        var query =
                Wrappers.<FnbOrderBatch>lambdaQuery()
                        .eq(FnbOrderBatch::getTenantNo, "MAIN")
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .eq(FnbOrderBatch::getBatchNo, number);
        var row = batches.selectOne(query);
        if (row == null) throw missing();
        return row;
    }

    private FnbCoreOrderBinding binding(FnbOrderBatch batch) {
        var query =
                Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                        .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                        .eq(FnbCoreOrderBinding::getEntityNo, batch.getEntityNo())
                        .eq(FnbCoreOrderBinding::getBatchNo, batch.getBatchNo())
                        .eq(FnbCoreOrderBinding::getStatus, "BOUND");
        var row = bindings.selectOne(query);
        if (row == null) throw conflict();
        return row;
    }

    private FnbSettlement byKey(FnbOrderBatch batch, String key) {
        return settlements.selectOne(
                Wrappers.<FnbSettlement>lambdaQuery()
                        .eq(FnbSettlement::getTenantNo, "MAIN")
                        .eq(FnbSettlement::getEntityNo, batch.getEntityNo())
                        .eq(FnbSettlement::getStoreNo, batch.getStoreNo())
                        .eq(FnbSettlement::getRequestKey, key));
    }

    private FnbChargeIntent byChargeKey(FnbSettlement source, String key) {
        return intents.selectOne(
                Wrappers.<FnbChargeIntent>lambdaQuery()
                        .eq(FnbChargeIntent::getTenantNo, "MAIN")
                        .eq(FnbChargeIntent::getEntityNo, source.getEntityNo())
                        .eq(FnbChargeIntent::getSettlementNo, source.getSettlementNo())
                        .eq(FnbChargeIntent::getRequestKey, key));
    }

    private FnbChargeIntent charge(FnbSettlement source, String number, boolean lock) {
        var query =
                Wrappers.<FnbChargeIntent>lambdaQuery()
                        .eq(FnbChargeIntent::getTenantNo, "MAIN")
                        .eq(FnbChargeIntent::getEntityNo, source.getEntityNo())
                        .eq(FnbChargeIntent::getSettlementNo, source.getSettlementNo())
                        .eq(FnbChargeIntent::getIntentNo, number);
        if (lock) query.last("FOR UPDATE");
        var row = intents.selectOne(query);
        if (row == null) throw conflict();
        return row;
    }

    private long chargeCount(FnbSettlement source) {
        return intents.selectCount(
                Wrappers.<FnbChargeIntent>lambdaQuery()
                        .eq(FnbChargeIntent::getTenantNo, "MAIN")
                        .eq(FnbChargeIntent::getEntityNo, source.getEntityNo())
                        .eq(FnbChargeIntent::getSettlementNo, source.getSettlementNo()));
    }

    private Frozen frozen(FnbSettlement source) {
        if (source.getRequestSnapshot() == null) throw unsupported();
        var frozen = json.readValue(source.getRequestSnapshot(), Frozen.class);
        if (frozen.schema() != 1
                || !Objects.equals(source.getBuyerNo(), frozen.buyerNo())
                || !Objects.equals(source.getScopeHash(), PricingSnapshotHash.of(frozen)))
            throw conflict();
        return frozen;
    }

    private void validate(FnbOrderBatch batch, FnbCoreOrderBinding binding, View actual) {
        if (actual == null
                || !binding.getPaymentRootNo().equals(actual.orderNo())
                || !binding.getStoreOrderNo().equals(actual.subOrderNo())
                || !batch.getQuoteRef().equals(actual.quoteNo())
                || batch.getCartVersion() != actual.sourceVersion()
                || actual.amountMinor() < 0
                || actual.currency() == null
                || !actual.currency().matches("[A-Z]{3}")
                || actual.economicsHash() == null
                || !actual.economicsHash().matches("[0-9a-f]{64}")) throw conflict();
    }

    private void exact(FnbSettlement source, FnbOrderBatch batch, View actual) {
        var frozen = frozen(source);
        if (actual == null
                || !frozen.batchNo().equals(batch.getBatchNo())
                || !frozen.root().equals(actual.orderNo())
                || !frozen.sub().equals(actual.subOrderNo())
                || !frozen.quote().equals(actual.quoteNo())
                || frozen.sourceVersion() != actual.sourceVersion()
                || !frozen.sourceHash().equals(actual.sourceHash())
                || !frozen.economicsHash().equals(actual.economicsHash())
                || !frozen.confirmationDigest().equals(actual.confirmationDigest())
                || !frozen.currency().equals(actual.currency())
                || frozen.amountMinor() != actual.amountMinor()) throw conflict();
    }

    private DiningSettlementVO view(
            FnbSettlement source, FnbOrderBatch batch, View actual, boolean accepted) {
        var frozen = frozen(source);
        return new DiningSettlementVO(
                source.getSettlementNo(),
                source.getStoreNo(),
                batch.getBatchNo(),
                batch.getCheckNo(),
                frozen.root(),
                frozen.sub(),
                source.getStatus(),
                source.getCurrency(),
                source.getDueAmount(),
                source.getScopeHash(),
                frozen.confirmationDigest(),
                source.getVersion(),
                batch.getStatus(),
                actual == null ? null : actual.orderStatus(),
                actual == null ? null : actual.payment(),
                accepted && "ACCEPTED".equals(batch.getStatus()),
                null,
                actual == null ? null : payMethods(actual), null);
    }

    /** 交易核心已按这家店、这张单的币种与已选的通道判过能不能付，这里只取能付的。 */
    private static List<PayMethod> payMethods(View actual) {
        return actual.channels().stream().filter(channel -> channel.available())
                .map(channel -> new PayMethod(channel.payChannel(),
                        channel.name() == null ? channel.payChannel() : channel.name()))
                .toList();
    }

    /** 重放建单不重新核对来源，只补支付方式；取不到不影响把原来那张结帐单还给顾客。 */
    private List<PayMethod> payMethods(FnbOrderBatch batch, FnbCoreOrderBinding binding) {
        try {
            return payMethods(core().get(identity(batch), binding.getPaymentRootNo()));
        } catch (RuntimeException unavailable) {
            LOG.warn("[food] 批次 {} 的支付方式取不到：{}", batch.getBatchNo(), unavailable.toString());
            return List.of();
        }
    }

    private static DiningSettlementVO withPayMethods(DiningSettlementVO base, List<PayMethod> methods) {
        return new DiningSettlementVO(base.settlementNo(), base.storeNo(), base.batchNo(), base.checkNo(),
                base.orderNo(), base.subOrderNo(), base.status(), base.currency(), base.dueMinor(), base.scopeHash(),
                base.confirmationDigest(), base.version(), base.batchStatus(), base.coreOrderStatus(), base.payment(),
                base.readyToAccept(), base.storeOrderNo(), methods, base.discounts());
    }

    private DiningSettlementVO pending(
            FnbSettlement source, FnbOrderBatch batch, FnbChargeIntent original) {
        var intent = sql(() -> charge(source, original.getIntentNo(), false));
        var command = json.readValue(intent.getRequestSnapshot(), PayFrozen.class).command();
        var base = view(source, batch, null, false);
        return new DiningSettlementVO(
                base.settlementNo(),
                base.storeNo(),
                base.batchNo(),
                base.checkNo(),
                base.orderNo(),
                base.subOrderNo(),
                base.status(),
                base.currency(),
                base.dueMinor(),
                base.scopeHash(),
                base.confirmationDigest(),
                base.version(),
                base.batchStatus(),
                base.coreOrderStatus(),
                new PaymentVO(
                        intent.getCoreReference(), command.payChannel(), "UNKNOWN", Map.of(), null),
                false);
    }

    private static boolean cashSuccess(View actual) {
        return actual != null
                && "PAID".equals(actual.orderStatus())
                && actual.payment() != null
                && "SUCCESS".equals(actual.payment().status())
                && actual.payment().outTradeNo() != null
                && !actual.payment().outTradeNo().isBlank();
    }

    private static Identity identity(FnbOrderBatch batch) {
        return new Identity(
                "MAIN",
                batch.getEntityNo(),
                batch.getStoreNo(),
                batch.getBuyerNo(),
                batch.getBuyerNo());
    }

    private static void replay(FnbSettlement source, String hash, String buyer) {
        if (!hash.equals(source.getRequestHash()) || !buyer.equals(source.getBuyerNo()))
            throw conflict();
    }

    private FnbSettlement reload(FnbSettlement source) {
        return sql(
                () ->
                        settlement(
                                source.getEntityNo(),
                                source.getStoreNo(),
                                source.getSettlementNo(),
                                source.getBuyerNo(),
                                false));
    }

    private <T> T transaction(Supplier<T> action) {
        return sql(() -> write.execute(status -> action.get()));
    }

    private static <T> T sql(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }

    private void update(FnbSettlement source) {
        source.setUpdatedAt(now());
        if (settlements.updateById(source) != 1) throw conflict();
    }

    private void update(FnbChargeIntent source) {
        source.setUpdatedAt(now());
        if (intents.updateById(source) != 1) throw conflict();
    }

    private void stamp(BaseEntity row, String entity, String actor) {
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(now());
        row.setUpdatedAt(now());
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private IndustryCheckoutPort core() {
        var value = core.get();
        if (value == null) throw unsupported();
        return value;
    }

    /**
     * 先付堂食结帐单的「结帐变了」，在写结帐单的事务里发，按批次分流（TDD-餐饮先付堂食 §2.6）。
     * 自提、外送的先付结帐单不发：没有桌，也不让门店配给后付结帐的通知规则意外命中。
     */
    private void settlementChanged(FnbSettlement row, FnbOrderBatch batch, String storeOrderNo, String action) {
        if (publisher == null || !prepaidDineIn(batch) || batch.getCheckNo() != null) return;
        publisher.publish(new DiningSettlementChanged(row.getEntityNo(), row.getStoreNo(), null, row.getSettlementNo(),
                        storeOrderNo, action, batch.getBatchNo()),
                new PublishOptions("FOOD:BATCH:" + batch.getBatchNo(), 1));
    }

    private static boolean prepaidDineIn(FnbOrderBatch batch) {
        return "PREPAY".equals(batch.getPayMode()) && "DINE_IN".equals(batch.getFulfillment());
    }

    private static void buyer(CartAccess access) {
        if (access == null
                || access.buyerNo() == null
                || access.sessionNo() != null
                || access.accessToken() != null) throw unsupported();
        CartInputPolicy.key(access.buyerNo());
    }

    private static void hash(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) throw bad();
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw unsupported();
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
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
