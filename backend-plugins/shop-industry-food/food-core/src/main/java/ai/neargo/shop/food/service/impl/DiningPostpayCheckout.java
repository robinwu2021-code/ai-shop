package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 订单改造 V2：餐饮后付一桌结帐。
 *
 * <p>一桌已受理的后付批次在加菜时各自已有核心单（退菜、出品、分帐都挂在上面，这一步不动它们）；结帐时按核心的应收
 * （已扣退菜）冻结成一张结帐单，再建<b>一张</b>门店订单（{@code caller=FOOD}、{@code fulfillment=DINE_IN}、订单行记
 * {@code source_batch_no}），之后刷卡、扫码、付款链接、现金都走通用的门店订单收款。
 *
 * <ol>
 *   <li>冻结（事务内锁账单）：结帐单 FROZEN，{@code quote_ref = CHECK:<账单号>}，{@code request_snapshot} 存要建的门店订单。</li>
 *   <li>建门店订单（事务外，{@code clientOrderNo} = 结帐单号，重放回原单）。</li>
 *   <li>记单号（事务内）：结帐单 COLLECTING，{@code core_cashier_ref} 与每批一行 {@code fnb_settlement_item.store_order_no} 记门店订单号。</li>
 *   <li>付清（K5 {@code StoreOrderPaid} 事件或轮询）→ SETTLED、账单 CLOSED（清台）；门店订单取消 → CANCELLED、账单照常用餐。</li>
 * </ol>
 *
 * <p>任何一步中断，轮询（{@code DiningTransactionRecoveryServiceImpl}）按结帐单接着做，不会建第二张门店订单。
 */
public class DiningPostpayCheckout {
    static final String QUOTE_PREFIX = "CHECK:";
    /** 还在下单、受理中的批次：结帐前要等它落定，否则这桌的帐不全 */
    private static final Set<String> BATCH_PENDING =
            Set.of("PREPARED", "PLACING", "UNKNOWN", "BOUND", "CANCEL_PENDING");

    /** 冻结快照：建门店订单要的全部内容，轮询据此补建 */
    record Postpay(int schema, String kind, String checkNo, String actor, String currency, long dueMinor,
            List<String> seenBatchNos, List<Part> parts, List<IndustryStoreOrderPort.Line> lines,
            long discountMinor) { }

    /** 一个后付批次：核心根、核心子单、冻结时的应收 */
    record Part(String batchNo, String rootNo, String subOrderNo, long dueMinor, long sourceVersion) { }

    private final OrderBatchMapper batches;
    private final OrderLineMapper lines;
    private final CoreOrderBindingMapper bindings;
    private final CheckMapper checks;
    private final SettlementMapper settlements;
    private final SettlementItemMapper items;
    private final Supplier<IndustryOrderPort> roots;
    private final Supplier<IndustryStoreOrderPort> storeOrders;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate write;

    public DiningPostpayCheckout(OrderBatchMapper batches, OrderLineMapper lines, CoreOrderBindingMapper bindings,
            CheckMapper checks, SettlementMapper settlements, SettlementItemMapper items,
            Supplier<IndustryOrderPort> roots, Supplier<IndustryStoreOrderPort> storeOrders, ObjectMapper json,
            Clock clock, PlatformTransactionManager manager) {
        this.batches = batches;
        this.lines = lines;
        this.bindings = bindings;
        this.checks = checks;
        this.settlements = settlements;
        this.items = items;
        this.roots = roots;
        this.storeOrders = storeOrders;
        this.json = json;
        this.clock = clock;
        this.write = new TransactionTemplate(manager);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 结帐单是不是后付一桌结帐（原有的先付结帐单 quote_ref 是核心报价号） */
    static boolean owns(FnbSettlement source) {
        return source.getQuoteRef() != null && source.getQuoteRef().startsWith(QUOTE_PREFIX);
    }

    public DiningSettlementVO checkout(String entity, String store, String actor, String checkNo, String key) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(checkNo);
        CartInputPolicy.replayKey(key);
        String requestKey = PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_KEY_V1", actor, key));
        String requestHash = PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_REQUEST_V1", entity, store, checkNo));
        var replay = sql(() -> byKey(entity, store, requestKey));
        if (replay != null) {
            if (!requestHash.equals(replay.getRequestHash())) throw conflict();
            return complete(replay);
        }
        // 这桌已经在结帐（换了一台机器、App 重开后再按结帐）：回同一张接着收；那张门店订单刚取消、还没收尾的先收尾再重新结
        var active = sql(() -> activeCheckout(entity, store, checkNo));
        if (active != null) {
            var current = recover(active);
            if ("COLLECTING".equals(current.status())) return current;
        }
        return complete(save(entity, store, actor, requestKey, requestHash, freeze(entity, store, actor, checkNo)));
    }

    /**
     * 断网时已经收了整桌的钱：金额、币别与这桌现在的应收一致，而且还没收过钱，才结帐并回可收款的结帐单；否则回空、什么都不写。
     * 可能抛冲突（还有没落定的批次、账单已关）。
     */
    public Optional<DiningSettlementVO> checkoutPaid(String entity, String store, String actor, String checkNo,
            String key, String currency, long paidMinor) {
        outside();
        var active = sql(() -> activeCheckout(entity, store, checkNo));
        if (active != null) {
            var current = recover(active);
            if ("COLLECTING".equals(current.status())) {
                return current.dueMinor() == paidMinor && currency.equals(current.currency())
                        && storeOrders().get(entity, store, current.storeOrderNo()).paidMinor() == 0
                        ? Optional.of(current) : Optional.empty();
            }
        }
        var frozen = freeze(entity, store, actor, checkNo);
        if (frozen.dueMinor() != paidMinor || !currency.equals(frozen.currency())) return Optional.empty();
        var bill = complete(save(entity, store, actor,
                PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_KEY_V1", actor, key)),
                PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_REQUEST_V1", entity, store, checkNo)), frozen));
        return Optional.of(bill).filter(b -> "COLLECTING".equals(b.status()));
    }

    /** 落结帐单 FROZEN；同一防重键回原来那张 */
    private FnbSettlement save(String entity, String store, String actor, String requestKey, String requestHash,
            Postpay frozen) {
        String checkNo = frozen.checkNo();
        return transaction(() -> {
            var check = lockCheck(entity, store, checkNo);
            if (!"OPEN".equals(check.getStatus())) throw conflict();
            var existing = byKey(entity, store, requestKey);
            if (existing != null) {
                if (!requestHash.equals(existing.getRequestHash())) throw conflict();
                return existing;
            }
            if (settlements.activeCheckoutCount(entity, checkNo) != 0) throw conflict();
            // 冻结后到写入前又受理了新批次：这次的帐不全，重来
            if (!sameRoots(frozen, accepted(entity, store, checkNo))) throw conflict();
            var settlement = new FnbSettlement();
            stamp(settlement, actor);
            settlement.setSettlementNo(BizKey.next("FSET"));
            settlement.setEntityNo(entity);
            settlement.setStoreNo(store);
            settlement.setCurrency(frozen.currency());
            settlement.setDueMinor(frozen.dueMinor());
            settlement.setStatus("FROZEN");
            settlement.setScopeHash(PricingSnapshotHash.of(frozen));
            settlement.setQuoteRef(QUOTE_PREFIX + checkNo);
            // 后付结帐不过期（门店订单自己管收款期限）；列为必填，记一天后，不据此做任何事
            settlement.setExpiresAt(now().plusDays(1));
            settlement.setRequestKey(requestKey);
            settlement.setRequestHash(requestHash);
            settlement.setRequestSnapshot(json.writeValueAsString(frozen));
            settlements.insert(settlement);
            return settlement;
        });
    }

    public DiningSettlementVO get(FnbSettlement source) {
        return view(source, postpay(source));
    }

    /** 轮询、已付事件、已取消事件共用：补建门店订单，再按门店订单的状态收尾 */
    public DiningSettlementVO recover(FnbSettlement source) {
        outside();
        var current = complete(source);
        if (!"COLLECTING".equals(current.status()) && !"SETTLED".equals(current.status())) return current;
        var frozen = postpay(source);
        var order = storeOrders().get(source.getEntityNo(), source.getStoreNo(), current.storeOrderNo());
        boolean paid = "PAID".equals(order.status()) && order.paidMinor() >= order.totalMinor();
        boolean cancelled = "CANCELLED".equals(order.status());
        if (!paid && !cancelled) return current;
        var done = transaction(() -> {
            var locked = lock(source);
            if ("COLLECTING".equals(locked.getStatus())) {
                locked.setStatus(paid ? "SETTLED" : "CANCELLED");
                update(locked);
            }
            if (paid && "SETTLED".equals(locked.getStatus())) close(locked, frozen);
            return locked;
        });
        return view(done, frozen);
    }

    /** 冻结：这桌已受理的后付批次（各自的核心应收、已扣退菜）→ 一张门店订单的行 */
    private Postpay freeze(String entity, String store, String actor, String checkNo) {
        var accepted = sql(() -> {
            var check = checks.selectOne(Wrappers.<FnbCheck>lambdaQuery()
                    .eq(FnbCheck::getEntityNo, entity)
                    .eq(FnbCheck::getCheckNo, checkNo));
            if (check == null || !store.equals(check.getStoreNo())) throw missing();
            if (!"OPEN".equals(check.getStatus())) throw conflict();
            if (batches.selectCount(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getTenantNo, "MAIN")
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getCheckNo, checkNo)
                    .in(FnbOrderBatch::getStatus, BATCH_PENDING)) != 0) throw conflict();
            return accepted(entity, store, checkNo);
        });
        var owner = roots();
        var scope = new Scope("MAIN", entity, store);
        String currency = null;
        long due = 0, discount = 0;
        var parts = new ArrayList<Part>();
        var out = new ArrayList<IndustryStoreOrderPort.Line>();
        for (var root : accepted) {
            var actual = owner.getForStore(scope, actor, root.binding().getPaymentRootNo());
            if (actual == null
                    || !root.binding().getPaymentRootNo().equals(actual.orderNo())
                    || !root.binding().getStoreOrderNo().equals(actual.subOrderNo())
                    || actual.currency() == null
                    || currency != null && !currency.equals(actual.currency())) throw conflict();
            // 已单独收过的批次（旧的整桌当面收款）、已取消的不再进这张单
            if ("PAID".equals(actual.status()) || "CANCELLED".equals(actual.status())) continue;
            currency = actual.currency();
            long receivable = actual.effectiveReceivableMinor() != null
                    ? actual.effectiveReceivableMinor() : Objects.requireNonNullElse(actual.payAmountMinor(), -1L);
            if (receivable < 0) throw conflict();
            parts.add(new Part(root.batch().getBatchNo(), actual.orderNo(), actual.subOrderNo(), receivable,
                    actual.sourceVersion()));
            due = Math.addExact(due, receivable);
            long listed = 0;
            for (var line : lines(root.batch(), actual)) {
                out.add(line);
                listed = Math.addExact(listed, line.amountMinor());
            }
            // 行合计与应收的差：多出的是批次级费用（服务费等），少的是批次级优惠，统一记整单优惠
            if (receivable > listed) {
                out.add(new IndustryStoreOrderPort.Line(root.batch().getBatchNo(), null, "其他费用", 1,
                        receivable - listed));
            } else discount = Math.addExact(discount, listed - receivable);
        }
        if (parts.isEmpty() || out.isEmpty()) throw conflict();
        return new Postpay(2, "POSTPAY", checkNo, actor, currency, due, batchNos(accepted), parts, out, discount);
    }

    /** 一批的菜：核心分摊（有退菜时用退后的）按来源行合并，品项取下单时的 SKU；全退的行不列 */
    private List<IndustryStoreOrderPort.Line> lines(FnbOrderBatch batch, IndustryOrderPort.Result actual) {
        var allocations = actual.effectiveAllocations() != null ? actual.effectiveAllocations() : actual.allocations();
        if (allocations == null) return List.of();
        var sources = sql(() -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, batch.getEntityNo())
                .eq(FnbOrderLine::getBatchNo, batch.getBatchNo())));
        var merged = new LinkedHashMap<String, long[]>();
        for (var allocation : allocations) {
            var sum = merged.computeIfAbsent(String.valueOf(allocation.sourceLineNo()), ignored -> new long[2]);
            sum[0] = Math.max(sum[0], allocation.qty());
            sum[1] = Math.addExact(sum[1], allocation.amountMinor());
        }
        var result = new ArrayList<IndustryStoreOrderPort.Line>();
        merged.forEach((ref, sum) -> {
            if (sum[0] <= 0 && sum[1] == 0) return;
            if (sum[1] < 0) throw conflict();
            var source = sources.stream().filter(l -> ref.equals(l.getSourceLineRef())).findFirst().orElse(null);
            result.add(new IndustryStoreOrderPort.Line(batch.getBatchNo(), source == null ? null : source.getSkuNo(),
                    source == null ? "餐饮" : null, (int) Math.max(1, sum[0]), sum[1]));
        });
        return result;
    }

    /** 建门店订单并记单号；已记过的直接返回 */
    private DiningSettlementVO complete(FnbSettlement source) {
        var frozen = postpay(source);
        if (!"FROZEN".equals(source.getStatus())) return view(source, frozen);
        var created = storeOrders().create(new IndustryStoreOrderPort.CreateCommand(source.getEntityNo(),
                source.getStoreNo(), frozen.actor(), "FOOD", Fulfillments.DINE_IN, source.getSettlementNo(),
                source.getSettlementNo(), frozen.currency(), frozen.lines(), frozen.discountMinor()));
        if (created.totalMinor() != frozen.dueMinor() || !frozen.currency().equals(created.currency()))
            throw conflict();
        var saved = transaction(() -> {
            var locked = lock(source);
            if (!"FROZEN".equals(locked.getStatus())) return locked;
            locked.setCoreCashierRef(created.storeOrderNo());
            locked.setStatus("COLLECTING");
            update(locked);
            for (var part : frozen.parts()) {
                var item = new FnbSettlementItem();
                stamp(item, frozen.actor());
                item.setEntityNo(locked.getEntityNo());
                item.setScopeNo(BizKey.next("FSCP"));
                item.setSettlementNo(locked.getSettlementNo());
                item.setCheckNo(frozen.checkNo());
                item.setPaymentRootNo(part.rootNo());
                item.setStoreOrderNo(created.storeOrderNo());
                item.setAllocationRef(part.subOrderNo());
                item.setDueMinor(part.dueMinor());
                item.setCoreVersion(String.valueOf(part.sourceVersion()));
                item.setScopeKey(QUOTE_PREFIX + frozen.checkNo() + ":" + part.batchNo());
                items.insert(item);
            }
            return locked;
        });
        return view(saved, frozen);
    }

    /** 付清：账单 CLOSED（清台由账单关闭的补偿扫描做）。结帐后又受理了新批次的不关，留给下一次结帐 */
    private void close(FnbSettlement settlement, Postpay frozen) {
        var check = lockCheck(settlement.getEntityNo(), settlement.getStoreNo(), frozen.checkNo());
        if (!"OPEN".equals(check.getStatus())) return;
        if (!sameRoots(frozen, accepted(settlement.getEntityNo(), settlement.getStoreNo(), frozen.checkNo()))) return;
        check.setStatus("CLOSED");
        check.setClosedAt(now());
        check.setUpdatedAt(now());
        if (checks.updateById(check) != 1) throw conflict();
    }

    private record Root(FnbOrderBatch batch, FnbCoreOrderBinding binding) { }

    private List<Root> accepted(String entity, String store, String checkNo) {
        var accepted = batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getCheckNo, checkNo)
                .eq(FnbOrderBatch::getPayMode, "POSTPAY")
                .eq(FnbOrderBatch::getStatus, "ACCEPTED")
                .orderByAsc(FnbOrderBatch::getId));
        if (accepted.isEmpty()) return List.of();
        var bound = bindings.selectList(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                .eq(FnbCoreOrderBinding::getEntityNo, entity)
                .in(FnbCoreOrderBinding::getBatchNo, accepted.stream().map(FnbOrderBatch::getBatchNo).toList())
                .eq(FnbCoreOrderBinding::getStatus, "BOUND"));
        var result = new ArrayList<Root>();
        for (var batch : accepted) {
            var matches = bound.stream().filter(b -> batch.getBatchNo().equals(b.getBatchNo())).toList();
            if (matches.size() != 1) throw conflict();
            result.add(new Root(batch, matches.getFirst()));
        }
        return result;
    }

    /** 这桌已受理的后付批次与冻结时读到的一样（没有冻结后才受理的新批次） */
    private static boolean sameRoots(Postpay frozen, List<Root> now) {
        return Set.copyOf(frozen.seenBatchNos()).equals(Set.copyOf(batchNos(now)));
    }

    private static List<String> batchNos(List<Root> roots) {
        return roots.stream().map(root -> root.batch().getBatchNo()).toList();
    }

    private Postpay postpay(FnbSettlement source) {
        if (source.getRequestSnapshot() == null || !owns(source)) throw conflict();
        var frozen = json.readValue(source.getRequestSnapshot(), Postpay.class);
        if (frozen.schema() != 2 || !"POSTPAY".equals(frozen.kind())
                || !source.getQuoteRef().equals(QUOTE_PREFIX + frozen.checkNo())
                || !Objects.equals(source.getScopeHash(), PricingSnapshotHash.of(frozen))) throw conflict();
        return frozen;
    }

    private DiningSettlementVO view(FnbSettlement source, Postpay frozen) {
        String order = source.getCoreCashierRef();
        return new DiningSettlementVO(source.getSettlementNo(), source.getStoreNo(), null, frozen.checkNo(), order,
                order, source.getStatus(), source.getCurrency(), source.getDueMinor(), source.getScopeHash(),
                source.getScopeHash(), source.getVersion(), null, null, null, false, order);
    }

    private FnbSettlement activeCheckout(String entity, String store, String checkNo) {
        return settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getQuoteRef, QUOTE_PREFIX + checkNo)
                .in(FnbSettlement::getStatus, "FROZEN", "COLLECTING"));
    }

    private FnbSettlement byKey(String entity, String store, String key) {
        return settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getRequestKey, key));
    }

    private FnbSettlement lock(FnbSettlement source) {
        var row = settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, source.getEntityNo())
                .eq(FnbSettlement::getStoreNo, source.getStoreNo())
                .eq(FnbSettlement::getSettlementNo, source.getSettlementNo())
                .last("FOR UPDATE"));
        if (row == null) throw missing();
        return row;
    }

    private FnbCheck lockCheck(String entity, String store, String checkNo) {
        var row = checks.selectOne(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getEntityNo, entity)
                .eq(FnbCheck::getCheckNo, checkNo)
                .last("FOR UPDATE"));
        if (row == null || !store.equals(row.getStoreNo())) throw missing();
        return row;
    }

    private void update(FnbSettlement source) {
        source.setUpdatedAt(now());
        if (settlements.updateById(source) != 1) throw conflict();
    }

    private void stamp(BaseEntity row, String actor) {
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

    private IndustryOrderPort roots() {
        var value = roots.get();
        if (value == null) throw unsupported();
        return value;
    }

    private IndustryStoreOrderPort storeOrders() {
        var value = storeOrders.get();
        if (value == null) throw unsupported();
        return value;
    }

    private <T> T transaction(Supplier<T> action) {
        return sql(() -> write.execute(status -> action.get()));
    }

    private static <T> T sql(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw unsupported();
    }

    private static BizException conflict() { return BizException.of(ErrorCode.CONFLICT); }

    private static BizException unsupported() { return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED); }

    private static BizException missing() { return BizException.of(ErrorCode.NOT_FOUND); }
}
