package ai.neargo.shop.trade.placement.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.OrderPlacementPort;
import ai.neargo.shop.spi.trade.VisitPort;
import ai.neargo.shop.store.entity.OrdExecution;
import ai.neargo.shop.store.entity.OrdFulfillmentUnit;
import ai.neargo.shop.store.entity.OrdItem;
import ai.neargo.shop.store.entity.OrdPayGroup;
import ai.neargo.shop.store.entity.OrdPriceQuote;
import ai.neargo.shop.store.entity.OrdPriceQuoteLine;
import ai.neargo.shop.store.entity.OrdStoreOrder;
import ai.neargo.shop.store.mapper.FulfillmentMappers;
import ai.neargo.shop.store.mapper.OrderMappers;
import ai.neargo.shop.store.mapper.QuoteMappers;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.payment.PaymentContext;
import ai.neargo.shop.trade.order.machine.payment.PaymentEvent;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.policy.QuoteConfirmationDigest;
import ai.neargo.shop.trade.state.TradeStates;
import ai.neargo.shop.trade.visit.port.VisitPortImpl;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ai.neargo.shop.trade.order.projection.StoreOrderProjection;
import ai.neargo.shop.trade.order.projection.StoreOrderChannel;

/**
 * T1 开单（TDD-主干挂接端口 §2.6）。只用交易句柄，单库单事务；不新增表或列（12-04 用户定「只考虑零售部分的需求」）。
 *
 * <p>来源落在子订单现有列上：业务键摘要 → {@code source_operation_no}（{@code uk_sub_checkout_operation} 保证唯一），
 * {@code sourceType}/{@code sourceNo}/{@code sourceRevision} → {@code source_system}/{@code channel_order_no}/
 * {@code external_revision}（与渠道单同义：订单来源、来源单号、来源修订号）。{@code lineKey} → {@code ord_item.client_line_ref}。
 */
@Service
@ConditionalOnProperty(name = "shop.store.mappers.trade.enabled", havingValue = "true")
public class OrderPlacementPortImpl implements OrderPlacementPort {

    /** 订单改造 D2：建单后刷新门店订单的投影列（测试里手工构造时可以没有） */
    private StoreOrderProjection projection;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProjection(StoreOrderProjection projection) {
        this.projection = projection;
    }
    static final String WAIT_PAY = "WAIT_PAY";
    static final String CANCELLED = "CANCELLED";
    private static final Set<String> UNPAID = TradeStates.UNPAID;
    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final OrderMappers.PayGroupMapper orders;
    private final OrderMappers.StoreOrderMapper subOrders;
    private final OrderMappers.ItemMapper items;
    private final QuoteMappers.PriceQuoteMapper quotes;
    private final QuoteMappers.PriceQuoteLineMapper quoteLines;
    private final FulfillmentMappers.FulfillmentUnitMapper units;
    private final FulfillmentMappers.ExecutionMapper executions;
    private final VisitPortImpl visits;

    public OrderPlacementPortImpl(OrderMappers.PayGroupMapper orders, OrderMappers.StoreOrderMapper subOrders,
            OrderMappers.ItemMapper items, QuoteMappers.PriceQuoteMapper quotes,
            QuoteMappers.PriceQuoteLineMapper quoteLines, FulfillmentMappers.FulfillmentUnitMapper units,
            FulfillmentMappers.ExecutionMapper executions, VisitPortImpl visits) {
        this.orders = orders;
        this.subOrders = subOrders;
        this.items = items;
        this.quotes = quotes;
        this.quoteLines = quoteLines;
        this.units = units;
        this.executions = executions;
        this.visits = visits;
    }

    // —— 开单 ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Placement place(Place c) {
        Identity id = c.identity();
        requireIdentity(id);
        requireKey(c.key());
        ref(c.caller(), 16);
        if (!PREPAY.equals(c.mode()) && !POSTPAY.equals(c.mode())) throw bad();
        if (c.lines() == null || c.lines().isEmpty()) throw bad();
        Set<String> keys = new HashSet<>();
        for (Line l : c.lines()) {
            ref(l.lineKey(), 64);
            ref(l.skuNo(), 32);
            ref(l.lineKind(), 16);
            ref(l.quoteLineRef(), 32);
            if (l.quantity() == null || l.quantity().signum() <= 0 || !keys.add(l.lineKey())) throw bad();
        }
        String operationNo = operationNo(id, c.key());
        OrdStoreOrder sub = byOperation(id.tenantNo(), operationNo);
        if (sub == null) {
            supersedeOlderRevisions(id, c.key());
        } else if (!Objects.equals(sub.getCaller(), c.caller()) || !Objects.equals(sub.getPayMode(), c.mode())
                || !Objects.equals(sub.getVisitNo(), c.checkNo())) {
            throw conflict();
        }

        List<Line> fresh = new ArrayList<>();
        Map<String, OrdItem> placed = new HashMap<>();
        if (sub != null) {
            for (OrdItem it : itemsOf(sub.getStoreOrderNo())) placed.put(it.getClientLineRef(), it);
        }
        for (Line l : c.lines()) {
            OrdItem it = placed.get(l.lineKey());
            if (it == null) {
                fresh.add(l);
            } else if (!sameLine(it, l)) {
                throw conflict();
            }
        }
        if (fresh.isEmpty()) return view(sub, true);
        if (sub != null && !UNPAID.contains(sub.getStatus())) throw conflict();
        if (sub != null && sub.getPayGroupNo() != null && sealed(sub.getTenantNo(), sub.getPayGroupNo())) throw conflict();

        OrdPriceQuote quote = activeQuote(id, c.quoteNo(), c.confirmationDigest());
        Map<String, OrdPriceQuoteLine> priced = quoteLinesOf(quote, fresh);
        if (sub == null) sub = newSubOrder(c, operationNo, quote);

        long goods = 0, discount = 0, fee = 0, pay = 0;
        List<VisitPort.LineRef> toVisit = new ArrayList<>();
        for (Line l : fresh) {
            OrdPriceQuoteLine q = priced.get(l.quoteLineRef());
            OrdItem it = newItem(sub, l, q);
            items.insert(it);
            goods += nz(q.getGoodsMinor());
            discount += nz(q.getActivityDiscountMinor()) + nz(q.getCouponDiscountMinor()) + nz(q.getManualDiscountMinor())
                    + nz(q.getPointsDiscountMinor()) + nz(q.getWaiverMinor()) - nz(q.getPriceAdjustmentMinor());
            fee += nz(q.getFeeMinor());
            pay += nz(q.getReceivableMinor());
            if (SERVICE.equals(l.lineKind())) units.insert(newUnit(sub, it, l));
            toVisit.add(new VisitPort.LineRef(sub.getStoreOrderNo(), it.getLineNo(), l.quantity(), l.uom(), null));
        }
        int n = subOrders.update(null, Wrappers.<OrdStoreOrder>lambdaUpdate()
                .eq(OrdStoreOrder::getId, sub.getId()).in(OrdStoreOrder::getStatus, UNPAID)
                .setSql("goods_amount = goods_amount + " + goods)
                .setSql("discount_amount = discount_amount + " + discount)
                .setSql("fee_minor = fee_minor + " + fee)
                .setSql("pay_amount = pay_amount + " + pay)
                .setSql("version = version + 1")
                .set(OrdStoreOrder::getQuoteNo, quote.getQuoteNo())
                .set(OrdStoreOrder::getUpdatedBy, id.actorNo()));
        if (n != 1) throw conflict();
        if (sub.getPayGroupNo() != null) {
            orders.update(null, Wrappers.<OrdPayGroup>lambdaUpdate()
                    .eq(OrdPayGroup::getPayGroupNo, sub.getPayGroupNo())
                    .setSql("goods_amount = goods_amount + " + goods)
                    .setSql("discount_amount = discount_amount + " + discount)
                    .setSql("fee_minor = fee_minor + " + fee)
                    .setSql("pay_amount = pay_amount + " + pay)
                    .setSql("version = version + 1"));
        }
        if (quotes.update(null, Wrappers.<OrdPriceQuote>lambdaUpdate()
                .eq(OrdPriceQuote::getId, quote.getId()).eq(OrdPriceQuote::getStatus, PriceQuoteStatus.ACTIVE)
                .set(OrdPriceQuote::getStatus, PriceQuoteStatus.CONSUMED)
                .set(OrdPriceQuote::getRetainedRef, sub.getStoreOrderNo())
                .setSql("version = version + 1")) != 1) {
            throw conflict();
        }
        if (c.checkNo() != null) {
            visits.attachPlacedLines(new VisitPort.Scope(id.tenantNo(), id.entityNo(), id.storeNo()), c.checkNo(),
                    operationNo, id.actorNo(), toVisit);
        }
        return view(byOperation(id.tenantNo(), operationNo), false);
    }

    @Override
    public Optional<Placement> findPlacement(Identity id, SourceKey key) {
        requireIdentity(id);
        requireKey(key);
        OrdStoreOrder sub = byOperation(id.tenantNo(), operationNo(id, key));
        return sub == null ? Optional.empty() : Optional.of(view(sub, false));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Placement voidPlacement(Identity id, SourceKey key, String reasonCode) {
        requireIdentity(id);
        requireKey(key);
        OrdStoreOrder sub = byOperation(id.tenantNo(), operationNo(id, key));
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (CANCELLED.equals(sub.getStatus())) return view(sub, true);
        voidSubOrder(id, sub, reasonCode);
        return view(byOperation(id.tenantNo(), sub.getSourceOperationNo()), false);
    }

    // —— 开始执行（服务后付） ——

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public ExecutionAttempt reserveExecution(ExecutionStart s) {
        return attempt(reserve(s));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Started recordStarted(ExecutionStart s) {
        OrdExecution e = reserve(s);
        if ("PREPARED".equals(e.getState())) {
            LocalDateTime now = LocalDateTime.now();
            if (executions.update(null, Wrappers.<OrdExecution>lambdaUpdate()
                    .eq(OrdExecution::getId, e.getId()).eq(OrdExecution::getState, "PREPARED")
                    .set(OrdExecution::getState, "DOING").set(OrdExecution::getStartedAt, now)
                    .set(OrdExecution::getUpdatedBy, s.actorNo()).setSql("version = version + 1")) != 1) {
                throw conflict();
            }
            units.update(null, Wrappers.<OrdFulfillmentUnit>lambdaUpdate()
                    .eq(OrdFulfillmentUnit::getTenantNo, s.tenantNo()).eq(OrdFulfillmentUnit::getUnitNo, s.unitNo())
                    .eq(OrdFulfillmentUnit::getState, "PENDING")
                    .set(OrdFulfillmentUnit::getState, "DOING").set(OrdFulfillmentUnit::getStartedAt, now)
                    .set(OrdFulfillmentUnit::getUpdatedBy, s.actorNo()).setSql("version = version + 1"));
            e = executions.selectById(e.getId());
        } else if (!"DOING".equals(e.getState())) {
            throw conflict();
        }
        return new Started(attempt(e), e.getStartedAt().atZone(ZONE).toInstant());
    }

    private OrdExecution reserve(ExecutionStart s) {
        ref(s.tenantNo(), 32);
        ref(s.entityNo(), 32);
        ref(s.storeNo(), 32);
        ref(s.unitNo(), 32);
        ref(s.startKey(), 32);
        String executionNo = "EX" + hash30(s.tenantNo() + "|" + s.unitNo() + "|" + s.startKey());
        OrdExecution existing = executionByNo(s.tenantNo(), executionNo);
        if (existing != null) return existing;
        OrdFulfillmentUnit unit = units.selectOne(Wrappers.<OrdFulfillmentUnit>lambdaQuery()
                .eq(OrdFulfillmentUnit::getTenantNo, s.tenantNo()).eq(OrdFulfillmentUnit::getUnitNo, s.unitNo())
                .eq(OrdFulfillmentUnit::getEntityNo, s.entityNo()).eq(OrdFulfillmentUnit::getStoreNo, s.storeNo()));
        if (unit == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!Set.of("PENDING", "DOING").contains(unit.getState())) throw conflict();
        int attempt = (unit.getAttemptNo() == null ? 0 : unit.getAttemptNo()) + 1;
        OrdExecution e = new OrdExecution();
        e.setTenantNo(s.tenantNo());
        e.setExecutionNo(executionNo);
        e.setUnitNo(s.unitNo());
        e.setEntityNo(s.entityNo());
        e.setStoreNo(s.storeNo());
        e.setAttemptNo(attempt);
        e.setQuantity(unit.getQuantity());
        e.setUom(unit.getUom());
        e.setState("PREPARED");
        e.setExecutorType(opt(s.executorType(), 16));
        e.setExecutorNo(opt(s.executorNo(), 32));
        e.setWorkOrderNo(opt(s.workOrderNo(), 32));
        e.setSourceType("ORDER");
        e.setSourceNo(unit.getStoreOrderNo());
        e.setCreatedBy(s.actorNo());
        e.setUpdatedBy(s.actorNo());
        try {
            executions.insert(e);
        } catch (DuplicateKeyException race) {
            OrdExecution again = executionByNo(s.tenantNo(), executionNo);
            if (again == null) throw conflict();
            return again;
        }
        int n = units.update(null, Wrappers.<OrdFulfillmentUnit>lambdaUpdate()
                .eq(OrdFulfillmentUnit::getId, unit.getId())
                .eq(OrdFulfillmentUnit::getVersion, unit.getVersion())
                .set(OrdFulfillmentUnit::getAttemptNo, attempt)
                .set(OrdFulfillmentUnit::getCurrentExecutionNo, executionNo)
                .set(OrdFulfillmentUnit::getUpdatedBy, s.actorNo())
                .setSql("version = version + 1"));
        if (n != 1) throw conflict();
        return e;
    }

    // —— 内部 ——

    private void supersedeOlderRevisions(Identity id, SourceKey key) {
        List<OrdStoreOrder> same = subOrders.selectList(Wrappers.<OrdStoreOrder>lambdaQuery()
                .eq(OrdStoreOrder::getTenantNo, id.tenantNo()).eq(OrdStoreOrder::getStoreNo, id.storeNo())
                .eq(OrdStoreOrder::getSourceSystem, key.sourceType()).eq(OrdStoreOrder::getChannelOrderNo, key.sourceNo())
                .ne(OrdStoreOrder::getStatus, CANCELLED));
        for (OrdStoreOrder old : same) {
            long rev = Long.parseLong(old.getExternalRevision());
            if (rev >= key.sourceRevision() || !UNPAID.contains(old.getStatus())) throw conflict();
            voidSubOrder(id, old, "REVISED");
        }
    }

    private void voidSubOrder(Identity id, OrdStoreOrder sub, String reasonCode) {
        if (!UNPAID.contains(sub.getStatus())) throw conflict();
        if (units.selectCount(Wrappers.<OrdFulfillmentUnit>lambdaQuery()
                .eq(OrdFulfillmentUnit::getTenantNo, sub.getTenantNo())
                .eq(OrdFulfillmentUnit::getStoreOrderNo, sub.getStoreOrderNo())
                .ne(OrdFulfillmentUnit::getState, "PENDING")) > 0) {
            throw conflict();
        }
        String reason = opt(reasonCode, 100);
        String cancelled = TradeStates.order(sub.getStatus(), OrderEvent.CANCEL, Actor.SYSTEM, OrderContext.authorizedOnly());
        if (subOrders.update(null, Wrappers.<OrdStoreOrder>lambdaUpdate()
                .eq(OrdStoreOrder::getId, sub.getId()).in(OrdStoreOrder::getStatus, UNPAID)
                .set(OrdStoreOrder::getStatus, cancelled).set(OrdStoreOrder::getCancelReason, reason)
                .set(OrdStoreOrder::getUpdatedBy, id.actorNo()).setSql("version = version + 1")) != 1) {
            throw conflict();
        }
        if (sub.getPayGroupNo() != null) {
            OrdPayGroup order = orders.selectOne(Wrappers.<OrdPayGroup>lambdaQuery()
                    .eq(OrdPayGroup::getTenantNo, sub.getTenantNo()).eq(OrdPayGroup::getPayGroupNo, sub.getPayGroupNo()));
            if (order != null && UNPAID.contains(order.getStatus())) {
                String to = TradeStates.payment(order.getStatus(), PaymentEvent.CANCEL, Actor.PLATFORM,
                        new PaymentContext(false, true, true, false));
                if (orders.update(null, Wrappers.<OrdPayGroup>lambdaUpdate()
                        .eq(OrdPayGroup::getId, order.getId()).eq(OrdPayGroup::getVersion, order.getVersion())
                        .set(OrdPayGroup::getStatus, to).set(OrdPayGroup::getCancelReason, reason)
                        .setSql("version = version + 1")) != 1) {
                    throw conflict();
                }
            }
        }
        units.update(null, Wrappers.<OrdFulfillmentUnit>lambdaUpdate()
                .eq(OrdFulfillmentUnit::getTenantNo, sub.getTenantNo())
                .eq(OrdFulfillmentUnit::getStoreOrderNo, sub.getStoreOrderNo())
                .set(OrdFulfillmentUnit::getState, "VOIDED").setSql("voided_qty = quantity")
                .setSql("version = version + 1"));
        if (sub.getVisitNo() != null) {
            visits.detachPlacedBatch(new VisitPort.Scope(id.tenantNo(), sub.getEntityNo(), sub.getStoreNo()),
                    sub.getVisitNo(), sub.getStoreOrderNo(), id.actorNo());
        }
    }

    /** T2 {@code open} 封存过应付的支付单不再接受追加行（TDD §2.7）。 */
    private boolean sealed(String tenantNo, String orderNo) {
        OrdPayGroup o = orders.selectOne(Wrappers.<OrdPayGroup>lambdaQuery()
                .eq(OrdPayGroup::getTenantNo, tenantNo).eq(OrdPayGroup::getPayGroupNo, orderNo));
        return o == null || o.getPayableSealedAt() != null;
    }

    private OrdPriceQuote activeQuote(Identity id, String quoteNo, String digest) {
        ref(quoteNo, 32);
        ref(digest, 64);
        OrdPriceQuote q = quotes.selectOne(Wrappers.<OrdPriceQuote>lambdaQuery()
                .eq(OrdPriceQuote::getTenantNo, id.tenantNo()).eq(OrdPriceQuote::getQuoteNo, quoteNo));
        // 确认摘要与报价引擎发给调用方的是同一个（TDD-T0报价接主干开单 §2.4）；有效期存的是 UTC。
        if (q == null || !PriceQuoteStatus.ACTIVE.equals(q.getStatus()) || !id.storeNo().equals(q.getStoreNo())
                || q.getExpiresAt() == null || !q.getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))
                || !digest.equals(QuoteConfirmationDigest.of(q.getQuoteNo(), q.getEconomicsHash(), q.getExpiresAt()))) {
            throw conflict();
        }
        return q;
    }

    private Map<String, OrdPriceQuoteLine> quoteLinesOf(OrdPriceQuote quote, List<Line> fresh) {
        Map<String, OrdPriceQuoteLine> out = new HashMap<>();
        for (OrdPriceQuoteLine q : quoteLines.selectList(Wrappers.<OrdPriceQuoteLine>lambdaQuery()
                .eq(OrdPriceQuoteLine::getTenantNo, quote.getTenantNo())
                .eq(OrdPriceQuoteLine::getQuoteNo, quote.getQuoteNo()))) {
            out.put(q.getQuoteLineNo(), q);
        }
        Set<String> used = new HashSet<>();
        for (Line l : fresh) {
            OrdPriceQuoteLine q = out.get(l.quoteLineRef());
            if (q == null || !used.add(l.quoteLineRef()) || !q.getSkuNo().equals(l.skuNo())
                    || !q.getLineKind().equals(l.lineKind()) || q.getQuantity().compareTo(l.quantity()) != 0) {
                throw conflict();
            }
        }
        return out;
    }

    private OrdStoreOrder newSubOrder(Place c, String operationNo, OrdPriceQuote quote) {
        Identity id = c.identity();
        String base = id.tenantNo() + "|" + id.storeNo() + "|" + c.key().sourceType() + "|" + c.key().sourceNo()
                + "|" + c.key().sourceRevision();
        OrdStoreOrder sub = new OrdStoreOrder();
        sub.setTenantNo(id.tenantNo());
        sub.setStoreOrderNo("SO" + hash30(base));
        sub.setEntityNo(id.entityNo());
        sub.setStoreNo(id.storeNo());
        sub.setUserNo(opt(id.buyerNo(), 32));
        sub.setStatus(WAIT_PAY);
        sub.setSourceOperationNo(operationNo);
        sub.setCaller(c.caller());
        sub.setSourceSystem(c.key().sourceType());
        sub.setChannelOrderNo(c.key().sourceNo());
        sub.setExternalRevision(Long.toString(c.key().sourceRevision()));
        sub.setPayMode(c.mode());
        sub.setVisitNo(opt(c.checkNo(), 32));
        sub.setQuoteNo(quote.getQuoteNo());
        sub.setOperatorNo(opt(id.actorNo(), 64));
        sub.setCreatedBy(id.actorNo());
        sub.setUpdatedBy(id.actorNo());
        if (PREPAY.equals(c.mode())) {
            OrdPayGroup order = new OrdPayGroup();
            order.setTenantNo(id.tenantNo());
            order.setPayGroupNo("PO" + hash30(base));
            order.setEntityNo(id.entityNo());
            order.setStoreNo(id.storeNo());
            order.setUserNo(sub.getUserNo());
            order.setCurrency(quote.getCurrency());
            order.setStatus(TradeStates.payment(null, PaymentEvent.PLACE, Actor.PLATFORM,
                    new PaymentContext(false, true, true, false)));
            order.setCaller(c.caller());
            order.setPayScene(opt(c.payScene(), 16));
            order.setVisitNo(sub.getVisitNo());
            order.setCreatedBy(id.actorNo());
            order.setUpdatedBy(id.actorNo());
            sub.setPayGroupNo(order.getPayGroupNo());
            insertOrConflict(() -> orders.insert(order));
        }
        sub.setOrderChannel(StoreOrderChannel.of(sub.getAdmissionKind(), sub.getFulfillment()));
        insertOrConflict(() -> subOrders.insert(sub));
        if (projection != null) projection.storeOrder(sub.getStoreOrderNo());
        return byOperation(id.tenantNo(), operationNo);
    }

    private OrdItem newItem(OrdStoreOrder sub, Line l, OrdPriceQuoteLine q) {
        OrdItem it = new OrdItem();
        it.setTenantNo(sub.getTenantNo());
        it.setStoreOrderNo(sub.getStoreOrderNo());
        it.setPayGroupNo(sub.getPayGroupNo());
        it.setGoodsNo(q.getGoodsNo());
        it.setSkuNo(l.skuNo());
        it.setPrice(nz(q.getUnitPriceMinor()));
        it.setQty(l.quantity().setScale(0, RoundingMode.CEILING).intValueExact());
        it.setSaleQuantity(l.quantity());
        it.setQuantityUnit(opt(l.uom(), 32));
        it.setAmount(nz(q.getReceivableMinor()));
        it.setActivityBenefitMinor(nz(q.getActivityDiscountMinor()));
        it.setLineKind(l.lineKind());
        it.setTaxClass(opt(q.getTaxClass(), 16));
        it.setLineNo("LN" + hash30(sub.getStoreOrderNo() + "|" + l.lineKey()));
        it.setClientLineRef(l.lineKey());
        it.setCreatedBy(sub.getUpdatedBy());
        it.setUpdatedBy(sub.getUpdatedBy());
        return it;
    }

    private OrdFulfillmentUnit newUnit(OrdStoreOrder sub, OrdItem it, Line l) {
        OrdFulfillmentUnit u = new OrdFulfillmentUnit();
        u.setTenantNo(sub.getTenantNo());
        u.setUnitNo("FU" + hash30(it.getLineNo() + "|1"));
        u.setEntityNo(sub.getEntityNo());
        u.setStoreNo(sub.getStoreNo());
        u.setCaller(sub.getCaller());
        u.setSourceOperationNo(sub.getSourceOperationNo());
        u.setPayGroupNo(sub.getPayGroupNo());
        u.setStoreOrderNo(sub.getStoreOrderNo());
        u.setSourceLineNo(it.getLineNo());
        u.setOrderItemId(it.getId());
        u.setUnitOrdinal(1);
        u.setOrderedUnits(1);
        u.setQuantity(it.getQty());
        u.setUom(opt(l.uom(), 8));
        u.setState("PENDING");
        u.setSourceKind("STORE_ORDER");
        u.setSkuNo(l.skuNo());
        u.setWorkOrderNo(sub.getVisitNo());
        u.setCreatedBy(sub.getUpdatedBy());
        u.setUpdatedBy(sub.getUpdatedBy());
        return u;
    }

    private Placement view(OrdStoreOrder sub, boolean replayed) {
        Map<Long, String> unitByItem = new HashMap<>();
        for (OrdFulfillmentUnit u : units.selectList(Wrappers.<OrdFulfillmentUnit>lambdaQuery()
                .eq(OrdFulfillmentUnit::getTenantNo, sub.getTenantNo())
                .eq(OrdFulfillmentUnit::getStoreOrderNo, sub.getStoreOrderNo()))) {
            unitByItem.put(u.getOrderItemId(), u.getUnitNo());
        }
        List<PlacedLine> lines = new ArrayList<>();
        for (OrdItem it : itemsOf(sub.getStoreOrderNo())) {
            lines.add(new PlacedLine(it.getClientLineRef(), it.getLineNo(), it.getId(), it.getSkuNo(),
                    it.getSaleQuantity(), nz(it.getAmount()), it.getLineKind(), unitByItem.get(it.getId())));
        }
        String currency = null;
        if (sub.getQuoteNo() != null) {
            OrdPriceQuote q = quotes.selectOne(Wrappers.<OrdPriceQuote>lambdaQuery()
                    .eq(OrdPriceQuote::getTenantNo, sub.getTenantNo()).eq(OrdPriceQuote::getQuoteNo, sub.getQuoteNo()));
            currency = q == null ? null : q.getCurrency();
        }
        return new Placement(sub.getPayGroupNo(), sub.getStoreOrderNo(), sub.getStatus(), currency, nz(sub.getPayAmount()),
                sub.getVersion() == null ? 0 : sub.getVersion(), replayed, List.copyOf(lines));
    }

    private static boolean sameLine(OrdItem it, Line l) {
        return Objects.equals(it.getSkuNo(), l.skuNo()) && Objects.equals(it.getLineKind(), l.lineKind())
                && it.getSaleQuantity() != null && it.getSaleQuantity().compareTo(l.quantity()) == 0;
    }

    private List<OrdItem> itemsOf(String subOrderNo) {
        return items.selectList(Wrappers.<OrdItem>lambdaQuery().eq(OrdItem::getStoreOrderNo, subOrderNo)
                .orderByAsc(OrdItem::getId));
    }

    private OrdStoreOrder byOperation(String tenantNo, String operationNo) {
        return subOrders.selectOne(Wrappers.<OrdStoreOrder>lambdaQuery()
                .eq(OrdStoreOrder::getTenantNo, tenantNo).eq(OrdStoreOrder::getSourceOperationNo, operationNo));
    }

    private OrdExecution executionByNo(String tenantNo, String executionNo) {
        return executions.selectOne(Wrappers.<OrdExecution>lambdaQuery()
                .eq(OrdExecution::getTenantNo, tenantNo).eq(OrdExecution::getExecutionNo, executionNo));
    }

    private static ExecutionAttempt attempt(OrdExecution e) {
        return new ExecutionAttempt(e.getExecutionNo(), e.getUnitNo(), e.getAttemptNo(), e.getState());
    }

    static String operationNo(Identity id, SourceKey k) {
        return "PL" + hash30(id.tenantNo() + "|" + id.storeNo() + "|" + k.sourceType() + "|" + k.sourceNo() + "|"
                + k.sourceRevision());
    }

    private static void insertOrConflict(Runnable insert) {
        try {
            insert.run();
        } catch (DuplicateKeyException e) {
            throw conflict();
        }
    }

    private static String hash30(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d).substring(0, 30);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireIdentity(Identity id) {
        if (id == null) throw bad();
        ref(id.tenantNo(), 32);
        ref(id.entityNo(), 32);
        ref(id.storeNo(), 32);
    }

    private static void requireKey(SourceKey k) {
        if (k == null || k.sourceRevision() < 1) throw bad();
        ref(k.sourceType(), 32);
        ref(k.sourceNo(), 32);
    }

    private static void ref(String v, int max) {
        if (v == null || v.isBlank() || v.length() > max) throw bad();
    }

    private static String opt(String v, int max) {
        if (v != null && v.length() > max) throw bad();
        return v;
    }

    private static long nz(Long v) {
        return v == null ? 0 : v;
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}
