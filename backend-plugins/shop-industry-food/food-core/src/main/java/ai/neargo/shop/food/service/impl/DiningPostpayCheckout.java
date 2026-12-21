package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.service.support.CheckSettlementState;
import ai.neargo.shop.food.service.support.FrozenQuoteLines;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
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
    /** 预点单只经它读和改状态：结帐不锁预点单那一行，也不直接写它的表。 */
    private final CheckSettlementState checks;
    private final SettlementMapper settlements;
    private final SettlementItemMapper items;
    private final Supplier<IndustryOrderPort> roots;
    private final Supplier<IndustryStoreOrderPort> storeOrders;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate write;
    private OutboxPublisher events;
    private ReturnMapper returns;
    private ReturnItemMapper returnItems;

    /** 装上后，没有零售订单的后付堂食批次也能结帐（应收从批次行算，扣已核准的退菜）。不装时遇到这种批次就拒绝。 */
    public DiningPostpayCheckout withReturns(ReturnMapper returns, ReturnItemMapper returnItems) {
        this.returns = returns;
        this.returnItems = returnItems;
        return this;
    }

    public DiningPostpayCheckout(OrderBatchMapper batches, OrderLineMapper lines, CoreOrderBindingMapper bindings,
            CheckMapper checks, SettlementMapper settlements, SettlementItemMapper items,
            Supplier<IndustryOrderPort> roots, Supplier<IndustryStoreOrderPort> storeOrders, ObjectMapper json,
            Clock clock, PlatformTransactionManager manager) {
        this.batches = batches;
        this.lines = lines;
        this.bindings = bindings;
        this.checks = new CheckSettlementState(checks);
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
        return settling(entity, store, actor, checkNo,
                () -> complete(save(entity, store, actor, requestKey, requestHash,
                        freeze(entity, store, actor, checkNo))));
    }

    /**
     * 发起结帐的第一步：预点单 开着 → 结帐中，再做后面的事（开发方案 §3.3）。改不动就是冲突：
     * 已关，或者另一个结帐请求抢先了。后面没做成、结帐单也没落下，就退回开着；
     * 结帐单已经落下的（建门店订单时失败）留在结帐中，轮询接着做。进程中断留下的由超时补做退回。
     */
    private <T> T settling(String entity, String store, String actor, String checkNo, Supplier<T> work) {
        if (sql(() -> checks.find(entity, store, checkNo)) == null) throw missing();
        if (!sql(() -> checks.begin(entity, store, checkNo, actor))) throw conflict();
        try {
            return work.get();
        } catch (RuntimeException failure) {
            if (sql(() -> settlements.activeCheckoutCount(entity, checkNo)) == 0)
                sql(() -> checks.reopen(entity, store, checkNo, actor));
            throw failure;
        }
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
        return settling(entity, store, actor, checkNo, () -> {
            var frozen = freeze(entity, store, actor, checkNo);
            if (frozen.dueMinor() != paidMinor || !currency.equals(frozen.currency())) {
                // 对不上就不结：把预点单退回开着，这桌照常营业
                sql(() -> checks.reopen(entity, store, checkNo, actor));
                return Optional.empty();
            }
            var bill = complete(save(entity, store, actor,
                    PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_KEY_V1", actor, key)),
                    PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_REQUEST_V1", entity, store, checkNo)), frozen));
            return Optional.of(bill).filter(b -> "COLLECTING".equals(b.status()));
        });
    }

    /** 落结帐单 FROZEN；同一防重键回原来那张 */
    private FnbSettlement save(String entity, String store, String actor, String requestKey, String requestHash,
            Postpay frozen) {
        String checkNo = frozen.checkNo();
        // 不锁预点单：同一张预点单同时只有一个请求能把它改成结帐中（见 settling）。
        return transaction(() -> {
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
            return locked;
        });
        // 结帐单落定之后才动预点单，各是各的事务（开发方案 §3.3）。中断了：付清的由轮询重跑这里再关；
        // 取消的由结帐中超时补做退回。
        String actor = Objects.requireNonNullElse(frozen.actor(), "SYSTEM");
        if (paid && "SETTLED".equals(done.getStatus())) close(done, frozen);
        else if ("CANCELLED".equals(done.getStatus()))
            sql(() -> checks.reopen(done.getEntityNo(), done.getStoreNo(), frozen.checkNo(), actor));
        return view(done, frozen);
    }

    /** 冻结：这桌已受理的后付批次（各自的核心应收、已扣退菜）→ 一张门店订单的行 */
    private Postpay freeze(String entity, String store, String actor, String checkNo) {
        var accepted = sql(() -> {
            var check = checks.find(entity, store, checkNo);
            if (check == null) throw missing();
            // 调用方已把预点单置为结帐中（见 settling）
            if (!CheckSettlementState.SETTLING.equals(check.getStatus())) throw conflict();
            if (batches.selectCount(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getTenantNo, "MAIN")
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getCheckNo, checkNo)
                    .in(FnbOrderBatch::getStatus, BATCH_PENDING)) != 0) throw conflict();
            return accepted(entity, store, checkNo);
        });
        var owner = accepted.stream().allMatch(root -> root.binding() == null) ? null : roots();
        var scope = new Scope("MAIN", entity, store);
        String currency = null;
        long due = 0, discount = 0;
        var parts = new ArrayList<Part>();
        var out = new ArrayList<IndustryStoreOrderPort.Line>();
        for (var root : accepted) {
            if (root.binding() == null) {
                var own = unbilledLines(root.batch());
                if (currency != null && !currency.equals(own.currency())) throw conflict();
                currency = own.currency();
                long receivable = own.lines().stream().mapToLong(IndustryStoreOrderPort.Line::amountMinor).sum();
                if (receivable == 0) continue;
                parts.add(new Part(root.batch().getBatchNo(), null, null, receivable,
                        root.batch().getCartVersion()));
                due = Math.addExact(due, receivable);
                out.addAll(own.lines());
                continue;
            }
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
                // 没有零售订单的批次没有自己的根单，记成这次结帐建的门店订单（栏位必填，不改交易库的表）
                item.setPaymentRootNo(part.rootNo() == null ? created.storeOrderNo() : part.rootNo());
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

    /**
     * 付清：预点单 → 已关（清台由预点单关闭的补做扫描做）。结帐后又受理了新批次的不关，退回开着，留给下一次结帐
     * （启用结帐中之后不会再有新批次进来，这一支只照顾上线前发起的结帐）。
     */
    private void close(FnbSettlement settlement, Postpay frozen) {
        String entity = settlement.getEntityNo(), store = settlement.getStoreNo(), checkNo = frozen.checkNo();
        String actor = Objects.requireNonNullElse(frozen.actor(), "SYSTEM");
        if (!sql(() -> sameRoots(frozen, accepted(entity, store, checkNo)))) {
            sql(() -> checks.reopen(entity, store, checkNo, actor));
            return;
        }
        // 关闭和「预点单变更」事件在同一个事务里：入桌一侧收到后撤这张预点单的顾客会话。
        transaction(() -> {
            if (!checks.close(entity, store, checkNo, actor) || events == null) return null;
            var closed = checks.find(entity, store, checkNo);
            events.publish(new CheckChanged(entity, store, checkNo, "CLOSE", closed.getVersion(),
                    settlement.getSettlementNo(), null,
                    new CheckVO(checkNo, store, closed.getBusinessDate(), closed.getStatus(), closed.getPayMode(),
                            Objects.requireNonNullElse(closed.getPartySize(), 0), null, closed.getVersion()),
                    "PAID", List.of(), List.of()), new PublishOptions("FOOD_CHECK:" + checkNo, 1));
            return null;
        });
    }

    /** 付清关单时发「预点单变更」事件用；没装配时只关不发（会话靠每次使用时的状态校验失效）。 */
    public DiningPostpayCheckout withEvents(OutboxPublisher publisher) {
        this.events = publisher;
        return this;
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
            if (matches.isEmpty() && unbilled(batch)) {
                result.add(new Root(batch, null));
                continue;
            }
            if (matches.size() != 1) throw conflict();
            result.add(new Root(batch, matches.getFirst()));
        }
        return result;
    }

    /** 这桌已受理的后付批次与冻结时读到的一样（没有冻结后才受理的新批次） */
    /** 先吃后付、堂食，而且从来没有过零售订单的对应关系（StoreTradingOptions）。 */
    private boolean unbilled(FnbOrderBatch batch) {
        return "DINE_IN".equals(batch.getFulfillment()) && batch.getCheckNo() != null
                && bindings.selectCount(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                        .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                        .eq(FnbCoreOrderBinding::getEntityNo, batch.getEntityNo())
                        .eq(FnbCoreOrderBinding::getBatchNo, batch.getBatchNo())) == 0;
    }

    private record Unbilled(String currency, List<IndustryStoreOrderPort.Line> lines) { }

    /**
     * 没有零售订单的一批：每行的应收取冻结的试算结果（{@link FrozenQuoteLines}），按「行数量 − 已核准的退菜」折算。
     * 退菜还没定案（申请中、审批中）的批次不能结帐；退加料、退套餐组件这一步还不支持，遇到就拒绝。
     */
    private Unbilled unbilledLines(FnbOrderBatch batch) {
        if (returns == null || returnItems == null) throw conflict();
        return sql(() -> {
            var amounts = FrozenQuoteLines.receivableBySourceLine(json, batch.getFrozenRequest());
            String currency = json.readTree(batch.getFrozenRequest()).path("quote").path("currency").asString(null);
            if (currency == null) throw conflict();
            var heads = returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                    .eq(FnbReturn::getTenantNo, "MAIN")
                    .eq(FnbReturn::getEntityNo, batch.getEntityNo())
                    .eq(FnbReturn::getBatchNo, batch.getBatchNo()));
            var returned = new HashMap<String, BigDecimal>();
            for (var head : heads) {
                if (List.of("CANCELLED", "REJECTED").contains(head.getStatus())) continue;
                if (!"APPROVED".equals(head.getStatus())) throw conflict();
                for (var item : returnItems.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                        .eq(FnbReturnItem::getEntityNo, batch.getEntityNo())
                        .eq(FnbReturnItem::getReturnNo, head.getReturnNo()))) {
                    if (item.getComponentNo() != null) throw conflict();
                    returned.merge(item.getFoodLineNo(), item.getQty(), BigDecimal::add);
                }
            }
            var result = new ArrayList<IndustryStoreOrderPort.Line>();
            for (var line : lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                    .eq(FnbOrderLine::getTenantNo, "MAIN")
                    .eq(FnbOrderLine::getEntityNo, batch.getEntityNo())
                    .eq(FnbOrderLine::getBatchNo, batch.getBatchNo())
                    .orderByAsc(FnbOrderLine::getId))) {
                Long amount = amounts.get(line.getSourceLineRef());
                if (amount == null || line.getQty() == null || line.getQty().signum() <= 0) throw conflict();
                var kept = line.getQty().subtract(returned.getOrDefault(line.getFoodLineNo(), BigDecimal.ZERO));
                if (kept.signum() < 0) throw conflict();
                if (kept.signum() == 0) continue;
                long due = BigDecimal.valueOf(amount).multiply(kept)
                        .divide(line.getQty(), 0, RoundingMode.HALF_UP).longValueExact();
                result.add(new IndustryStoreOrderPort.Line(batch.getBatchNo(), line.getSkuNo(), null,
                        kept.setScale(0, RoundingMode.CEILING).intValueExact(), due));
            }
            return new Unbilled(currency, result);
        });
    }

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
