package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ListReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RejectReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnSummaryVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.dto.BusinessReturnContracts.SummaryLine;
import ai.neargo.shop.food.dto.BusinessReturnContracts;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CancelReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ComponentSource;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CreateReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerApplyReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerLine;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Frozen;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ItemVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Line;
import ai.neargo.shop.food.dto.BusinessReturnContracts.OwnerRead;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundTarget;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.SourceItem;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.DiningPriceFacts.Unit;
import ai.neargo.shop.food.dto.KitchenContracts.EventVO;
import ai.neargo.shop.food.dto.KitchenContracts.TaskVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts;
import ai.neargo.shop.food.entity.FnbReturnAction;
import ai.neargo.shop.food.entity.FnbCoreLineAllocation;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnActionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.policy.BusinessReturnDocuments;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.KitchenQuantityPolicy;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.support.OrderBatchLock;
import ai.neargo.shop.food.service.support.OrderChangeEvents;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.OrderExceptionRecords.Detail;
import ai.neargo.shop.food.service.support.PaidBatchRefunds;
import ai.neargo.shop.food.service.support.PaidBatchRefunds.ReturnFrom;
import ai.neargo.shop.food.service.support.ReturnKitchenClaims;
import ai.neargo.shop.food.service.support.ReturnKitchenSettlement;
import ai.neargo.shop.food.service.support.ReturnRefundRecords;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Result;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Original batch locks conserve local return quantities; financial and inventory owners are never
 * invoked to write.
 */
public class BusinessReturnServiceImpl implements BusinessReturnService {
    private static final Logger log = LoggerFactory.getLogger(BusinessReturnServiceImpl.class);
    /** 请求号的前缀分得出来源：店员申请、厨房缺货。 */
    private static final String STAFF_KEY = "BR1_";
    private static final String SHORTAGE_KEY = "BRS_";
    private static final String CUSTOMER_KEY = "BRC_";
    /** 没进厨房的整批转来的 */
    private static final String UNCOOKED_KEY = "BRU_";
    /** 整单已在订单页退完、系统自动停做的 */
    private static final String REFUNDED_KEY = "BRF_";
    private static final String REFUNDED_REASON = "整单已在订单中心退款";
    /** 没收到钱、作废了的外带 */
    private static final String WRITTEN_OFF_KEY = "BRW_";
    private static final String WRITTEN_OFF_REASON = "外带已作废";
    private static final Set<String> WITHDRAWN = Set.of("CANCELLED", "REJECTED");
    /** 付过钱的菜拆不出对应的退款、或可退额不够：厨房缺货时不自动生成，留给人处理 */
    private static final Set<ErrorCode> NOT_REFUNDABLE = Set.of(ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE,
            ErrorCode.FOOD_RETURN_COMPONENT_SETTLED, ErrorCode.FOOD_RETURN_REFUND_EXCEEDS,
            ErrorCode.FOOD_LINE_SPLIT);
    private ObjectProvider<KitchenTaskService> kitchen;

    @Autowired
    public void kitchenTasks(ObjectProvider<KitchenTaskService> kitchen) {
        this.kitchen = kitchen;
    }

    @Autowired private CheckBusinessGuardService checkGuard;
    private OutboxPublisher outbox;
    private PaidBatchRefunds paidRefunds;
    private ReturnRefundRecords refundRecords;
    private ObjectProvider<CheckCartService> carts;
    private OrderExceptionRecords exceptions;

    /** 缺货停做后退不出钱的，记一条给店员处理。 */
    @Autowired(required = false)
    public void orderExceptions(OrderExceptionRecords exceptions) {
        this.exceptions = exceptions;
    }

    /** 付过钱的批次也能退菜；没装配时只收还没付钱的。 */
    @Autowired(required = false)
    public void paidRefunds(PaidBatchRefunds paidRefunds, ReturnRefundRecords refundRecords) {
        this.paidRefunds = paidRefunds;
        this.refundRecords = refundRecords;
    }

    /** 顾客凭会话申请时，用购物车那一套认「这批是不是他桌上的」。 */
    @Autowired
    public void customerAccess(ObjectProvider<CheckCartService> carts) {
        this.carts = carts;
    }

    @Autowired
    public void orderChangePublisher(@Qualifier("foodOutboxPublisher") OutboxPublisher publisher) {
        outbox = publisher;
    }

    private void changed(
            FnbReturn source, String action, String change, long version, List<String> foodLines) {
        OrderChangeEvents.publish(outbox, source, action, change, version, foodLines);
    }

    private final OrderBatchMapper batches;
    private final CoreOrderBindingMapper bindings;
    private final OrderLineMapper lines;
    private final CoreLineAllocationMapper allocations;
    private final OrderComponentMapper components;
    private final ReturnMapper returns;
    private final ReturnItemMapper items;
    private final ReturnActionMapper actions;
    private final Supplier<IndustryOrderPort> orders;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate write;
    private final OrderBatchLock batchLock;
    private final ReturnKitchenClaims kitchenClaims;

    /** 单库：订单表与本模块的表同一个事务管理器。 */
    public BusinessReturnServiceImpl(
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            OrderComponentMapper components,
            ReturnMapper returns,
            ReturnItemMapper items,
            ReturnActionMapper actions,
            Supplier<IndustryOrderPort> orders,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager) {
        this(batches, bindings, lines, allocations, components, returns, items, actions, orders, json, clock,
                manager, manager);
    }

    /** @param orderManager 批次、预点单所在库（行业库）的事务管理器；{@code manager} 是本模块表所在库（交易库）的 */
    public BusinessReturnServiceImpl(
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            OrderComponentMapper components,
            ReturnMapper returns,
            ReturnItemMapper items,
            ReturnActionMapper actions,
            Supplier<IndustryOrderPort> orders,
            ObjectMapper json,
            Clock clock,
            PlatformTransactionManager manager,
            PlatformTransactionManager orderManager) {
        this.batches = batches;
        this.bindings = bindings;
        this.lines = lines;
        this.allocations = allocations;
        this.components = components;
        this.returns = returns;
        this.items = items;
        this.actions = actions;
        this.orders = orders;
        this.json = json;
        this.clock = clock;
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        batchLock = new OrderBatchLock(batches, orderManager);
        kitchenClaims = new ReturnKitchenClaims(
                returns, items, batches, actions, () -> kitchen.getObject(), manager, orderManager);
    }

    @Override
    public ReturnVO create(
            String entity,
            String store,
            String actor,
            String batchNo,
            CreateReq request,
            String key) {
        outside();
        id(entity);
        id(store);
        id(actor);
        id(batchNo);
        key(key);
        var normalized = normalize(request);
        String requestKey =
                STAFF_KEY
                        + FoodCommandFingerprint.hash("business-return-key:v1", entity, store, key)
                                .substring(0, 60);
        String requestHash =
                FoodCommandFingerprint.hash(
                        BusinessReturnContracts.KIND,
                        entity,
                        store,
                        actor,
                        batchNo,
                        json.writeValueAsString(normalized));
        var number = request(
                entity, store, actor, batchNo, normalized, requestKey, requestHash, "PENDING", "KEEP",
                () -> normalized).orElseThrow(BusinessReturnServiceImpl::conflict);
        return get(entity, store, number);
    }

    /**
     * 落一张退菜。{@code settled} 在批次锁里算最后要退的行：店员申请照填的写；厨房缺货的按当时还差的数量写，
     * 已经不差了就回空、什么都不写。
     */
    private Optional<String> request(
            String entity,
            String store,
            String actor,
            String batchNo,
            CreateReq normalized,
            String requestKey,
            String requestHash,
            String kitchenStatus,
            String disposition,
            Supplier<CreateReq> settled) {
        return request(entity, store, actor, batchNo, normalized, requestKey, requestHash, kitchenStatus, disposition,
                settled, null, null);
    }

    /**
     * @param refunded 钱已经在这张单上退完了，这次只停做不退钱；其余为空
     * @param nothing 与 {@code refunded} 一起给：退到哪张单、退零元
     */
    private Optional<String> request(
            String entity,
            String store,
            String actor,
            String batchNo,
            CreateReq normalized,
            String requestKey,
            String requestHash,
            String kitchenStatus,
            String disposition,
            Supplier<CreateReq> settled,
            PaidBatchRefunds.Paid refunded,
            RefundTarget nothing) {
        var prior = read(() -> byKey(entity, store, requestKey));
        if (prior != null) {
            replay(prior, actor, batchNo, requestHash);
            return Optional.of(prior.getReturnNo());
        }
        var initial = read(() -> batch(entity, store, batchNo));
        accepted(initial);
        if (!normalized.batchVersion().equals(initial.getVersion())) throw conflict();
        var dishes = normalized.lines().stream().map(Line::foodLineNo).distinct().toList();
        var first = settled.get();
        var from = requestKey.startsWith(CUSTOMER_KEY) ? ReturnFrom.CUSTOMER
                : requestKey.startsWith(STAFF_KEY) ? ReturnFrom.STAFF : ReturnFrom.SYSTEM;
        var picked = picked(initial, first, from);
        var paid = refunded != null ? refunded
                : paidRefunds == null ? null : paidRefunds.find(initial, dishes, picked);
        if (paid == null && !"POSTPAY".equals(initial.getPayMode())) throw unsupported();
        // 已经收了钱：退菜不再改应收，批准时按订单行退钱
        var target = refunded != null ? nothing
                : paid == null ? null : priced(entity, actor, initial, paid, first, picked);
        // 后付堂食在结帐前可以没有零售订单（StoreTradingOptions）：这时没有零售的证据可取，退掉的数量只记在退菜单上，
        // 结帐按「批次行 − 已核准的退菜」算应收（DiningPostpayCheckout）。
        final boolean unbilled = paid != null || read(() -> unbilled(entity, initial));
        final FnbCoreOrderBinding originalBinding = unbilled ? null : read(() -> binding(entity, batchNo));
        final Result proof;
        if (unbilled) {
            proof = null;
        } else {
            var owner = orders.get();
            if (owner == null) throw unsupported();
            proof = owner.getForStore(
                    new Scope("MAIN", entity, store), actor, originalBinding.getPaymentRootNo());
            unpaid(initial, originalBinding, proof);
        }
        var evidence = proof == null ? null : new OwnerRead(clock.instant().toString(), proof);
        FnbReturn created;
        try {
            created =
                    underBatchLock(
                            entity,
                            store,
                            batchNo,
                            batch -> {
                                var existing = byKey(entity, store, requestKey);
                                if (existing != null) {
                                    replay(existing, actor, batchNo, requestHash);
                                    return existing;
                                }
                                accepted(batch);
                                if (!normalized.batchVersion().equals(batch.getVersion())
                                        || !Objects.equals(
                                                initial.getFrozenRequest(),
                                                batch.getFrozenRequest())) throw conflict();
                                if (paid == null && (unbilled != unbilled(entity, batch)
                                        || paidRefunds != null && paidRefunds.settledNow(batch, dishes, picked)))
                                    throw conflict();
                                var currentBinding = unbilled ? null : binding(entity, batchNo);
                                if (!unbilled
                                        && (!Objects.equals(
                                                        originalBinding.getVersion(),
                                                        currentBinding.getVersion())
                                                || !Objects.equals(
                                                        originalBinding.getBindingNo(),
                                                        currentBinding.getBindingNo()))) throw conflict();
                                if (!unbilled) unpaid(batch, currentBinding, proof);
                                var wanted = settled.get();
                                if (wanted == null) return null;
                                // 分过份的菜：锁外选好的那几份变了（又退了、又赠了、换桌了）就重来
                                if (!picked.equals(picked(batch, wanted, from))) throw conflict();
                                var source = sourceItems(entity, batch, wanted, proof);
                                for (var item : source) capacity(entity, store, batchNo, item);
                                // 锁外试算之后别人又退了这道菜：行上剩的件数变了，重来
                                if (paid != null && refunded == null && (target == null || !target.lines().equals(
                                        paidRefunds.target(batch, paid, source, picked).lines())))
                                    throw conflict();
                                String sourceHash =
                                        FoodCommandFingerprint.hash(
                                                "business-return-source:v1",
                                                batch.getFrozenRequest(),
                                                json.writeValueAsString(currentBinding),
                                                json.writeValueAsString(source));
                                var frozen =
                                        new Frozen(
                                                BusinessReturnContracts.KIND,
                                                1,
                                                entity,
                                                store,
                                                batchNo,
                                                batch.getVersion(),
                                                batch.getCartNo(),
                                                batch.getCartVersion(),
                                                unbilled ? null : currentBinding.getBindingNo(),
                                                unbilled ? null : currentBinding.getVersion(),
                                                batch.getBuyerNo(),
                                                actor,
                                                normalized.reason(),
                                                sourceHash,
                                                evidence,
                                                source,
                                                target,
                                                picked.isEmpty() ? null : picked.stream()
                                                        .map(PaidBatchRefunds.Chosen::returned).toList());
                                var row = new FnbReturn();
                                stamp(row, actor);
                                row.setEntityNo(entity);
                                row.setStoreNo(store);
                                row.setReturnNo(BizKey.next("FRET"));
                                row.setCheckNo(batch.getCheckNo());
                                row.setBatchNo(batchNo);
                                row.setBuyerNo(batch.getBuyerNo());
                                row.setRequestKey(requestKey);
                                row.setRequestHash(requestHash);
                                row.setRequestSnapshot(json.writeValueAsString(frozen));
                                row.setReason(normalized.reason());
                                row.setStatus(FnbReturn.BUSINESS_REQUESTED);
                                row.setFinancialStatus(FnbReturn.NOT_REQUESTED);
                                row.setKitchenStatus(kitchenStatus);
                                if (returns.insert(row) != 1) throw conflict();
                                for (var selected : source) {
                                    var item = new FnbReturnItem();
                                    stamp(item, actor);
                                    item.setEntityNo(entity);
                                    item.setReturnItemNo(BizKey.next("FRTI"));
                                    item.setReturnNo(row.getReturnNo());
                                    item.setFoodLineNo(selected.foodLineNo());
                                    item.setQty(selected.qty());
                                    if (selected.components().size() == 1
                                            && selected.components().getFirst().componentNo()
                                                    != null
                                            && !"MAIN"
                                                    .equals(
                                                            selected.components()
                                                                    .getFirst()
                                                                    .kind()))
                                        item.setComponentNo(
                                                selected.components().getFirst().componentNo());
                                    item.setCoreLineAllocationRef(selected.mainAllocationNo());
                                    item.setKitchenDisposition(disposition);
                                    if (items.insert(item) != 1) throw conflict();
                                }
                                if (checkGuard != null && paid == null)
                                    checkGuard.invalidateBatchShares(
                                            entity, store, batchNo, actor, "RETURN_REQUEST");
                                // 系统马上接着批准，不用提醒店员来处理
                                if (refunded == null) changed(
                                        row,
                                        "RETURN_REQUEST",
                                        row.getReturnNo(),
                                        row.getVersion(),
                                        source.stream()
                                                .map(SourceItem::foodLineNo)
                                                .distinct()
                                                .toList());
                                return row;
                            },
                            paid == null ? dishes : null,
                            picked.stream().map(c -> c.portion().portionNo()).toList());
        } catch (DuplicateKeyException concurrent) {
            created = read(() -> byKey(entity, store, requestKey));
            if (created == null) throw conflict();
            replay(created, actor, batchNo, requestHash);
        }
        return Optional.ofNullable(created).map(FnbReturn::getReturnNo);
    }

    private RefundTarget priced(String entity, String actor, FnbOrderBatch batch, PaidBatchRefunds.Paid paid,
            CreateReq wanted, List<PaidBatchRefunds.Chosen> picked) {
        if (wanted == null) return null;
        var source = read(() -> sourceItems(entity, batch, wanted, null));
        return paidRefunds.priced(batch, actor, paidRefunds.target(batch, paid, source, picked));
    }

    /** 要退的菜里分过份的，各退哪几份 */
    private List<PaidBatchRefunds.Chosen> picked(FnbOrderBatch batch, CreateReq wanted, ReturnFrom from) {
        return paidRefunds == null || wanted == null ? List.of()
                : paidRefunds.pick(batch, wanted.lines(), from, wanted.checkNo());
    }

    @Override
    public CustomerReturnVO customerApply(CartAccess access, CustomerApplyReq request, String key) {
        outside();
        key(key);
        var batch = own(access, request.batchNo());
        String actor = access.buyerNo() == null ? access.sessionNo() : access.buyerNo();
        String requestKey = CUSTOMER_KEY + FoodCommandFingerprint.hash(
                "customer-return-key:v1", batch.getEntityNo(), batch.getStoreNo(), actor, key).substring(0, 60);
        String requestHash = FoodCommandFingerprint.hash("customer-return:v1", batch.getEntityNo(), actor,
                json.writeValueAsString(request));
        var dishes = read(() -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, batch.getEntityNo())
                .eq(FnbOrderLine::getBatchNo, batch.getBatchNo()))).stream()
                .collect(Collectors.toMap(FnbOrderLine::getSourceLineRef, FnbOrderLine::getFoodLineNo));
        var asked = normalize(new CreateReq(batch.getVersion(), request.lines().stream()
                .map(l -> new Line(dishes.get(l.sourceLineRef()), l.quantity())).toList(), request.reason()));
        var number = request(batch.getEntityNo(), batch.getStoreNo(), actor, batch.getBatchNo(), asked, requestKey,
                requestHash, "PENDING", "KEEP", () -> asked).orElseThrow(BusinessReturnServiceImpl::conflict);
        return read(() -> customerView(head(batch.getEntityNo(), batch.getStoreNo(), number, false)));
    }

    @Override
    public CustomerReturnVO customerGet(CartAccess access, String returnNo) {
        outside();
        return read(() -> customerView(ownReturn(access, returnNo)));
    }

    @Override
    public List<String> returnNos(String entity, String store, String batchNo) {
        return read(() -> returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .select(FnbReturn::getReturnNo)
                .eq(FnbReturn::getTenantNo, "MAIN")
                .eq(FnbReturn::getEntityNo, entity)
                .eq(FnbReturn::getStoreNo, store)
                .eq(FnbReturn::getBatchNo, batchNo)
                .eq(FnbReturn::getFinancialStatus, FnbReturn.NOT_REQUESTED)
                .orderByDesc(FnbReturn::getId))).stream().map(FnbReturn::getReturnNo).toList();
    }

    @Override
    public CustomerReturnVO customerCancel(CartAccess access, String returnNo, String key) {
        outside();
        var row = ownReturn(access, returnNo);
        String actor = access.buyerNo() == null ? access.sessionNo() : access.buyerNo();
        if (!row.getRequestKey().startsWith(CUSTOMER_KEY) || !actor.equals(row.getCreatedBy())) throw missing();
        withdraw(row.getEntityNo(), row.getStoreNo(), actor, returnNo, new CancelReq(null, "顾客撤回"), key,
                "customer-cancel", "CANCELLED", "CANCEL");
        return customerGet(access, returnNo);
    }

    /** 登录的下单人本人，或会话在这一桌：与顾客查自己这批点单同一个校验，别人、别桌、别店、失效的会话都进不来。 */
    private FnbOrderBatch own(CartAccess access, String batchNo) {
        var batch = read(() -> batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getBatchNo, batchNo)));
        if (batch == null || batch.getCartNo() == null) throw missing();
        if (DiningOrderServiceImpl.placedBy(batch, access)) carts.getObject().keepSession(access);
        else carts.getObject().customerGetCart(batch.getCartNo(), access);
        return batch;
    }

    private FnbReturn ownReturn(CartAccess access, String returnNo) {
        var row = read(() -> returns.selectOne(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getTenantNo, "MAIN")
                .eq(FnbReturn::getReturnNo, returnNo)
                .eq(FnbReturn::getFinancialStatus, FnbReturn.NOT_REQUESTED)));
        if (row == null) throw missing();
        own(access, row.getBatchNo());
        return row;
    }

    private CustomerReturnVO customerView(FnbReturn row) {
        var frozen = BusinessReturnDocuments.read(row, json);
        return new CustomerReturnVO(row.getReturnNo(), row.getBatchNo(), row.getStatus(), row.getReason(),
                frozen.items().stream().map(i -> new CustomerLine(i.sourceLineRef(), i.qty())).toList(),
                refund(row, frozen));
    }

    /** 撤回、驳回只发生在退钱之前：没有退款可看，也不再等谁批准 */
    private RefundVO refund(FnbReturn row, Frozen frozen) {
        return frozen.refund() == null || WITHDRAWN.contains(row.getStatus()) ? null
                : refundRecords.view(refundRecords.intent(row.getEntityNo(), row.getStoreNo(),
                        row.getReturnNo(), false), frozen);
    }

    /**
     * 厨房缺货。退菜单建出来就是「厨房已处理」，只等人批准，批准后走原来的改单。
     * 数量按「这个任务累计停做的 − 已经有退菜对应的」算：店员先申请、厨房再停做的那一份不会退两次。
     */
    @Override
    public void shortage(ShortageFact fact) {
        try {
            retryShortage(fact);
        } catch (BizException refused) {
            if (!NOT_REFUNDABLE.contains(refused.errorCode())) throw refused;
            log.warn("[food] 批次 {} 缺货停做（任务 {}），付过的钱退不出对应的数（{}），待人工",
                    fact.batchNo(), fact.taskNo(), refused.errorCode());
            if (exceptions == null) return;
            var batch = read(() -> batch(fact.entityNo(), fact.storeNo(), fact.batchNo()));
            var stopped = stopped(fact);
            exceptions.open(batch, OrderExceptionContracts.SHORTAGE_UNREFUNDED, fact.eventNo(),
                    Detail.shortage(fact, stopped.task().foodLineNo(), refused.errorCode().name()), () -> true);
        }
    }

    @Override
    public boolean shortageSettled(ShortageFact fact) {
        var stopped = stopped(fact);
        return stopped == null || read(() -> stillMissing(fact, stopped)) == null;
    }

    @Override
    public OwnRefunds ownRefunds(String entity, String store, String storeOrderNo, List<String> batchNos,
            String checkNo) {
        if (refundRecords == null) return new OwnRefunds(List.of(), false, List.of(), List.of());
        outside();
        var attempts = read(() -> returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                        .eq(FnbReturn::getTenantNo, "MAIN")
                        .eq(FnbReturn::getEntityNo, entity)
                        .eq(FnbReturn::getStoreNo, store)
                        .and(q -> q.in(!batchNos.isEmpty(), FnbReturn::getBatchNo, batchNos)
                                .or(checkNo != null, w -> w.eq(FnbReturn::getCheckNo, checkNo)))).stream()
                .map(row -> refundRecords.intent(entity, store, row.getReturnNo(), false))
                .filter(intent -> intent != null && !ReturnRefundRecords.REFUND_REFUSED.equals(intent.getStatus()))
                .flatMap(intent -> refundRecords.progress(intent).attempts().stream()).toList());
        boolean unknown = false;
        var refundNos = new ArrayList<String>();
        List<Long> done = new ArrayList<>(), processing = new ArrayList<>();
        for (var attempt : attempts) {
            if (attempt.view() == null) unknown = true;
            else if (storeOrderNo.equals(attempt.view().storeOrderNo())) {
                refundNos.add(attempt.view().refundNo());
                for (var leg : paidRefunds.latest(entity, store, attempt.view()).legs()) {
                    if (PaidBatchRefunds.DONE.contains(leg.outcome())) done.add(leg.amountMinor());
                    else if (IndustryOrderRefundPort.PROCESSING.equals(leg.outcome())) processing.add(leg.amountMinor());
                }
            }
        }
        return new OwnRefunds(refundNos, unknown, done, processing);
    }

    /** 停做的那个任务。{@code componentNo} 只有停的是加料、套餐里的一项时才有：退主菜是退整行。 */
    private record StoppedTask(TaskVO task, FnbOrderComponent part, String componentNo) { }

    /** 重做单停做不算（原来那份已经出过或报过损），回空。 */
    private StoppedTask stopped(ShortageFact fact) {
        var task = kitchen.getObject().queue(fact.entityNo(), fact.storeNo(), null, fact.batchNo()).stream()
                .filter(t -> fact.taskNo().equals(t.taskNo())).findFirst()
                .orElseThrow(BusinessReturnServiceImpl::missing);
        if (!"MAKE".equals(task.ticketKind()) || !"MAKE".equals(task.taskRole())) return null;
        var part = task.componentNo() == null ? null : read(() -> component(fact.entityNo(), task));
        return new StoppedTask(task, part,
                part == null || "MAIN".equals(part.getComponentKind()) ? null : part.getComponentNo());
    }

    /** 这次停做还有多少没有退菜对应；没有了回空。 */
    private BigDecimal stillMissing(ShortageFact fact, StoppedTask stopped) {
        if (exceptions != null && exceptions.shortageClosed(fact)) return null;
        String line = stopped.task().foodLineNo();
        var qty = fact.qty().min(stopped.task().voidQty().subtract(
                covered(fact.entityNo(), line, stopped.componentNo(), stopped.part())));
        if (qty.signum() <= 0) return null;
        // 同一道菜还有申请等厨房处理：分不清停的是不是它，等它定了再算，免得退两次或漏退
        if (undecided(fact.entityNo(), line)) throw conflict();
        return qty;
    }

    @Override
    public void retryShortage(ShortageFact fact) {
        outside();
        String entity = fact.entityNo(), store = fact.storeNo(), batchNo = fact.batchNo();
        var batch = read(() -> batch(entity, store, batchNo));
        // 外卖平台的退款由平台发起；没受理成的批次没有东西可退
        boolean ours = "POSTPAY".equals(batch.getPayMode())
                || paidRefunds != null && "PREPAY".equals(batch.getPayMode());
        if (!ours || !"ACCEPTED".equals(batch.getStatus())) {
            log.warn("[food] 批次 {} 缺货停做，但不是已受理的堂食、自取单，没有自动生成退菜", batchNo);
            return;
        }
        var stopped = stopped(fact);
        if (stopped == null) return;
        String line = stopped.task().foodLineNo(), componentNo = stopped.componentNo();
        String reason = fact.reason() == null || fact.reason().isBlank() ? "厨房缺货" : fact.reason();
        var asked = normalize(new CreateReq(
                batch.getVersion(), List.of(new Line(line, fact.qty(), componentNo)), reason));
        String requestKey = SHORTAGE_KEY
                + FoodCommandFingerprint.hash("shortage-return-key:v1", entity, store, fact.eventNo())
                        .substring(0, 60);
        String requestHash = FoodCommandFingerprint.hash("shortage-return:v1", entity, store, fact.actorNo(),
                batchNo, fact.taskNo(), fact.eventNo(), fact.qty().stripTrailingZeros().toPlainString());
        request(entity, store, fact.actorNo(), batchNo, asked, requestKey, requestHash, "HANDLED", "CANCEL",
                () -> {
                    var qty = read(() -> stillMissing(fact, stopped));
                    return qty == null ? null : normalize(new CreateReq(
                            asked.batchVersion(), List.of(new Line(line, qty, componentNo)), reason));
                });
    }

    /**
     * 从没进过厨房的批次整批退。厨房状态直接是「已处理、没做」：之后就算受理事件补到，出品也会扣掉这些数量。
     * 有没有出品单在批次锁里看，和厨房受理排同一条队。
     */
    @Override
    public String returnUncooked(String entity, String store, String actor, String batchNo, String exceptionNo,
            String reason) {
        outside();
        // 上一次建好退菜就断了：换个店员来重试也认它
        var prior = read(() -> uncooked(entity, store, exceptionNo));
        if (prior.live() != null) return prior.live().getReturnNo();
        if (exceptions != null && !exceptions.holdBack(entity, store, batchNo)) throw conflict();
        String requestKey = prior.nextKey();
        var batch = read(() -> batch(entity, store, batchNo));
        Supplier<CreateReq> remaining = () -> read(() -> remaining(batch, reason));
        var asked = remaining.get();
        if (asked == null) return null;
        String requestHash = FoodCommandFingerprint.hash("uncooked-return:v1", entity, store, actor, batchNo,
                exceptionNo);
        return request(entity, store, actor, batchNo, asked, requestKey, requestHash, "HANDLED", "CANCEL", remaining)
                .orElse(null);
    }

    /** @param nextKey 没有还算数的那张时，下一张用的请求键 */
    private record Uncooked(FnbReturn live, String nextKey) { }

    /** 请求键一张接一张：撤回、驳回之后再转，是新的一张。 */
    private Uncooked uncooked(String entity, String store, String exceptionNo) {
        String after = "";
        while (true) {
            String key = UNCOOKED_KEY + FoodCommandFingerprint.hash(
                    "uncooked-return-key:v1", entity, store, exceptionNo, after).substring(0, 60);
            var row = byKey(entity, store, key);
            if (row == null) return new Uncooked(null, key);
            if (!WITHDRAWN.contains(row.getStatus())) return new Uncooked(row, null);
            after = row.getReturnNo();
        }
    }

    @Override
    public String uncookedReturn(String entity, String store, String exceptionNo) {
        var live = read(() -> uncooked(entity, store, exceptionNo)).live();
        return live == null ? null : live.getReturnNo();
    }

    @Override
    public List<Withdrawal> withdrawals(List<String> returnNos) {
        if (returnNos.isEmpty()) return List.of();
        return read(() -> returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .in(FnbReturn::getReturnNo, returnNos)
                .in(FnbReturn::getStatus, WITHDRAWN)).stream().map(row -> {
                    var action = actions.selectOne(Wrappers.<FnbReturnAction>lambdaQuery()
                            .eq(FnbReturnAction::getTenantNo, "MAIN")
                            .eq(FnbReturnAction::getEntityNo, row.getEntityNo())
                            .eq(FnbReturnAction::getStoreNo, row.getStoreNo())
                            .eq(FnbReturnAction::getReturnNo, row.getReturnNo())
                            .in(FnbReturnAction::getAction, "CANCEL", "REJECT"));
                    return new Withdrawal(row.getReturnNo(), "REJECTED".equals(row.getStatus()),
                            action.getOperatorNo(), action.getCreatedAt().toInstant(ZoneOffset.UTC),
                            action.getReason());
                }).toList());
    }

    /** 转来的退菜撤回、驳回后，原来那条异常重新等店员处理。没做成的由恢复任务补。 */
    private void reopenException(FnbReturn row) {
        try {
            var exception = exceptions.overdue(row.getEntityNo(), row.getStoreNo(), row.getBatchNo());
            if (exception == null) return;
            withdrawals(List.of(row.getReturnNo())).forEach(undone -> exceptions.reopen(exception, undone));
        } catch (RuntimeException later) {
            log.warn("[food] 退菜 {} 已撤回或驳回，异常还没重新打开，等恢复任务", row.getReturnNo(), later);
        }
    }

    private CreateReq remaining(FnbOrderBatch batch, String reason) {
        String entity = batch.getEntityNo(), batchNo = batch.getBatchNo();
        if (exceptions != null && !exceptions.heldBack(entity, batch.getStoreNo(), batchNo)) throw conflict();
        if (!kitchen.getObject().withoutMakeTicket(entity, List.of(batchNo)).contains(batchNo)) throw conflict();
        var wanted = new ArrayList<Line>();
        for (var line : lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, entity)
                .eq(FnbOrderLine::getBatchNo, batchNo))) {
            if (undecided(entity, line.getFoodLineNo())) throw conflict();
            var left = line.getQty();
            for (var item : lineReturns(entity, line.getFoodLineNo())) {
                if (Set.of("CANCELLED", "REJECTED").contains(head(entity, item).getStatus())) continue;
                // 单独退过加料或套餐里的一项：剩下的凑不成整份
                if (item.getComponentNo() != null) throw conflict();
                left = left.subtract(item.getQty());
            }
            if (left.signum() > 0) wanted.add(new Line(line.getFoodLineNo(), left, null));
        }
        return wanted.isEmpty() ? null : normalize(new CreateReq(batch.getVersion(), wanted, reason));
    }

    /**
     * 为什么停：钱在别处退完了，或外带作废了。
     *
     * @param kind       请求键、指纹用的名字
     * @param scope      请求键里除批次外还要认的东西
     * @param staffEnds  店员撤回、驳回了自动停做的那张之后，由店员来了结；否则就当作了结，照做
     */
    private record Cause(String keyPrefix, String kind, String scope, String reason, boolean staffEnds) { }

    @Override
    public RefundedStop stopRefunded(String entity, String store, String storeOrderNo, String batchNo,
            String currency) {
        return stopUncooked(entity, store, batchNo, currency,
                new Cause(REFUNDED_KEY, "refunded-return", storeOrderNo, REFUNDED_REASON, true),
                batch -> paidRefunds.on(batch, storeOrderNo));
    }

    @Override
    public RefundedStop stopWrittenOff(String entity, String store, String batchNo, String currency) {
        return stopUncooked(entity, store, batchNo, currency,
                new Cause(WRITTEN_OFF_KEY, "written-off-return", "", WRITTEN_OFF_REASON, false),
                batch -> paidRefunds.writtenOff(batch));
    }

    private RefundedStop stopUncooked(String entity, String store, String batchNo, String currency, Cause cause,
            Function<FnbOrderBatch, PaidBatchRefunds.Paid> dishes) {
        outside();
        String after = "", key;
        // 请求键一张接一张：停过的算完，接着看还剩没剩
        while (true) {
            key = cause.keyPrefix() + FoodCommandFingerprint.hash(cause.kind() + "-key:v1", entity, store,
                    cause.scope(), batchNo, after).substring(0, 60);
            String current = key;
            var row = read(() -> byKey(entity, store, current));
            if (row == null) break;
            // 店员撤回、驳回了自动停做的：照做
            if (WITHDRAWN.contains(row.getStatus())) return new RefundedStop(null, null, cause.staffEnds());
            if (!"HANDLED".equals(row.getKitchenStatus())) {
                var intent = refundRecords.intent(entity, store, row.getReturnNo(), false);
                return intent == null || ReturnRefundRecords.stalled(row, intent)
                        ? new RefundedStop(row.getReturnNo(), row.getVersion(), true)
                        : new RefundedStop(null, null, true);
            }
            after = row.getReturnNo();
        }
        var batch = read(() -> batch(entity, store, batchNo));
        // 没成的单没有菜在做
        if (!"ACCEPTED".equals(batch.getStatus())) return new RefundedStop(null, null, false);
        var paid = dishes.apply(batch);
        if (paid == null) return new RefundedStop(null, null, false);
        var first = read(() -> uncooked(batch, paid));
        if (first.lines().isEmpty()) return new RefundedStop(null, null, first.waiting());
        Supplier<CreateReq> asked = () -> {
            var now = read(() -> uncooked(batch, paid));
            return now.lines().isEmpty() ? null
                    : normalize(new CreateReq(batch.getVersion(), now.lines(), cause.reason()));
        };
        var number = request(entity, store, "SYSTEM", batchNo,
                normalize(new CreateReq(batch.getVersion(), first.lines(), cause.reason())), key,
                FoodCommandFingerprint.hash(cause.kind() + ":v1", entity, store, cause.scope(), batchNo), "PENDING",
                "KEEP", asked, paid,
                new RefundTarget(paid.storeOrderNo(), paid.stockOrderNo(), List.of(), 0, currency)).orElse(null);
        // 锁里一看已经都开始做了
        if (number == null) return new RefundedStop(null, null, first.waiting());
        return new RefundedStop(number, read(() -> head(entity, store, number, false)).getVersion(), first.waiting());
    }

    @Override
    public List<Unfinished> unfinished(String entity, String store, String storeOrderNo, String batchNo) {
        outside();
        var batch = read(() -> batch(entity, store, batchNo));
        if (!"ACCEPTED".equals(batch.getStatus())) return List.of();
        var paid = paidRefunds.on(batch, storeOrderNo);
        if (paid == null) return List.of();
        var sold = paid.lines().stream().map(PaidBatchRefunds.PaidLine::foodLineNo).collect(Collectors.toSet());
        return kitchen.getObject().queue(entity, store, null, batchNo).stream()
                .filter(t -> "MAKE".equals(t.taskRole()) && sold.contains(t.foodLineNo())
                        && !Set.of("SERVED", "VOIDED").contains(t.status()))
                .map(t -> {
                    var gone = kitchen.getObject().events(entity, store, t.taskNo()).stream()
                            .filter(e -> "LOSS".equals(e.action())).map(EventVO::qty)
                            .reduce(t.servedQty(), BigDecimal::add);
                    return new Unfinished(t.taskNo(), t.version(), t.foodLineNo(),
                            t.qty().subtract(t.voidQty()).subtract(gone), t.makingQty().subtract(gone));
                }).toList();
    }

    /** @param waiting 还有菜说不清能不能停：店员的退菜没定案，或单独退过其中一项、凑不成整份 */
    private record UncookedDishes(List<Line> lines, boolean waiting) { }

    /** 这几行里还没开始做的整份。分过份的菜一次只算一份：同一张退菜里一道菜只能出现一次。 */
    private UncookedDishes uncooked(FnbOrderBatch batch, PaidBatchRefunds.Paid paid) {
        String entity = batch.getEntityNo();
        var tasks = kitchen.getObject().queue(entity, batch.getStoreNo(), null, batch.getBatchNo()).stream()
                .filter(t -> "MAKE".equals(t.ticketKind()) && "MAKE".equals(t.taskRole())).toList();
        var wanted = new LinkedHashMap<String, Line>();
        boolean waiting = false;
        for (var sold : paid.lines()) {
            String dish = sold.foodLineNo();
            if (wanted.containsKey(dish)) continue;
            if (undecided(entity, dish)) {
                waiting = true;
                continue;
            }
            var line = lines.selectOne(Wrappers.<FnbOrderLine>lambdaQuery()
                    .eq(FnbOrderLine::getTenantNo, "MAIN")
                    .eq(FnbOrderLine::getEntityNo, entity)
                    .eq(FnbOrderLine::getFoodLineNo, dish));
            var left = line.getQty();
            boolean partly = false;
            for (var item : lineReturns(entity, dish)) {
                if (WITHDRAWN.contains(head(entity, item).getStatus())) continue;
                if (item.getComponentNo() != null) partly = true;
                else left = left.subtract(item.getQty());
            }
            if (sold.portionNo() != null) left = left.min(paidRefunds.free(batch, sold.portionNo()));
            boolean untouched = tasks.stream().noneMatch(t -> dish.equals(t.foodLineNo()));
            for (var task : tasks) {
                if (!dish.equals(task.foodLineNo())) continue;
                var free = task.qty().subtract(task.voidQty()).subtract(task.makingQty()).max(BigDecimal.ZERO);
                untouched |= free.signum() > 0;
                if (task.componentNo() != null)
                    free = free.multiply(line.getQty()).divide(component(entity, task).getQty(), 6, RoundingMode.DOWN);
                left = left.min(free);
            }
            // 按份卖的只停整份；称重的动过就不停
            if (line.getQty().stripTrailingZeros().scale() <= 0) left = left.setScale(0, RoundingMode.DOWN);
            else if (left.compareTo(line.getQty()) != 0) left = BigDecimal.ZERO;
            if (left.signum() > 0) wanted.put(dish, new Line(dish, left, null, sold.portionNo()));
            else if (partly && untouched) waiting = true;
        }
        return new UncookedDishes(List.copyOf(wanted.values()), waiting);
    }

    private FnbOrderComponent component(String entity, TaskVO task) {
        var part = components.selectOne(Wrappers.<FnbOrderComponent>lambdaQuery()
                .eq(FnbOrderComponent::getTenantNo, "MAIN")
                .eq(FnbOrderComponent::getEntityNo, entity)
                .eq(FnbOrderComponent::getFoodLineNo, task.foodLineNo())
                .eq(FnbOrderComponent::getComponentNo, task.componentNo()));
        if (part == null) throw conflict();
        return part;
    }

    private boolean undecided(String entity, String foodLineNo) {
        return lineReturns(entity, foodLineNo).stream().map(item -> head(entity, item))
                .anyMatch(head -> "PENDING".equals(head.getKitchenStatus())
                        && !Set.of("CANCELLED", "REJECTED").contains(head.getStatus()));
    }

    private List<FnbReturnItem> lineReturns(String entity, String foodLineNo) {
        return items.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                .eq(FnbReturnItem::getTenantNo, "MAIN")
                .eq(FnbReturnItem::getEntityNo, entity)
                .eq(FnbReturnItem::getFoodLineNo, foodLineNo));
    }

    private FnbReturn head(String entity, FnbReturnItem item) {
        return returns.selectOne(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getTenantNo, "MAIN")
                .eq(FnbReturn::getEntityNo, entity)
                .eq(FnbReturn::getReturnNo, item.getReturnNo()));
    }

    /** 这一行（或这个组件）已经按退菜停做掉的数量。 */
    private BigDecimal covered(String entity, String foodLineNo, String componentNo, FnbOrderComponent part) {
        var total = BigDecimal.ZERO;
        for (var item : lineReturns(entity, foodLineNo)) {
            if ("LOSS".equals(item.getKitchenDisposition()) && refundRecords != null) {
                total = total.add(stopped(entity, item, componentNo));
                continue;
            }
            if (!"CANCEL".equals(item.getKitchenDisposition())) continue;
            if (Objects.equals(componentNo, item.getComponentNo())) total = total.add(item.getQty());
            else if (item.getComponentNo() == null) {
                var line = lines.selectOne(Wrappers.<FnbOrderLine>lambdaQuery()
                        .eq(FnbOrderLine::getTenantNo, "MAIN")
                        .eq(FnbOrderLine::getEntityNo, entity)
                        .eq(FnbOrderLine::getFoodLineNo, foodLineNo));
                total = total.add(KitchenReturnServiceImpl.quantity(item.getQty(), part.getQty(), line.getQty()));
            }
        }
        return total;
    }

    /** 付过钱的退菜一半没做一半做了，整行记的是报损，没做的那几份另外记着 */
    private BigDecimal stopped(String entity, FnbReturnItem item, String componentNo) {
        var row = head(entity, item);
        if (!FnbReturn.NOT_REQUESTED.equals(row.getFinancialStatus())
                || BusinessReturnDocuments.read(row, json).refund() == null) return BigDecimal.ZERO;
        var stopped = refundRecords.stopped(
                refundRecords.intent(entity, row.getStoreNo(), row.getReturnNo(), false));
        return stopped == null ? BigDecimal.ZERO : stopped.stream()
                .filter(s -> item.getFoodLineNo().equals(s.foodLineNo())
                        && Objects.equals(componentNo, s.componentNo()))
                .map(ReturnKitchenSettlement.Stopped::qty).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    public PageData<ReturnSummaryVO> list(String entity, String store, ListReq request) {
        id(entity);
        id(store);
        int page = request.page() == null ? 1 : request.page();
        int size = request.size() == null ? 20 : request.size();
        return read(() -> {
            var found = returns.selectPage(new Page<FnbReturn>(page, size),
                    Wrappers.<FnbReturn>lambdaQuery()
                            .eq(FnbReturn::getTenantNo, "MAIN")
                            .eq(FnbReturn::getEntityNo, entity)
                            .eq(FnbReturn::getStoreNo, store)
                            // 付过款的售后也在这张表里，不归这里列
                            .eq(FnbReturn::getFinancialStatus, FnbReturn.NOT_REQUESTED)
                            .eq(request.checkNo() != null, FnbReturn::getCheckNo, request.checkNo())
                            .in(request.status() == null, FnbReturn::getStatus, FnbReturn.UNSETTLED)
                            .eq(request.status() != null, FnbReturn::getStatus, request.status())
                            .orderByDesc(FnbReturn::getId));
            return PageData.of(found.getRecords().stream().map(this::summary).toList(), found.getTotal(), page, size);
        });
    }

    private ReturnSummaryVO summary(FnbReturn row) {
        var detail = items.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                .eq(FnbReturnItem::getTenantNo, "MAIN")
                .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                .eq(FnbReturnItem::getReturnNo, row.getReturnNo())
                .orderByAsc(FnbReturnItem::getReturnItemNo));
        var skus = lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                        .eq(FnbOrderLine::getTenantNo, "MAIN")
                        .eq(FnbOrderLine::getEntityNo, row.getEntityNo())
                        .eq(FnbOrderLine::getBatchNo, row.getBatchNo())).stream()
                .collect(Collectors.toMap(FnbOrderLine::getFoodLineNo, FnbOrderLine::getSkuNo));
        var frozen = BusinessReturnDocuments.read(row, json);
        return new ReturnSummaryVO(row.getReturnNo(), row.getCheckNo(), row.getBatchNo(), row.getVersion(),
                row.getStatus(), row.getKitchenStatus(),
                origin(row.getRequestKey()),
                row.getReason(), row.getCreatedBy(), row.getCreatedAt().toInstant(ZoneOffset.UTC),
                detail.stream().map(item -> new SummaryLine(item.getFoodLineNo(), item.getComponentNo(),
                        skus.get(item.getFoodLineNo()), item.getQty())).toList(),
                refund(row, frozen), frozen.portions());
    }

    private static String origin(String requestKey) {
        if (requestKey.startsWith(SHORTAGE_KEY)) return "SHORTAGE";
        if (requestKey.startsWith(UNCOOKED_KEY)) return "UNCOOKED";
        if (requestKey.startsWith(REFUNDED_KEY)) return "REFUNDED";
        if (requestKey.startsWith(WRITTEN_OFF_KEY)) return "WRITTEN_OFF";
        return requestKey.startsWith(CUSTOMER_KEY) ? "CUSTOMER" : "STAFF";
    }

    @Override
    public ReturnVO get(String entity, String store, String number) {
        id(entity);
        id(store);
        id(number);
        return read(() -> view(head(entity, store, number, false)));
    }

    @Override
    public ReturnVO cancel(
            String entity,
            String store,
            String actor,
            String number,
            CancelReq request,
            String key) {
        if (request == null) throw bad();
        version(request.version());
        return withdraw(entity, store, actor, number, request, key, "cancel", "CANCELLED", "CANCEL");
    }

    @Override
    public ReturnVO reject(String entity, String store, String actor, RejectReq request, String key) {
        version(request.version());
        return withdraw(entity, store, actor, request.returnNo(),
                new CancelReq(request.version(), request.reason()), key, "reject", "REJECTED", "REJECT");
    }

    /** 撤回与驳回：厨房还没处理的申请作废，占住的数量放回，应收不动。没进厨房整批转来的也可以，之后异常重新打开。{@code version} 为空表示撤现在这一版（顾客撤回）。 */
    private ReturnVO withdraw(
            String entity,
            String store,
            String actor,
            String number,
            CancelReq request,
            String key,
            String verb,
            String status,
            String action) {
        id(entity);
        id(store);
        id(actor);
        id(number);
        key(key);
        reason(request.reason());
        String operation =
                FoodCommandFingerprint.hash(
                        "business-return-" + verb + "-key:v1", entity, store, number, key);
        String hash =
                FoodCommandFingerprint.hash(
                        "business-return-" + verb + ":v1",
                        actor,
                        number,
                        json.writeValueAsString(request));
        var initial = read(() -> head(entity, store, number, false));
        var frozen = BusinessReturnDocuments.read(initial, json);
        // 退钱的不改应收，不看帐单
        var checkedDishes = frozen.refund() != null ? null
                : frozen.items().stream().map(SourceItem::foodLineNo).distinct().toList();
        // 厨房处理到一半断掉的先收尾：真停做了就不能再撤
        kitchenClaims.resolve(initial);
        boolean uncooked = initial.getRequestKey() != null && initial.getRequestKey().startsWith(UNCOOKED_KEY);
        // 从没进过厨房，「已处理」只是记着不做；其余已处理的是厨房真动过了
        String kitchenStatus = uncooked && "HANDLED".equals(initial.getKitchenStatus()) ? "HANDLED" : "PENDING";
        if (uncooked && exceptions != null) {
            var exception = exceptions.overdue(entity, store, initial.getBatchNo());
            if (exception != null) exceptions.touch(exception);
        }
        var withdrawn = underBatchLock(
                entity,
                store,
                initial.getBatchNo(),
                ignored -> {
                    var row = head(entity, store, number, true);
                    BusinessReturnDocuments.read(row, json);
                    var previous =
                            actions.selectList(
                                    Wrappers.<FnbReturnAction>lambdaQuery()
                                            .eq(FnbReturnAction::getTenantNo, "MAIN")
                                            .eq(FnbReturnAction::getEntityNo, entity)
                                            .eq(FnbReturnAction::getStoreNo, store)
                                            .eq(FnbReturnAction::getReturnNo, number)
                                            .eq(FnbReturnAction::getRequestNo, operation));
                    if (!previous.isEmpty()) {
                        if (previous.size() != 1
                                || !actor.equals(previous.getFirst().getOperatorNo())
                                || !hash.equals(previous.getFirst().getRequestHash()))
                            throw conflict();
                        return view(row);
                    }
                    long expected = request.version() == null ? row.getVersion() : request.version();
                    // 批准了但厨房没做成、停在那里的付款退菜，也能撤
                    var approval = refundRecords == null || frozen.refund() == null ? null
                            : refundRecords.intent(entity, store, number, true);
                    boolean stalled = approval != null && ReturnRefundRecords.stalled(row, approval);
                    if (expected != row.getVersion()
                            || !stalled && !FnbReturn.BUSINESS_REQUESTED.equals(row.getStatus())
                            || !kitchenStatus.equals(row.getKitchenStatus())
                            || row.getCoreCaseRef() != null
                            // 批准过的（就算退款没受理）库存可能已经放回，不能再改成要做
                            || uncooked && approval != null
                            || !FnbReturn.NOT_REQUESTED.equals(row.getFinancialStatus())) throw conflict();
                    if (returns.update(
                                    null,
                                    Wrappers.<FnbReturn>lambdaUpdate()
                                            .eq(FnbReturn::getTenantNo, "MAIN")
                                            .eq(FnbReturn::getEntityNo, entity)
                                            .eq(FnbReturn::getStoreNo, store)
                                            .eq(FnbReturn::getReturnNo, number)
                                            .eq(FnbReturn::getVersion, expected)
                                            .eq(FnbReturn::getStatus, row.getStatus())
                                            .eq(FnbReturn::getKitchenStatus, kitchenStatus)
                                            .eq(FnbReturn::getFinancialStatus, FnbReturn.NOT_REQUESTED)
                                            .isNull(FnbReturn::getCoreCaseRef)
                                            // 作废了就不再算停做：之后按停做放库存、算缺货都不能带上它
                                            .set(FnbReturn::getKitchenStatus, "PENDING")
                                            .set(FnbReturn::getStatus, status)
                                            .set(FnbReturn::getVersion, expected + 1)
                                            .set(FnbReturn::getUpdatedBy, actor)
                                            .set(FnbReturn::getUpdatedAt, now()))
                            != 1) throw conflict();
                    if (stalled) refundRecords.withdraw(approval, actor);
                    if (uncooked) items.update(null, Wrappers.<FnbReturnItem>lambdaUpdate()
                            .eq(FnbReturnItem::getTenantNo, "MAIN")
                            .eq(FnbReturnItem::getEntityNo, entity)
                            .eq(FnbReturnItem::getReturnNo, number)
                            .set(FnbReturnItem::getKitchenDisposition, "KEEP"));
                    var audit = new FnbReturnAction();
                    stamp(audit, actor);
                    audit.setEntityNo(entity);
                    audit.setStoreNo(store);
                    audit.setOperationNo(BizKey.next("FACT"));
                    audit.setReturnNo(number);
                    audit.setAction(action);
                    audit.setOperatorNo(actor);
                    audit.setRequestNo(operation);
                    audit.setReason(request.reason());
                    audit.setRequestHash(hash);
                    audit.setResultHash(FoodCommandFingerprint.hash(status, number));
                    if (actions.insert(audit) != 1) throw conflict();
                    changed(
                            row,
                            "RETURN_" + action,
                            operation,
                            Math.addExact(expected, 1),
                            items
                                    .selectList(
                                            Wrappers.<FnbReturnItem>lambdaQuery()
                                                    .eq(FnbReturnItem::getEntityNo, entity)
                                                    .eq(FnbReturnItem::getReturnNo, number))
                                    .stream()
                                    .map(FnbReturnItem::getFoodLineNo)
                                    .distinct()
                                    .toList());
                    return view(head(entity, store, number, false));
                },
                checkedDishes, BusinessReturnDocuments.portionNos(frozen));
        if (uncooked && exceptions != null) reopenException(initial);
        return withdrawn;
    }

    private List<SourceItem> sourceItems(
            String entity, FnbOrderBatch batch, CreateReq request, Result proof) {
        try {
            return checkedSourceItems(entity, batch, request, proof);
        } catch (JacksonException malformed) {
            throw conflict();
        }
    }

    private List<SourceItem> checkedSourceItems(
            String entity, FnbOrderBatch batch, CreateReq request, Result proof) {
        var tree = json.readTree(batch.getFrozenRequest());
        var unitsNode = tree.path("facts").path("payload").path("units");
        if (!unitsNode.isArray() || unitsNode.size() == 0 || unitsNode.size() > 1000)
            throw unsupported();
        var frozenUnits = new HashMap<String, List<Unit>>();
        for (var node : unitsNode) {
            var unit = json.treeToValue(node, Unit.class);
            if (unit == null
                    || unit.sourceLineNo() == null
                    || unit.componentRef() == null
                    || !unit.componentRef().matches("[0-9a-f]{64}")
                    || unit.quantity() == null
                    || unit.kind() == null
                    || !(Set.of("MAIN", "ADDON").contains(unit.kind())
                            || unit.kind().startsWith("BUNDLE_"))) throw conflict();
            KitchenQuantityPolicy.positive(unit.quantity());
            frozenUnits
                    .computeIfAbsent(unit.sourceLineNo(), ignored -> new ArrayList<>())
                    .add(unit);
        }
        final boolean unbilled = proof == null;
        var proofUnits = new HashMap<String, IndustryOrderPort.Allocation>();
        for (var unit : unbilled ? List.<IndustryOrderPort.Allocation>of() : proof.allocations())
            if (proofUnits.put(unit.sourceLineNo() + ":" + unit.componentRef(), unit) != null) {
                throw conflict();
            }
        var result = new ArrayList<SourceItem>();
        for (var requested : request.lines()) {
            var line =
                    lines.selectOne(
                            Wrappers.<FnbOrderLine>lambdaQuery()
                                    .eq(FnbOrderLine::getTenantNo, "MAIN")
                                    .eq(FnbOrderLine::getEntityNo, entity)
                                    .eq(FnbOrderLine::getBatchNo, batch.getBatchNo())
                                    .eq(FnbOrderLine::getFoodLineNo, requested.foodLineNo()));
            if (line == null) throw missing();
            KitchenQuantityPolicy.positive(line.getQty());
            if (requested.componentNo() == null && requested.qty().compareTo(line.getQty()) > 0
                    || line.getSourceLineRef() == null
                    || line.getVersion() == null) {
                throw conflict();
            }
            var units = frozenUnits.get(line.getSourceLineRef());
            if (units == null || units.isEmpty()) throw conflict();
            var mainUnits = units.stream().filter(u -> "MAIN".equals(u.kind())).toList();
            if (mainUnits.size() != 1
                    || !Objects.equals(line.getSkuNo(), mainUnits.getFirst().skuNo())
                    || mainUnits.getFirst().quantity().compareTo(line.getQty()) != 0)
                throw conflict();
            var original =
                    allocations.selectList(
                            Wrappers.<FnbCoreLineAllocation>lambdaQuery()
                                    .eq(FnbCoreLineAllocation::getTenantNo, "MAIN")
                                    .eq(FnbCoreLineAllocation::getEntityNo, entity)
                                    .eq(
                                            FnbCoreLineAllocation::getFoodLineNo,
                                            line.getFoodLineNo()));
            var parts =
                    components.selectList(
                            Wrappers.<FnbOrderComponent>lambdaQuery()
                                    .eq(FnbOrderComponent::getTenantNo, "MAIN")
                                    .eq(FnbOrderComponent::getEntityNo, entity)
                                    .eq(FnbOrderComponent::getFoodLineNo, line.getFoodLineNo()));
            if (!unbilled && original.size() != units.size()
                    || units.size() > 1 && parts.size() != units.size())
                throw conflict();
            var partByRef = new HashMap<String, FnbOrderComponent>();
            for (var part : parts) {
                var selected = json.readValue(part.getSelectionSnapshot(), Unit.class);
                if (selected == null
                        || !line.getSourceLineRef().equals(selected.sourceLineNo())
                        || selected.componentRef() == null
                        || selected.quantity() == null
                        || part.getQty() == null
                        || part.getQty().compareTo(selected.quantity()) != 0
                        || !Objects.equals(part.getSkuNo(), selected.skuNo())
                        || part.getVersion() == null
                        || partByRef.put(selected.componentRef(), part) != null) throw conflict();
                var expected =
                        units.stream()
                                .filter(u -> selected.componentRef().equals(u.componentRef()))
                                .findFirst()
                                .orElseThrow(BusinessReturnServiceImpl::conflict);
                if (!Objects.equals(expected.kind(), selected.kind())
                        || !Objects.equals(expected.skuNo(), selected.skuNo())
                        || expected.quantity().compareTo(selected.quantity()) != 0
                        || part.getSourceComponentRef() != null
                                && !selected.componentRef().equals(part.getSourceComponentRef())
                        || part.getComponentKind() != null
                                && !Objects.equals(selected.kind(), part.getComponentKind())) {
                    throw conflict();
                }
            }
            var byRef = new HashMap<String, FnbCoreLineAllocation>();
            for (var allocation : original)
                if (byRef.put(allocation.getSourceComponentRef(), allocation) != null)
                    throw conflict();
            var source = new ArrayList<ComponentSource>();
            FnbCoreLineAllocation main = null;
            var seen = new HashSet<String>();
            for (var unit : units) {
                if (!seen.add(unit.componentRef())) throw conflict();
                var allocation = unbilled ? unbilledAllocation(unit) : byRef.get(unit.componentRef());
                var core = proofUnits.get(line.getSourceLineRef() + ":" + unit.componentRef());
                if (!unbilled && (allocation == null
                        || core == null
                        || allocation.getQty() == null
                        || allocation.getVersion() == null
                        || allocation.getQty().compareTo(unit.quantity()) != 0
                        || allocation.getOrderItemId() == null
                        || allocation.getOrderItemId() != core.orderItemId()
                        || core.qty() <= 0
                        || allocation.getQty().compareTo(core.saleQuantity()) != 0
                        || !Objects.equals(allocation.getCoreSnapshotHash(), core.hash())
                        || allocation.getCoreSnapshotHash() == null
                        || !allocation.getCoreSnapshotHash().matches("[0-9a-f]{64}")
                        || !Objects.equals(allocation.getCurrency(), proof.currency())))
                    throw conflict();
                var part = partByRef.get(unit.componentRef());
                if (!parts.isEmpty()
                        && (part == null || part.getQty().compareTo(unit.quantity()) != 0))
                    throw conflict();
                if ("MAIN".equals(unit.kind())) main = allocation;
                // Every component delta must remain representable by the original kitchen quantity
                // contract.
                if (requested.componentNo() == null)
                    KitchenReturnServiceImpl.quantity(
                            requested.qty(), allocation.getQty(), line.getQty());
                source.add(
                        new ComponentSource(
                                unit.componentRef(),
                                unit.kind(),
                                allocation.getAllocationNo(),
                                allocation.getOrderItemId(),
                                allocation.getQty(),
                                allocation.getUnit(),
                                allocation.getCoreSnapshotHash(),
                                allocation.getVersion(),
                                part == null ? null : part.getComponentNo(),
                                part == null ? null : part.getVersion()));
            }
            if (main == null
                    || main.getQty().compareTo(line.getQty()) != 0
                    || !seen.containsAll(partByRef.keySet())) throw conflict();
            if (requested.componentNo() != null) {
                var selected =
                        source.stream()
                                .filter(c -> requested.componentNo().equals(c.componentNo()))
                                .findFirst()
                                .orElseThrow(BusinessReturnServiceImpl::conflict);
                if ("MAIN".equals(selected.kind())
                        || requested.qty().compareTo(selected.originalQty()) > 0) throw conflict();
                result.add(
                        new SourceItem(
                                line.getFoodLineNo(),
                                line.getSourceLineRef(),
                                selected.allocationNo(),
                                selected.orderItemId(),
                                requested.qty(),
                                selected.originalQty(),
                                line.getVersion(),
                                List.of(selected)));
            } else
                result.add(
                        new SourceItem(
                                line.getFoodLineNo(),
                                line.getSourceLineRef(),
                                main.getAllocationNo(),
                                main.getOrderItemId(),
                                requested.qty(),
                                line.getQty(),
                                line.getVersion(),
                                source.stream()
                                        .sorted(
                                                Comparator.comparing(
                                                        ComponentSource::sourceComponentRef))
                                        .toList()));
        }
        return List.copyOf(result);
    }

    private void capacity(String entity, String store, String batch, SourceItem source) {
        var previous =
                items.selectList(
                        Wrappers.<FnbReturnItem>lambdaQuery()
                                .eq(FnbReturnItem::getTenantNo, "MAIN")
                                .eq(FnbReturnItem::getEntityNo, entity)
                                .eq(FnbReturnItem::getFoodLineNo, source.foodLineNo())
                                .last("LIMIT 10001"));
        if (previous.size() > 10000) throw conflict();
        var reserved = new HashMap<String, BigDecimal>();
        for (var item : previous) {
            var prior =
                    returns.selectOne(
                            Wrappers.<FnbReturn>lambdaQuery()
                                    .eq(FnbReturn::getTenantNo, "MAIN")
                                    .eq(FnbReturn::getEntityNo, entity)
                                    .eq(FnbReturn::getReturnNo, item.getReturnNo()));
            if (prior == null
                    || !store.equals(prior.getStoreNo())
                    || !batch.equals(prior.getBatchNo())) throw conflict();
            if (Set.of("CANCELLED", "REJECTED")
                            .contains(Objects.requireNonNullElse(prior.getStatus(), ""))
                    && "PENDING".equals(prior.getKitchenStatus())
                    && Set.of("NONE", FnbReturn.NOT_REQUESTED)
                            .contains(Objects.requireNonNullElse(prior.getFinancialStatus(), "")))
                continue;
            var frozen = BusinessReturnDocuments.read(prior, json);
            var claimed =
                    frozen.items().stream()
                            .filter(i -> i.foodLineNo().equals(source.foodLineNo()))
                            .findFirst()
                            .orElseThrow(BusinessReturnServiceImpl::conflict);
            for (var component : claimed.components())
                reserved.merge(
                        component.sourceComponentRef(),
                        KitchenReturnServiceImpl.quantity(
                                claimed.qty(), component.originalQty(), claimed.originalQty()),
                        BigDecimal::add);
        }
        for (var component : source.components()) {
            var requested =
                    KitchenReturnServiceImpl.quantity(
                            source.qty(), component.originalQty(), source.originalQty());
            if (reserved.getOrDefault(component.sourceComponentRef(), BigDecimal.ZERO)
                            .add(requested)
                            .compareTo(component.originalQty())
                    > 0) throw conflict();
        }
    }

    private ReturnVO view(FnbReturn row) {
        var frozen = BusinessReturnDocuments.read(row, json);
        var source = new HashMap<String, SourceItem>();
        frozen.items().forEach(i -> source.put(i.foodLineNo(), i));
        var detail =
                items.selectList(
                        Wrappers.<FnbReturnItem>lambdaQuery()
                                .eq(FnbReturnItem::getTenantNo, "MAIN")
                                .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                                .eq(FnbReturnItem::getReturnNo, row.getReturnNo())
                                .orderByAsc(FnbReturnItem::getReturnItemNo));
        if (detail.size() != source.size()) throw conflict();
        var seen = new HashSet<String>();
        var output = new ArrayList<ItemVO>();
        for (var item : detail) {
            var original = source.get(item.getFoodLineNo());
            if (original == null
                    || !seen.add(item.getFoodLineNo())
                    || item.getQty() == null
                    || item.getQty().compareTo(original.qty()) != 0
                    || !Objects.equals(
                            item.getCoreLineAllocationRef(), original.mainAllocationNo()))
                throw conflict();
            output.add(
                    new ItemVO(
                            item.getReturnItemNo(),
                            item.getFoodLineNo(),
                            original.sourceLineRef(),
                            item.getQty(),
                            item.getKitchenDisposition(),
                            item.getCoreLineAllocationRef()));
        }
        return new ReturnVO(
                row.getReturnNo(),
                row.getBatchNo(),
                row.getStoreNo(),
                row.getVersion(),
                row.getStatus(),
                row.getFinancialStatus(),
                row.getKitchenStatus(),
                row.getCoreCaseRef(),
                frozen.refund() != null,
                frozen.refund() == null && "APPROVED".equals(row.getStatus()),
                row.getReason(),
                frozen.actorNo(),
                output,
                frozen,
                refund(row, frozen));
    }

    private FnbOrderBatch batch(String entity, String store, String number) {
        var row =
                batches.selectOne(
                        Wrappers.<FnbOrderBatch>lambdaQuery()
                                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                                .eq(FnbOrderBatch::getEntityNo, entity)
                                .eq(FnbOrderBatch::getStoreNo, store)
                                .eq(FnbOrderBatch::getBatchNo, number));
        if (row == null) throw missing();
        return row;
    }

    private FnbCoreOrderBinding binding(String entity, String batch) {
        var row =
                bindings.selectOne(
                        Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                                .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                                .eq(FnbCoreOrderBinding::getEntityNo, entity)
                                .eq(FnbCoreOrderBinding::getBatchNo, batch)
                                .eq(FnbCoreOrderBinding::getStatus, "BOUND"));
        if (row == null
                || row.getPaymentRootNo() == null
                || row.getStoreOrderNo() == null
                || row.getVersion() == null) throw conflict();
        return row;
    }

    private FnbReturn head(String entity, String store, String number, boolean lock) {
        var row =
                returns.selectOne(
                        Wrappers.<FnbReturn>lambdaQuery()
                                .eq(FnbReturn::getTenantNo, "MAIN")
                                .eq(FnbReturn::getEntityNo, entity)
                                .eq(FnbReturn::getStoreNo, store)
                                .eq(FnbReturn::getReturnNo, number)
                                .last(lock ? "FOR UPDATE" : ""));
        if (row == null) throw missing();
        return row;
    }

    private FnbReturn byKey(String entity, String store, String key) {
        return returns.selectOne(
                Wrappers.<FnbReturn>lambdaQuery()
                        .eq(FnbReturn::getTenantNo, "MAIN")
                        .eq(FnbReturn::getEntityNo, entity)
                        .eq(FnbReturn::getStoreNo, store)
                        .eq(FnbReturn::getRequestKey, key));
    }

    /** 没有零售订单时，用冻结的单位充当「原始分配」：数量照抄，零售的编号与摘要都为空。 */
    private static FnbCoreLineAllocation unbilledAllocation(Unit unit) {
        var row = new FnbCoreLineAllocation();
        row.setQty(unit.quantity());
        row.setUnit("EA");
        return row;
    }

    /** 先吃后付、堂食、挂在预点单上，而且从来没有过零售订单的对应关系。 */
    private boolean unbilled(String entity, FnbOrderBatch batch) {
        return "POSTPAY".equals(batch.getPayMode()) && "DINE_IN".equals(batch.getFulfillment())
                && batch.getCheckNo() != null
                && bindings.selectCount(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                        .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                        .eq(FnbCoreOrderBinding::getEntityNo, entity)
                        .eq(FnbCoreOrderBinding::getBatchNo, batch.getBatchNo())) == 0;
    }

    private static void accepted(FnbOrderBatch row) {
        if (!"ACCEPTED".equals(row.getStatus())
                || row.getAcceptedAt() == null
                || row.getCartVersion() == null
                || row.getCartNo() == null
                || row.getBuyerNo() == null && row.getPartyNo() == null
                || row.getFrozenRequest() == null) {
            throw unsupported();
        }
    }

    private static void unpaid(FnbOrderBatch batch, FnbCoreOrderBinding binding, Result proof) {
        if (proof == null
                || !"WAIT_PAY".equals(proof.status())
                || !"POSTPAY".equals(proof.orderMode())
                || proof.currency() == null
                || !proof.currency().matches("[A-Z]{3}")
                || proof.inventoryLifecycleVersion() != 3
                || !proof.acceptedUnpaid()
                || !binding.getPaymentRootNo().equals(proof.orderNo())
                || !binding.getStoreOrderNo().equals(proof.subOrderNo())
                || !Objects.equals(batch.getQuoteRef(), proof.quoteNo())
                || batch.getCartVersion() != proof.sourceVersion()) {
            throw unsupported();
        }
    }

    private void replay(FnbReturn row, String actor, String batch, String hash) {
        BusinessReturnDocuments.read(row, json);
        if (!actor.equals(row.getCreatedBy())
                || !batch.equals(row.getBatchNo())
                || !hash.equals(row.getRequestHash())) throw conflict();
    }

    private static CreateReq normalize(CreateReq request) {
        if (request == null) throw bad();
        version(request.batchVersion());
        reason(request.reason());
        if (request.checkNo() != null) id(request.checkNo());
        if (request.lines() == null || request.lines().isEmpty() || request.lines().size() > 256)
            throw bad();
        var seen = new HashSet<String>();
        var lines = new ArrayList<Line>();
        for (var line : request.lines()) {
            if (line == null) throw bad();
            id(line.foodLineNo());
            KitchenQuantityPolicy.positive(line.qty());
            if (!seen.add(line.foodLineNo())) throw bad();
            if (line.componentNo() != null) id(line.componentNo());
            if (line.portionNo() != null) id(line.portionNo());
            lines.add(
                    new Line(
                            line.foodLineNo(),
                            new BigDecimal(line.qty().stripTrailingZeros().toPlainString()),
                            line.componentNo(),
                            line.portionNo()));
        }
        return new CreateReq(
                request.batchVersion(),
                lines.stream().sorted(Comparator.comparing(Line::foodLineNo)).toList(),
                request.reason(),
                request.checkNo());
    }

    /**
     * 先锁预点单、再锁批次（下单模块的锁），在锁里开退菜自己的事务写。付过钱的批次不锁预点单（{@code checks} 为假）：
     * 不再动应收，桌也可能已经结帐关掉了。
     */
    private <T> T underBatchLock(
            String entity, String store, String batchNo, Function<FnbOrderBatch, T> body,
            List<String> checkedDishes, List<String> checkedPortions) {
        Runnable checksFirst =
                checkGuard == null || checkedDishes == null ? null
                        : () -> checkGuard.lockDishChecks(entity, store, batchNo, checkedDishes, checkedPortions);
        try {
            return read(
                    () ->
                            batchLock.hold(
                                    entity,
                                    store,
                                    batchNo,
                                    checksFirst,
                                    batch -> write.execute(status -> body.apply(batch))));
        } catch (ConcurrencyFailureException failure) {
            throw conflict();
        }
    }

    private static <T> T read(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }

    private void stamp(BaseEntity row, String actor) {
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(now());
        row.setUpdatedAt(row.getCreatedAt());
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Original unpaid source read must run outside a FOOD transaction");
        }
    }

    private static void id(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,32}")) throw bad();
    }

    private static void key(String value) {
        if (value == null || value.isBlank() || value.length() > 128) throw bad();
    }

    private static void version(Long value) {
        if (value == null || value < 0 || value == Long.MAX_VALUE) throw bad();
    }

    private static void reason(String value) {
        if (value == null
                || value.isBlank()
                || value.length() > 255
                || !value.equals(value.strip())
                || value.codePoints().anyMatch(Character::isISOControl)) throw bad();
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException missing() {
        return BizException.of(ErrorCode.NOT_FOUND);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static BizException unsupported() {
        return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
}
