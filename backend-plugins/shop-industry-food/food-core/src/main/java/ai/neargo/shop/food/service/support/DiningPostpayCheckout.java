package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.DiningCheckoutBenefit;
import ai.neargo.shop.food.dto.DiningCheckoutConfirm;
import ai.neargo.shop.food.dto.BusinessReturnContracts.PortionReturn;
import ai.neargo.shop.food.dto.DiningCheckoutQuoteVO;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import ai.neargo.shop.food.dto.TableBillVO;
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
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.policy.OrderLineDisplay;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
 * <p>选了会员、活动、券的（TDD-行业结账用活动和券 §2.3），冻结时先让零售试算，应收按优惠后的冻结，建门店订单时占用。
 *
 * <p>任何一步中断，轮询（{@code DiningTransactionRecoveryServiceImpl}）按结帐单接着做，不会建第二张门店订单。
 */
public class DiningPostpayCheckout {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(DiningPostpayCheckout.class);

    public static final String QUOTE_PREFIX = "CHECK:";
    /** 店员后付外带按批次结帐：没有预点单，{@code quote_ref} 与 {@code scope_key} 都是「前缀 + 批次号」 */
    public static final String BATCH_PREFIX = "BATCH:";
    /** 还在下单、受理中的批次：结帐前要等它落定，否则这桌的帐不全 */
    private static final Set<String> BATCH_PENDING =
            Set.of("PREPARED", "PLACING", "UNKNOWN", "BOUND", FnbReturn.CANCEL_PENDING);

    /**
     * 冻结快照：建门店订单要的全部内容，轮询据此补建。{@code foodLineNos} 与 {@code lines} 一一对应，记每行是哪道菜
     * （结帐后退这道菜要找得到订单上的行）；不是菜的行为空串，早先的快照没有这一栏。
     * {@code feeMinor} 是 {@code lines} 里服务费等费用的合计，不算菜钱；没有费用时不带，早先的快照也没有。
     * {@code portionNos} 也与 {@code lines} 一一对应，记每行是哪一份，没分过份的为空串；{@code gifts} 是赠掉、没收钱的份
     * （TDD-餐饮赠菜合并与按份拆 §3.3）。都没有时不带。
     */
    record Postpay(int schema, String kind, String checkNo, String actor, String currency, long dueMinor,
            List<String> seenBatchNos, List<Part> parts, List<IndustryStoreOrderPort.Line> lines,
            long discountMinor, @JsonInclude(JsonInclude.Include.NON_NULL) List<String> foodLineNos,
            @JsonInclude(JsonInclude.Include.NON_NULL) Promotion promotion,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long feeMinor,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> portionNos,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<Gift> gifts) {
        /** 整桌都赠掉了：没有钱要收，不建门店订单 */
        boolean free() {
            return lines.isEmpty();
        }

        /** 优惠前的合计：菜钱加费用 */
        long listedMinor() {
            return lines.stream().mapToLong(IndustryStoreOrderPort.Line::amountMinor).reduce(0, Math::addExact);
        }

        /** 再减一笔人工折扣：只减菜钱，服务费照收 */
        Postpay reduced(long off, String reason) {
            var all = new ArrayList<Discount>();
            if (promotion.discounts() != null) all.addAll(promotion.discounts());
            all.add(new Discount(Discount.MANUAL, null, reason, off));
            return new Postpay(schema, kind, checkNo, actor, currency, dueMinor - off, seenBatchNos, parts, lines,
                    Math.addExact(discountMinor, off), foodLineNos,
                    new Promotion(promotion.chosen(), promotion.activityNos(), List.copyOf(all)), feeMinor, portionNos,
                    gifts);
        }

        Postpay promoted(long due, Promotion chosen) {
            return new Postpay(schema, kind, checkNo, actor, currency, due, seenBatchNos, parts, lines, discountMinor,
                    foodLineNos, chosen, feeMinor, portionNos, gifts);
        }
    }

    /** 赠掉的一份：{@code amountMinor} 是免掉的钱，已扣退掉的 */
    public record Gift(String batchNo, String foodLineNo, String portionNo, int quantity, long amountMinor) { }

    /**
     * 冻结的会员、活动与券（TDD-行业结账用活动和券 §2.3）。自动带出的活动在这里已定成点名的几个：之后补建门店订单用的是
     * 同一组，不会因为又上了新活动而换一个价。没选就没有这一栏，早先的快照也没有。
     *
     * @param chosen      店员当时选的，含人工折扣
     * @param activityNos 真正用上的活动；没用上为空
     * @param discounts   各项减额；人工折扣那一笔已并进快照的 {@code discountMinor}
     * @param approverNo  店长当场授权打折时是哪位店长；操作人自己能打折时为空
     */
    record Promotion(DiningCheckoutBenefit chosen,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> activityNos,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<Discount> discounts,
            @JsonInclude(JsonInclude.Include.NON_NULL) String approverNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String grantNo) {
        Promotion(DiningCheckoutBenefit chosen, List<String> activityNos, List<Discount> discounts) {
            this(chosen, activityNos, discounts, null, null);
        }

        Promotion approved(ManagerGrantPort.Approval approval) {
            return new Promotion(chosen, activityNos, discounts, approval.approverNo(), approval.grantNo());
        }

        long manualMinor() {
            return discounts == null ? 0 : discounts.stream().filter(d -> Discount.MANUAL.equals(d.kind()))
                    .mapToLong(Discount::amountMinor).sum();
        }

        /** 建门店订单时带的：应收按冻结的核对。活动、券都没用上时为空，按原价建 */
        Benefit benefit(long due) {
            return activityNos == null && chosen.couponNo() == null ? null
                    : new Benefit(activityNos == null ? Benefit.NONE : Benefit.EXPLICIT, activityNos,
                            chosen.couponNo(), due);
        }
    }

    /** 按批次结的那一批；整桌结帐为空 */
    private static String batchOf(Postpay frozen) {
        return frozen.checkNo() != null ? null : frozen.seenBatchNos().getFirst();
    }

    /** 试算时还没有结帐单，用帐单号或批次号顶替单号 */
    private static String numberOf(Postpay frozen) {
        return frozen.checkNo() != null ? frozen.checkNo() : batchOf(frozen);
    }

    private static String refOf(Postpay frozen) {
        return frozen.checkNo() != null ? QUOTE_PREFIX + frozen.checkNo() : BATCH_PREFIX + batchOf(frozen);
    }

    /** 门店订单的一行，和它是哪道菜、哪一份；没分过份的 {@code portionNo} 是空串 */
    private record Dish(String foodLineNo, String portionNo, IndustryStoreOrderPort.Line line) {
        Dish(String foodLineNo, IndustryStoreOrderPort.Line line) {
            this(foodLineNo, "", line);
        }
    }

    /** 一批里的一道菜或一份。{@code mine} 归这桌；赠掉的不收钱 */
    private record Piece(Dish dish, boolean mine, boolean gifted) {
        long amountMinor() {
            return dish.line().amountMinor();
        }

        boolean charged() {
            return mine && !gifted;
        }

        Gift gift() {
            return new Gift(dish.line().sourceBatchNo(), dish.foodLineNo(), dish.portionNo(), dish.line().quantity(),
                    dish.line().amountMinor());
        }
    }

    /** 一个后付批次：核心根、核心子单、冻结时的应收 */
    public record Part(String batchNo, String rootNo, String subOrderNo, long dueMinor, long sourceVersion) { }

    private final OrderBatchMapper batches;
    private final OrderLineMapper lines;
    private final CoreOrderBindingMapper bindings;
    /** 预点单只经它读和改状态：结帐不锁预点单那一行，也不直接写它的表。 */
    private final CheckSettlementState checks;
    private final CheckMapper checkRows;
    private final SettlementMapper settlements;
    private final SettlementItemMapper items;
    private final Supplier<IndustryOrderPort> roots;
    private final Supplier<IndustryStoreOrderPort> storeOrders;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate write;
    /** 预点单所在库（行业库）的事务；关单与「预点单变了」一起提交，不和结账表同一个事务 */
    private TransactionTemplate checkWrite;
    private OutboxPublisher events;
    private UnbilledBatchReceivable unbilled;
    private ReturnMapper returns;
    private ReturnItemMapper returnItems;
    private PickupReceipts pickups;

    private ManualDiscounts manuals;
    private LinePortions portions;

    /** 装上后，分过份的菜按份算：各归各的桌，赠掉的不收。 */
    public DiningPostpayCheckout withPortions(LinePortions portions) {
        this.portions = portions;
        return this;
    }

    private LinePortions.Loaded portionsOf(String entity, Collection<FnbOrderBatch> rows) {
        return portions == null ? LinePortions.Loaded.NONE
                : portions.load(entity, rows.stream().map(FnbOrderBatch::getBatchNo).toList());
    }

    private static final Set<ErrorCode> FEES_UNUSABLE =
            Set.of(ErrorCode.FOOD_TABLE_FEE_INVALID, ErrorCode.PRICING_OWNER_UNSUPPORTED);
    private TableFees tableFees;

    /** 装上后，整桌结帐时算附加费；{@code null} = 没开这个功能 */
    public DiningPostpayCheckout withTableFees(TableFees tableFees) {
        this.tableFees = tableFees;
        return this;
    }

    /** 这桌该收的附加费，一项一行；没有菜号，不参加优惠，也不随退菜退 */
    private List<Dish> tableFees(String entity, String store, String checkNo, String currency, List<Dish> charged,
            List<Gift> gifts) {
        if (tableFees == null) return List.of();
        return tableFees.of(entity, store, checkNo, currency,
                        charged.stream().map(d -> d.line().amountMinor()).toList(),
                        gifts.stream().map(Gift::amountMinor).toList()).stream()
                .map(line -> new Dish("", line)).toList();
    }

    private static long sum(List<Dish> dishes) {
        return dishes.stream().mapToLong(d -> d.line().amountMinor()).reduce(0, Math::addExact);
    }

    /** 装上后，结帐时可以人工打折。 */
    public DiningPostpayCheckout withManualDiscounts(ManualDiscounts manuals) {
        this.manuals = manuals;
        return this;
    }

    /** 装上后，店员后付外带可以按批次结帐。 */
    public DiningPostpayCheckout withPickups(PickupReceipts pickups) {
        this.pickups = pickups;
        return this;
    }

    /** 币种 → 收得到的最小一笔（台币一元）；没装配时不限 */
    private ToLongFunction<String> cashStep = currency -> 1;

    public DiningPostpayCheckout withCashStep(ToLongFunction<String> cashStep) {
        this.cashStep = cashStep;
        return this;
    }

    /** 这么多钱实际收多少：向下取到步长，与零售的应收同一规矩（TDD-试算与报价统一 §3.1）。 */
    public long collectable(long dueMinor, String currency) {
        return currency == null ? dueMinor : CashStepPolicy.floor(dueMinor, cashStep.applyAsLong(currency));
    }

    /** 装上后，没有零售订单的后付堂食批次也能结帐（应收从批次行算，扣已核准的退菜）。不装时遇到这种批次就拒绝。 */
    public DiningPostpayCheckout withReturns(OrderComponentMapper components, ReturnMapper returns,
            ReturnItemMapper returnItems) {
        this.returns = returns;
        this.returnItems = returnItems;
        this.unbilled = new UnbilledBatchReceivable(lines, components, returns, returnItems, json);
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
        this.checkRows = checks;
        this.settlements = settlements;
        this.items = items;
        this.roots = roots;
        this.storeOrders = storeOrders;
        this.json = json;
        this.clock = clock;
        this.write = new TransactionTemplate(manager);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.checkWrite = write;
    }

    /** 结帐单是不是后付的：一桌的，或一批外带的（先付结帐单 quote_ref 是核心报价号） */
    public static boolean owns(FnbSettlement source) {
        return source.getQuoteRef() != null && (source.getQuoteRef().startsWith(QUOTE_PREFIX)
                || source.getQuoteRef().startsWith(BATCH_PREFIX));
    }

    public DiningSettlementVO checkout(String entity, String store, String actor, String checkNo, String key) {
        return checkout(entity, store, actor, checkNo, key, null, null);
    }

    /**
     * @param chosen  会员、活动、券、人工折扣；空 = 都不用
     * @param confirm 店员确认过的应收与店长授权单，可空；已经在收款的不核对也不核销，直接回那一张
     */
    public DiningSettlementVO checkout(String entity, String store, String actor, String checkNo, String key,
            DiningCheckoutBenefit chosen, DiningCheckoutConfirm confirm) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(checkNo);
        CartInputPolicy.replayKey(key);
        String requestKey = PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_KEY_V1", actor, key));
        // 没选优惠的摘要与从前一样，升级前后的重放认得出来
        String requestHash = PricingSnapshotHash.of(chosen == null
                ? List.of("FOOD_CHECKOUT_REQUEST_V1", entity, store, checkNo)
                : List.of("FOOD_CHECKOUT_REQUEST_V2", entity, store, checkNo, chosen));
        var replay = sql(() -> byKey(entity, store, requestKey));
        if (replay != null) {
            if (!requestHash.equals(replay.getRequestHash())) throw conflict();
            return complete(replay, false);
        }
        // 这桌已经在结帐（换了一台机器、App 重开后再按结帐）：回同一张接着收；那张门店订单刚取消、还没收尾的先收尾再重新结
        var current = resume(sql(() -> activeCheckout(entity, store, QUOTE_PREFIX + checkNo)), chosen);
        if (current != null) return current;
        return settling(entity, store, actor, checkNo,
                () -> complete(save(entity, store, actor, requestKey, requestHash,
                        agreed(entity, store, requestKey, confirm,
                                priced(entity, store, actor, checkNo, CheckSettlementState.SETTLING, chosen))), true));
    }

    /** 结帐前试算：和结帐同一段（{@link #priced}），只读，不锁桌、不占优惠、不落结帐单。这桌要还开着。 */
    public DiningCheckoutQuoteVO quote(String entity, String store, String actor, String checkNo,
            DiningCheckoutBenefit chosen) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(checkNo);
        return trial(priced(entity, store, actor, checkNo, CheckSettlementState.OPEN, chosen));
    }

    private static DiningCheckoutQuoteVO trial(Postpay priced) {
        long listed = priced.listedMinor();
        long fee = Objects.requireNonNullElse(priced.feeMinor(), 0L);
        var discounts = priced.promotion() == null ? null : priced.promotion().discounts();
        return new DiningCheckoutQuoteVO(priced.checkNo(), batchOf(priced), priced.currency(), listed - fee, fee,
                listed - priced.dueMinor(), priced.dueMinor(), discounts == null ? List.of() : discounts,
                giftMinor(priced.gifts()));
    }

    private static Long giftMinor(List<Gift> gifts) {
        return gifts == null ? null : gifts.stream().mapToLong(Gift::amountMinor).sum();
    }

    /** 这桌现在该收多少：各批应收，再减店员选的优惠。试算与结帐都只走这里。 */
    private Postpay priced(String entity, String store, String actor, String checkNo, String status,
            DiningCheckoutBenefit chosen) {
        return promoted(entity, store, freeze(entity, store, actor, checkNo, status), chosen);
    }

    /** 店员确认过的应收变了，就让他重新确认，不悄悄按新的收；对得上才核销店长授权单，不白白用掉 */
    private Postpay agreed(String entity, String store, String requestKey, DiningCheckoutConfirm confirm,
            Postpay priced) {
        if (confirm != null && confirm.expectedDueMinor() != null && confirm.expectedDueMinor() != priced.dueMinor())
            throw BizException.of(ErrorCode.PRICE_CHANGED);
        if (priced.promotion() == null || priced.promotion().chosen().manual() == null) return priced;
        var approval = manuals.approve(entity, store, confirm, requestKey);
        return approval == null ? priced
                : priced.promoted(priced.dueMinor(), priced.promotion().approved(approval));
    }

    /** 已经在收款的那张接着用；它刚付清、刚取消的先收尾，回空。 */
    private DiningSettlementVO resume(FnbSettlement active, DiningCheckoutBenefit chosen) {
        if (active == null) return null;
        var current = recover(active);
        if (!"COLLECTING".equals(current.status())) return null;
        // 正在收的那张是按当时选的优惠算的：要换就先取消它，不能当成换好了
        var promotion = postpay(active).promotion();
        if (chosen != null && (promotion == null || !chosen.equals(promotion.chosen()))) throw conflict();
        return current;
    }

    /**
     * 店员后付外带按批次结帐（TDD-餐饮店员代下外带先付后付 §2.1）：应收、优惠、建门店订单与整桌结帐同一段。
     * 没有预点单可占，落结帐单时锁批次行：同时只有一张，也和申请退菜、作废排队。
     *
     * @param version 店员看到的批次版本；已经在收款的不比，直接回那一张
     */
    public DiningSettlementVO checkoutBatch(String entity, String store, String actor, String batchNo, long version,
            String key, DiningCheckoutBenefit chosen, DiningCheckoutConfirm confirm) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(batchNo);
        CartInputPolicy.replayKey(key);
        if (pickups == null || returns == null) throw unsupported();
        String requestKey = PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_KEY_V1", actor, key));
        String requestHash = PricingSnapshotHash.of(chosen == null
                ? List.of("FOOD_BATCH_CHECKOUT_REQUEST_V1", entity, store, batchNo)
                : List.of("FOOD_BATCH_CHECKOUT_REQUEST_V1", entity, store, batchNo, chosen));
        var replay = sql(() -> byKey(entity, store, requestKey));
        if (replay != null) {
            if (!requestHash.equals(replay.getRequestHash())) throw conflict();
            return complete(replay, false);
        }
        var batch = sql(() -> pickups.takeaway(entity, store, batchNo));
        var current = resume(sql(() -> activeCheckout(entity, store, BATCH_PREFIX + batchNo)), chosen);
        if (current != null) return current;
        if (batch.getVersion() != version) throw conflict();
        String facts = sql(() -> settleable(batch));
        var frozen = agreed(entity, store, requestKey, confirm, pricedBatch(batch, actor, chosen));
        return complete(sql(() -> pickups.locked(batch, locked -> transaction(() -> {
            var existing = byKey(entity, store, requestKey);
            if (existing != null) {
                if (!requestHash.equals(existing.getRequestHash())) throw conflict();
                return existing;
            }
            if (!facts.equals(settleable(locked))) throw conflict();
            return insert(entity, store, actor, requestKey, requestHash, frozen);
        }))), true);
    }

    /** 后付外带结帐前试算：和按批次结帐同一段（{@link #pricedBatch}），只读，不锁批次、不占优惠、不落结帐单。 */
    public DiningCheckoutQuoteVO quoteBatch(String entity, String store, String actor, String batchNo, long version,
            DiningCheckoutBenefit chosen) {
        outside();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(actor);
        CartInputPolicy.key(batchNo);
        if (pickups == null || returns == null) throw unsupported();
        var batch = sql(() -> pickups.takeaway(entity, store, batchNo));
        if (batch.getVersion() != version) throw conflict();
        sql(() -> settleable(batch));
        return trial(pricedBatch(batch, actor, chosen));
    }

    /** 这批外带现在该收多少：批次应收，再减店员选的优惠。试算与结帐都只走这里；能不能结由调用方先核（{@link #settleable}）。 */
    private Postpay pricedBatch(FnbOrderBatch batch, String actor, DiningCheckoutBenefit chosen) {
        String entity = batch.getEntityNo(), store = batch.getStoreNo();
        var sum = receivables(entity, store, actor, null, List.of(new Root(batch, sql(() -> binding(batch)), null, null,
                List.of())), true);
        if (sum.parts().isEmpty() || sum.dishes().isEmpty() || sum.dueMinor() == 0) throw conflict();
        return promoted(entity, store, new Postpay(2, "POSTPAY", null, actor, sum.currency(), sum.dueMinor(),
                List.of(batch.getBatchNo()), sum.parts(), sum.dishes().stream().map(Dish::line).toList(),
                sum.discountMinor(), sum.dishes().stream().map(Dish::foodLineNo).toList(), null, sum.fee(), null, null),
                chosen);
    }

    /** 这批外带现在能不能结帐、能不能作废；能就回状态摘要，锁住批次后再比一次。只读餐饮自己的表。 */
    private String settleable(FnbOrderBatch batch) {
        if (pickups.writtenOff(batch) || checkoutOf(batch) != null) throw conflict();
        var all = returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getTenantNo, "MAIN")
                .eq(FnbReturn::getEntityNo, batch.getEntityNo())
                .eq(FnbReturn::getBatchNo, batch.getBatchNo()));
        if (all.stream().anyMatch(r -> FnbReturn.UNSETTLED.contains(r.getStatus())))
            throw BizException.of(ErrorCode.FOOD_RETURN_PENDING);
        var facts = new ArrayList<String>();
        facts.add("B:" + batch.getVersion());
        all.forEach(r -> facts.add("R:" + r.getReturnNo() + ":" + r.getStatus()));
        pickups.releases(batch.getEntityNo(), batch.getStoreNo(), List.of(batch.getBatchNo()))
                .forEach(r -> facts.add("P:" + r.operationNo()));
        return PricingSnapshotHash.of(facts.stream().sorted().toList());
    }

    /** 这批外带没取消的结帐单，没有为空 */
    private FnbSettlement checkoutOf(FnbOrderBatch batch) {
        return settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, batch.getEntityNo())
                .eq(FnbSettlement::getStoreNo, batch.getStoreNo())
                .eq(FnbSettlement::getQuoteRef, BATCH_PREFIX + batch.getBatchNo())
                .ne(FnbSettlement::getStatus, "CANCELLED")
                .orderByDesc(FnbSettlement::getId)
                .last("LIMIT 1"));
    }

    private FnbCoreOrderBinding binding(FnbOrderBatch batch) {
        var row = bindings.selectOne(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                .eq(FnbCoreOrderBinding::getEntityNo, batch.getEntityNo())
                .eq(FnbCoreOrderBinding::getBatchNo, batch.getBatchNo())
                .eq(FnbCoreOrderBinding::getStatus, "BOUND"));
        if (row == null) throw conflict();
        return row;
    }

    /**
     * 一批后付外带收款的现状。
     *
     * @param dueMinor     没收的钱；收清、作废后为 0，正在收款时是那张结帐单的应收（已扣优惠）
     * @param settlementNo 正在收款的结帐单
     * @param storeOrderNo 按批次结帐收钱的那张门店订单；没结过帐为空
     */
    public record PickupDue(boolean collected, boolean writtenOff, long dueMinor, String currency, boolean pickedUp,
            String orderNo, String subOrderNo, String settlementNo, String storeOrderNo) {
        /** 还有钱没收：不论餐取走没有、放行没有 */
        public boolean unpaid() {
            return dueMinor > 0;
        }
    }

    /** 要读零售的应收，只能在事务外调。只读，不替正在收款的收尾。 */
    public PickupDue pickupDue(FnbOrderBatch batch, String actor) {
        return pickupDue(batch, pickupOrder(batch, actor));
    }

    /** 这批外带的零售订单。 */
    public IndustryOrderPort.Result pickupOrder(FnbOrderBatch batch, String actor) {
        outside();
        var binding = sql(() -> binding(batch));
        return roots().getForStore(new Scope("MAIN", batch.getEntityNo(), batch.getStoreNo()), actor,
                binding.getPaymentRootNo());
    }

    /** @param actual 这批的零售订单，刚读到的 */
    public PickupDue pickupDue(FnbOrderBatch batch, IndustryOrderPort.Result actual) {
        if (actual == null) throw conflict();
        return pickupDues(batch.getEntityNo(), batch.getStoreNo(), List.of(batch),
                Map.of(batch.getBatchNo(), actual)).get(batch.getBatchNo());
    }

    /**
     * 几批后付外带收款的现状，「没收」只在这里判断：待收清单、交餐、日结都用它。只读餐饮自己的表，批量查，不调零售。
     *
     * @param rows   只算其中的后付外带（{@link PickupReceipts#matches}），别的不在结果里
     * @param orders 批次号 → 刚读到的零售订单；缺了就拒绝，不能当成没有欠款
     */
    public Map<String, PickupDue> pickupDues(String entity, String store, Collection<FnbOrderBatch> rows,
            Map<String, IndustryOrderPort.Result> orders) {
        var mine = rows.stream().filter(PickupReceipts::matches).toList();
        if (mine.isEmpty()) return Map.of();
        if (pickups == null) throw unsupported();
        var numbers = mine.stream().map(FnbOrderBatch::getBatchNo).toList();
        var bills = sql(() -> settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .in(FnbSettlement::getQuoteRef, numbers.stream().map(BATCH_PREFIX::concat).toList())
                .ne(FnbSettlement::getStatus, "CANCELLED"))).stream()
                .collect(Collectors.toMap(FnbSettlement::getQuoteRef, Function.identity()));
        var writtenOff = sql(() -> pickups.writtenOff(entity, store, numbers));
        var out = new HashMap<String, PickupDue>();
        for (String number : numbers) {
            var actual = orders.get(number);
            if (actual == null) throw conflict();
            var bill = bills.get(BATCH_PREFIX + number);
            boolean collected = bill != null && "SETTLED".equals(bill.getStatus()) || "PAID".equals(actual.status());
            long due = collected || writtenOff.contains(number) || "CANCELLED".equals(actual.status()) ? 0
                    : bill != null ? bill.getDueAmount() : collectable(receivable(actual), actual.currency());
            out.put(number, new PickupDue(collected, writtenOff.contains(number), due, actual.currency(),
                    "COMPLETED".equals(actual.fulfillmentStatus()), actual.orderNo(), actual.subOrderNo(),
                    bill == null || collected ? null : bill.getSettlementNo(),
                    bill == null ? null : bill.getCoreCashierRef()));
        }
        return out;
    }

    /** 交餐、作废前先把正在收款的收尾：钱可能刚付清，通知还没到。 */
    public void reconcilePickup(FnbOrderBatch batch) {
        var active = sql(() -> activeCheckout(batch.getEntityNo(), batch.getStoreNo(),
                BATCH_PREFIX + batch.getBatchNo()));
        if (active != null) recover(active);
    }

    /**
     * 作废一批没收到钱的外带，写操作记录。
     *
     * @return 没收的金额；同一请求重送回第一次的结果
     */
    public PickupReceipts.Entry writeOff(FnbOrderBatch batch, long version, PickupReceipts.Request request) {
        outside();
        var prior = sql(() -> pickups.replay(batch, PickupReceipts.CANCEL, request));
        if (prior != null) return prior;
        reconcilePickup(batch);
        if (batch.getVersion() != version) throw conflict();
        return unpaidRecord(batch, PickupReceipts.CANCEL, request);
    }

    /**
     * 没收款先交餐，交餐前写操作记录。正在收款的先取消那次结帐。
     *
     * @return 新写的记录；同一请求已经记过回空
     */
    public PickupReceipts.Entry release(FnbOrderBatch batch, PickupReceipts.Request request) {
        outside();
        if (sql(() -> pickups.replay(batch, PickupReceipts.RELEASE, request)) != null) return null;
        return unpaidRecord(batch, PickupReceipts.RELEASE, request);
    }

    /** 零售没让交餐，撤掉刚写的放行记录 */
    public void withdrawRelease(FnbOrderBatch batch, PickupReceipts.Entry entry) {
        sql(() -> pickups.locked(batch, locked -> {
            pickups.withdraw(entry);
            return entry;
        }));
    }

    /** 和收款、退菜排队：锁住批次行再核对一次，收款、作废、放行、退菜有哪一样变了就拒绝 */
    private PickupReceipts.Entry unpaidRecord(FnbOrderBatch batch, String action, PickupReceipts.Request request) {
        String facts = sql(() -> settleable(batch));
        var due = pickupDue(batch, request.actor());
        if (!due.unpaid()) throw conflict();
        return sql(() -> pickups.locked(batch, locked -> {
            var same = pickups.replay(locked, action, request);
            if (same != null) return same;
            if (!facts.equals(settleable(locked))) throw conflict();
            return pickups.record(locked, action, request, due.dueMinor(), due.currency());
        }));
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
        var active = sql(() -> activeCheckout(entity, store, QUOTE_PREFIX + checkNo));
        if (active != null) {
            var current = recover(active);
            if ("COLLECTING".equals(current.status())) {
                return current.dueMinor() == paidMinor && currency.equals(current.currency())
                        && storeOrders().get(entity, store, current.storeOrderNo()).paidMinor() == 0
                        ? Optional.of(current) : Optional.empty();
            }
        }
        return settling(entity, store, actor, checkNo, () -> {
            var frozen = priced(entity, store, actor, checkNo, CheckSettlementState.SETTLING, null);
            if (frozen.dueMinor() != paidMinor || !currency.equals(frozen.currency())) {
                // 对不上就不结：把预点单退回开着，这桌照常营业
                sql(() -> checks.reopen(entity, store, checkNo, actor));
                return Optional.empty();
            }
            var bill = complete(save(entity, store, actor,
                    PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_KEY_V1", actor, key)),
                    PricingSnapshotHash.of(List.of("FOOD_CHECKOUT_REQUEST_V1", entity, store, checkNo)), frozen), true);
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
            return insert(entity, store, actor, requestKey, requestHash, frozen);
        });
    }

    private FnbSettlement insert(String entity, String store, String actor, String requestKey, String requestHash,
            Postpay frozen) {
        var settlement = new FnbSettlement();
        stamp(settlement, actor);
        settlement.setSettlementNo(BizKey.next("FSET"));
        settlement.setEntityNo(entity);
        settlement.setStoreNo(store);
        settlement.setCurrency(frozen.currency());
        settlement.setDueAmount(frozen.dueMinor());
        settlement.setStatus("FROZEN");
        settlement.setScopeHash(PricingSnapshotHash.of(frozen));
        settlement.setQuoteRef(refOf(frozen));
        // 后付结帐不过期（门店订单自己管收款期限）；列为必填，记一天后，不据此做任何事
        settlement.setExpiresAt(now().plusDays(1));
        settlement.setRequestKey(requestKey);
        settlement.setRequestHash(requestHash);
        settlement.setRequestSnapshot(json.writeValueAsString(frozen));
        settlements.insert(settlement);
        return settlement;
    }

    public DiningSettlementVO get(FnbSettlement source) {
        return view(source, postpay(source));
    }

    /** 轮询、已付事件、已取消事件共用：补建门店订单，再按门店订单的状态收尾 */
    public DiningSettlementVO recover(FnbSettlement source) {
        outside();
        DiningSettlementVO current;
        try {
            current = complete(source, false);
        } catch (BizException refused) {
            // 被明确拒绝：结帐单已取消、桌台已退回，收尾完了；其余失败留给下一轮
            var latest = sql(() -> settlements.selectById(source.getId()));
            if (!"CANCELLED".equals(latest.getStatus())) throw refused;
            return view(latest, postpay(latest));
        }
        if (!"COLLECTING".equals(current.status()) && !"SETTLED".equals(current.status())) return current;
        var frozen = postpay(source);
        if (frozen.free()) {
            close(source, frozen);
            return current;
        }
        var order = storeOrders().get(source.getEntityNo(), source.getStoreNo(), current.storeOrderNo());
        boolean paid = "PAID".equals(order.status()) && order.paidMinor() >= order.totalMinor();
        boolean cancelled = "CANCELLED".equals(order.status());
        if (!paid && !cancelled) return current;
        var done = transaction(() -> {
            var locked = lock(source);
            if ("COLLECTING".equals(locked.getStatus())) {
                locked.setStatus(paid ? "SETTLED" : "CANCELLED");
                update(locked);
                settlementChanged(locked, frozen, locked.getStatus());
            }
            return locked;
        });
        // 结帐单落定之后才动预点单，各是各的事务（开发方案 §3.3）。中断了：付清的由轮询重跑这里再关；
        // 取消的由结帐中超时补做退回。
        String actor = Objects.requireNonNullElse(frozen.actor(), "SYSTEM");
        if (paid && "SETTLED".equals(done.getStatus())) close(done, frozen);
        else if ("CANCELLED".equals(done.getStatus()) && frozen.checkNo() != null)
            sql(() -> checks.reopen(done.getEntityNo(), done.getStoreNo(), frozen.checkNo(), actor));
        return view(done, frozen);
    }

    /** 退菜不再影响应收的状态：批准的已从应收里扣掉，其余没有退成。 */
    private static final Set<String> RETURN_DONE = Set.of("APPROVED", "REJECTED", "CANCELLED", "CLOSED");

    /**
     * 这张帐单还有多少钱没收。
     *
     * @param facts       读的时候各批次、退菜的状态摘要；锁住帐单后用 {@link #facts} 再比一次，变了就要重来
     * @param feesUnknown 整桌附加费的设置有误、算不出来，{@code owedMinor} 只有菜钱
     */
    public record Outstanding(String facts, long owedMinor, String currency, boolean feesUnknown) { }

    /**
     * 还有多少钱没收（TDD-餐饮关台放台作废与改人数 §2），口径与结帐冻结一致：只算现在归这张帐单的菜，移走的不算
     * （TDD-餐饮拆菜移批后的结帐）。要读零售的应收，只能在事务外调。
     * 说不清的一律拒绝：有批次没落定、有先付批次、已经收过钱、有没取消的结帐单；退菜没批完单独报。
     */
    public Outstanding outstanding(String entity, String store, String actor, String checkNo) {
        outside();
        return owed(entity, store, actor, checkNo, sql(() -> bills(entity, store, List.of(checkNo))), true);
    }

    /** 只看菜钱，不算整桌附加费；其余同 {@link #outstanding}。并桌用：附加费并完再按新的一桌算。 */
    public Outstanding outstandingDishes(String entity, String store, String actor, String checkNo) {
        outside();
        return owed(entity, store, actor, checkNo, sql(() -> bills(entity, store, List.of(checkNo))), false);
    }

    /**
     * 几张没结的帐单各欠多少，给列表看：没在结帐的和 {@link #outstanding} 同一段；正在收款的是那张门店订单还没收的
     * （优惠已经算好）。餐饮自己的表一次查好；有零售订单的批次零售没有批量读，仍逐批问。
     *
     * @return 说不清的不在里面，不能当成不欠
     */
    public Map<String, Outstanding> outstandings(String entity, String store, String actor,
            Collection<String> checkNos) {
        outside();
        if (checkNos.isEmpty()) return Map.of();
        var loaded = sql(() -> bills(entity, store, checkNos));
        var collecting = sql(() -> settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .in(FnbSettlement::getQuoteRef, checkNos.stream().map(QUOTE_PREFIX::concat).toList())
                .in(FnbSettlement::getStatus, "FROZEN", "COLLECTING"))).stream()
                .collect(Collectors.toMap(FnbSettlement::getQuoteRef, Function.identity(), (x, y) -> x));
        var out = new HashMap<String, Outstanding>();
        for (String checkNo : checkNos) {
            try {
                var bill = collecting.get(QUOTE_PREFIX + checkNo);
                var owed = bill == null ? owed(entity, store, actor, checkNo, loaded, true)
                        : new Outstanding(loaded.sources().get(checkNo).facts(), uncollected(bill),
                                postpay(bill).currency(), false);
                if (!owed.feesUnknown()) out.put(checkNo, owed);
            } catch (BizException unclear) {
                // 退菜没批完、批次没落定之类：说不出欠多少，不放进结果
            } catch (RuntimeException down) {
                // 零售问不到，后面几张也一样，不逐张等超时
                LOG.warn("[food] 帐单欠款读不到：{}", checkNo, down);
                break;
            }
        }
        return out;
    }

    /** 这张结帐单还没收到的钱。 */
    private long uncollected(FnbSettlement bill) {
        if (bill.getCoreCashierRef() == null) return bill.getDueAmount();
        var order = storeOrders().get(bill.getEntityNo(), bill.getStoreNo(), bill.getCoreCashierRef());
        return Math.max(0, order.totalMinor() - order.paidMinor() + order.refundedMinor());
    }

    private Outstanding owed(String entity, String store, String actor, String checkNo, Bills loaded,
            boolean withFees) {
        var source = loaded.sources().get(checkNo);
        if (source.returnsPending()) throw BizException.of(ErrorCode.FOOD_RETURN_PENDING);
        if (loaded.settled().contains(checkNo)) throw conflict();
        var live = live(source);
        if (live.stream().anyMatch(b -> !"ACCEPTED".equals(b.getStatus()) || !"POSTPAY".equals(b.getPayMode())))
            throw conflict();
        long owed = 0;
        String currency = null;
        var charged = new ArrayList<Dish>();
        var gifts = new ArrayList<Gift>();
        for (var root : bound(live, source.owned(), loaded.dishes(), loaded.bindings(), checkNo, loaded.portions())) {
            long amount;
            String unit;
            if (root.binding() == null) {
                if (loaded.unbilled() == null) throw conflict();
                var own = loaded.unbilled().read(root.batch());
                if (root.whole() && own.returnsPending()) throw BizException.of(ErrorCode.FOOD_RETURN_PENDING);
                var mine = mine(root, own);
                amount = sum(mine.lines());
                charged.addAll(mine.lines());
                gifts.addAll(mine.gifts());
                unit = own.currency();
            } else {
                var actual = roots().getForStore(new Scope("MAIN", entity, store), actor,
                        root.binding().getPaymentRootNo());
                if (actual == null
                        || !root.binding().getPaymentRootNo().equals(actual.orderNo())
                        || !root.binding().getStoreOrderNo().equals(actual.subOrderNo())) throw conflict();
                if ("CANCELLED".equals(actual.status())) continue;
                var share = share(root, actual);
                amount = share.dueMinor();
                unit = actual.currency();
                // 单独付清过：收过钱的帐单不能当没发生
                if ("PAID".equals(actual.status()) && amount > 0) throw conflict();
                charged.addAll(share.dishes());
                gifts.addAll(share.gifts());
            }
            if (unit == null ? amount != 0 : currency != null && !currency.equals(unit)) throw conflict();
            if (unit != null) currency = unit;
            owed = Math.addExact(owed, amount);
        }
        boolean unknown = false;
        try {
            if (withFees) owed = Math.addExact(owed, sum(tableFees(entity, store, checkNo, currency, charged, gifts)));
        } catch (BizException misconfigured) {
            // 规则没了、对不上、零售没接上：重试没有用。一时连不上的照样报错，让人重来
            if (!FEES_UNUSABLE.contains(misconfigured.errorCode())) throw misconfigured;
            LOG.warn("[food] 整桌附加费算不出来，欠款只算菜钱：{}", checkNo, misconfigured);
            unknown = true;
        }
        return new Outstanding(source.facts(), collectable(owed, currency), currency, unknown);
    }

    private static List<FnbOrderBatch> live(Source source) {
        return source.batches().stream()
                .filter(b -> !Set.of("CANCELLED", "FAILED").contains(String.valueOf(b.getStatus()))).toList();
    }

    /** 现在的批次、退菜状态摘要；只读餐饮自己的表，可以在锁住帐单的事务里调。 */
    public String facts(String entity, String store, String checkNo) {
        return sql(() -> sources(entity, store, List.of(checkNo))).get(checkNo).facts();
    }

    /**
     * 算几张帐单欠多少要用的行。
     *
     * @param settled  有没取消的结帐单（进行中的、已经付清的）的帐单
     * @param dishes   这些批次的所有菜，包括归别桌的
     * @param bindings 这些批次与零售订单的对应，不论状态
     */
    private record Bills(Map<String, Source> sources, Set<String> settled, List<FnbOrderLine> dishes,
            List<FnbCoreOrderBinding> bindings, UnbilledBatchReceivable.Loaded unbilled,
            LinePortions.Loaded portions) { }

    private Bills bills(String entity, String store, Collection<String> checkNos) {
        var sources = sources(entity, store, checkNos);
        var live = sources.values().stream().flatMap(s -> live(s).stream())
                .collect(Collectors.toMap(FnbOrderBatch::getBatchNo, Function.identity(), (x, y) -> x)).values();
        var bound = live.isEmpty() ? List.<FnbCoreOrderBinding>of() : bindings(entity, live);
        var known = bound.stream().map(FnbCoreOrderBinding::getBatchNo).collect(Collectors.toSet());
        return new Bills(sources, settled(entity, checkNos), live.isEmpty() ? List.of() : dishes(entity, live), bound,
                unbilled == null ? null
                        : unbilled.load(live.stream().filter(b -> !known.contains(b.getBatchNo())).toList()),
                portionsOf(entity, live));
    }

    /**
     * @param owned          每批里归这张帐单的菜
     * @param returnsPending 归这张帐单的菜有退菜还没定案
     */
    private record Source(List<FnbOrderBatch> batches, List<FnbReturn> returns, Map<String, Set<String>> owned,
            boolean returnsPending, List<LinePortions.Portion> portions) {
        String facts() {
            var all = new ArrayList<String>();
            batches.forEach(b -> all.add("B:" + b.getBatchNo() + ":" + b.getStatus()));
            owned.forEach((batch, dishes) -> dishes.forEach(line -> all.add("L:" + batch + ":" + line)));
            returns.forEach(r -> all.add("R:" + r.getReturnNo() + ":" + r.getStatus()));
            portions.forEach(p -> all.add("P:" + p.portionNo() + ":" + p.checkNo() + ":" + p.giftNo()));
            return PricingSnapshotHash.of(all.stream().sorted().toList());
        }
    }

    private Map<String, Source> sources(String entity, String store, Collection<String> checkNos) {
        if (returns == null) throw conflict();
        var owned = new HashMap<String, Map<String, Set<String>>>();
        for (var row : checkRows.ownedByChecks(entity, store, checkNos)) {
            var dishes = owned.computeIfAbsent(row.checkNo(), ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(row.batchNo(), ignored -> new LinkedHashSet<>());
            if (row.foodLineNo() != null) dishes.add(row.foodLineNo());
        }
        var numbers = owned.values().stream().flatMap(m -> m.keySet().stream()).distinct().toList();
        var found = numbers.isEmpty() ? List.<FnbOrderBatch>of()
                : batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                        .eq(FnbOrderBatch::getTenantNo, "MAIN")
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .in(FnbOrderBatch::getBatchNo, numbers));
        var heads = numbers.isEmpty() ? List.<FnbReturn>of()
                : returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                        .eq(FnbReturn::getTenantNo, "MAIN")
                        .eq(FnbReturn::getEntityNo, entity)
                        .in(FnbReturn::getBatchNo, numbers));
        var open = heads.stream().filter(r -> !RETURN_DONE.contains(String.valueOf(r.getStatus()))).toList();
        var asked = open.isEmpty() ? Map.<String, List<FnbReturnItem>>of()
                : returnItems.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                        .eq(FnbReturnItem::getEntityNo, entity)
                        .in(FnbReturnItem::getReturnNo, open.stream().map(FnbReturn::getReturnNo).toList())).stream()
                        .collect(Collectors.groupingBy(FnbReturnItem::getReturnNo));
        var split = portionsOf(entity, found);
        var result = new HashMap<String, Source>();
        for (String checkNo : checkNos) {
            var mine = owned.getOrDefault(checkNo, Map.of());
            result.put(checkNo, new Source(
                    found.stream().filter(b -> mine.containsKey(b.getBatchNo())).toList(),
                    heads.stream().filter(r -> mine.containsKey(r.getBatchNo())).toList(), mine,
                    open.stream().filter(r -> mine.containsKey(r.getBatchNo()))
                            .anyMatch(r -> touches(r, mine, asked.getOrDefault(r.getReturnNo(), List.of()), checkNo,
                                    split)),
                    split.all().stream().filter(p -> mine.containsKey(p.batchNo())).toList()));
        }
        return result;
    }

    /** 这张帐单现在有哪些批次、每批里的哪些菜；批次还没有菜时是空集合。 */
    private Map<String, Set<String>> owned(String entity, String store, String checkNo) {
        var result = new LinkedHashMap<String, Set<String>>();
        for (var row : checkRows.owned(entity, store, checkNo)) {
            var dishes = result.computeIfAbsent(row.batchNo(), ignored -> new LinkedHashSet<>());
            if (row.foodLineNo() != null) dishes.add(row.foodLineNo());
        }
        return result;
    }

    private boolean touches(FnbReturn row, Map<String, Set<String>> owned, String checkNo,
            LinePortions.Loaded split) {
        return touches(row, owned, returnItems.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                .eq(FnbReturnItem::getReturnNo, row.getReturnNo())), checkNo, split);
    }

    /** 这张退菜单退的是不是归这张帐单的菜；分过份的看退的是不是这桌的份；没有明细的说不清，算是。 */
    private boolean touches(FnbReturn row, Map<String, Set<String>> owned, List<FnbReturnItem> items, String checkNo,
            LinePortions.Loaded split) {
        if (items.isEmpty()) return true;
        var mine = owned.getOrDefault(row.getBatchNo(), Set.of());
        var rows = split.batch(row.getBatchNo());
        if (rows.isEmpty()) return items.stream().anyMatch(i -> mine.contains(i.getFoodLineNo()));
        var asked = portions.returned(row).stream().map(PortionReturn::portionNo).toList();
        return items.stream().anyMatch(i -> split.dish(i.getFoodLineNo()).isEmpty() && mine.contains(i.getFoodLineNo()))
                || rows.stream().anyMatch(p -> asked.contains(p.portionNo()) && p.checkNo().equals(checkNo));
    }

    /** 这几张帐单里有没取消的结帐单（进行中的、已经付清的）的。 */
    private Set<String> settled(String entity, Collection<String> checkNos) {
        var numbers = items.selectList(Wrappers.<FnbSettlementItem>lambdaQuery()
                .eq(FnbSettlementItem::getTenantNo, "MAIN")
                .eq(FnbSettlementItem::getEntityNo, entity)
                .in(FnbSettlementItem::getCheckNo, checkNos)).stream()
                .collect(Collectors.groupingBy(FnbSettlementItem::getSettlementNo,
                        Collectors.mapping(FnbSettlementItem::getCheckNo, Collectors.toSet())));
        var quotes = checkNos.stream().collect(Collectors.toMap(QUOTE_PREFIX::concat, Function.identity(), (x, y) -> x));
        var result = new HashSet<String>();
        for (var row : settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .ne(FnbSettlement::getStatus, "CANCELLED")
                .and(w -> w.in(FnbSettlement::getQuoteRef, quotes.keySet())
                        .or(!numbers.isEmpty(), o -> o.in(FnbSettlement::getSettlementNo, numbers.keySet()))))) {
            if (quotes.containsKey(row.getQuoteRef())) result.add(quotes.get(row.getQuoteRef()));
            result.addAll(numbers.getOrDefault(row.getSettlementNo(), Set.of()));
        }
        return result;
    }

    /** 零售订单的应收：退过菜取退后的。 */
    private static long receivable(IndustryOrderPort.Result actual) {
        long amount = actual.effectiveReceivableMinor() != null
                ? actual.effectiveReceivableMinor() : Objects.requireNonNullElse(actual.payAmountMinor(), -1L);
        if (amount < 0) throw conflict();
        return amount;
    }

    /** 冻结：这桌已受理的后付批次（各自的核心应收、已扣退菜）→ 一张门店订单的行 */
    private Postpay freeze(String entity, String store, String actor, String checkNo, String status) {
        var accepted = sql(() -> {
            var check = checks.find(entity, store, checkNo);
            if (check == null) throw missing();
            // 结帐时调用方已把预点单置为结帐中（见 settling）；试算时它还开着
            if (!status.equals(check.getStatus())) throw conflict();
            if (pendingBatches(entity, checkNo) != 0) throw conflict();
            var roots = accepted(entity, store, checkNo);
            // 预点单已经是结帐中，不会再有新的退菜申请进来，这里查一次就够
            if (returns != null && !roots.isEmpty()) {
                var owned = owned(entity, store, checkNo);
                var split = portionsOf(entity, roots.stream().map(Root::batch).toList());
                if (returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                        .eq(FnbReturn::getTenantNo, "MAIN")
                        .eq(FnbReturn::getEntityNo, entity)
                        .in(FnbReturn::getBatchNo, batchNos(roots))
                        .in(FnbReturn::getStatus, FnbReturn.UNSETTLED)).stream().anyMatch(r -> touches(r, owned, checkNo,
                        split)))
                    throw BizException.of(ErrorCode.FOOD_RETURN_PENDING);
            }
            return roots;
        });
        var sum = receivables(entity, store, actor, checkNo, accepted, true);
        var gifts = sum.gifts().isEmpty() ? null : sum.gifts();
        // 整桌全赠（或剩下的收不到一元）：没有门店订单可建，结帐单直接付清
        if (gifts != null && sum.dueMinor() == 0)
            return new Postpay(2, "POSTPAY", checkNo, actor, sum.currency(), 0, batchNos(accepted), List.of(),
                    List.of(), 0, List.of(), null, null, null, gifts);
        if (sum.parts().isEmpty() || sum.dishes().isEmpty()) throw conflict();
        var split = sum.dishes().stream().map(Dish::portionNo).toList();
        return new Postpay(2, "POSTPAY", checkNo, actor, sum.currency(), sum.dueMinor(), batchNos(accepted),
                sum.parts(), sum.dishes().stream().map(Dish::line).toList(), sum.discountMinor(),
                sum.dishes().stream().map(Dish::foodLineNo).toList(), null, sum.fee(),
                split.stream().allMatch(String::isEmpty) ? null : split, gifts);
    }

    /**
     * 几批的应收合计与逐行金额。
     *
     * @param feeMinor     已列成行的费用（在 {@code dishes} 里，菜品行号为空）：整桌附加费，和早先批次自带的
     * @param gifts        归这桌、赠掉不收的份
     * @param feesUnknown  整桌附加费这时算不出来，没算进来；只有看帐单时会有
     */
    private record Receivables(String currency, long dueMinor, long discountMinor, long feeMinor, List<Part> parts,
            List<Dish> dishes, List<Gift> gifts, boolean feesUnknown) {
        /** 存进快照的费用；没有就不带，没费用的快照与从前一样 */
        Long fee() {
            return feeMinor == 0 ? null : feeMinor;
        }
    }

    /**
     * 店员结帐与顾客看的整桌帐单（{@link #bill}）共用的一段计算。要问零售，只能在事务外调。
     *
     * @param checkNo  整桌结帐的预点单，附加费按它收；按批次结的外带为空，不收
     * @param settling 结帐用：没有零售订单的批次还有退菜没定案就拒绝、附加费算不出来也拒绝；看帐单时先按没退的、
     *                 没有附加费的算
     */
    private Receivables receivables(String entity, String store, String actor, String checkNo, List<Root> accepted,
            boolean settling) {
        var owner = accepted.stream().allMatch(root -> root.binding() == null) ? null : roots();
        var scope = new Scope("MAIN", entity, store);
        String currency = null;
        long due = 0, discount = 0, fee = 0;
        var parts = new ArrayList<Part>();
        var out = new ArrayList<Dish>();
        var charged = new ArrayList<Dish>();
        var gifts = new ArrayList<Gift>();
        for (var root : accepted) {
            if (root.binding() == null) {
                var own = unbilledLines(root, settling);
                if (currency != null && !currency.equals(own.currency())) throw conflict();
                currency = own.currency();
                gifts.addAll(own.gifts());
                long receivable = own.lines().stream().mapToLong(d -> d.line().amountMinor()).sum();
                if (receivable == 0) continue;
                parts.add(new Part(root.batch().getBatchNo(), null, null, receivable,
                        root.batch().getCartVersion()));
                due = Math.addExact(due, receivable);
                out.addAll(own.lines());
                charged.addAll(own.lines());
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
            var share = share(root, actual);
            gifts.addAll(share.gifts());
            // 归这桌的都赠掉了：没有要收的
            if (!share.gifts().isEmpty() && share.dueMinor() == 0 && share.dishes().isEmpty()) continue;
            parts.add(new Part(root.batch().getBatchNo(), actual.orderNo(), actual.subOrderNo(), share.dueMinor(),
                    actual.sourceVersion()));
            due = Math.addExact(due, share.dueMinor());
            out.addAll(share.dishes());
            charged.addAll(share.dishes());
            // 行合计与应收的差：多出的是批次级费用（服务费等），少的是批次级优惠，统一记整单优惠
            if (share.diffMinor() > 0) {
                out.add(new Dish("", new IndustryStoreOrderPort.Line(root.batch().getBatchNo(), null, "其他费用", 1,
                        share.diffMinor())));
                fee = Math.addExact(fee, share.diffMinor());
            } else discount = Math.addExact(discount, -share.diffMinor());
        }
        boolean unknown = false;
        try {
            var fees = checkNo == null ? List.<Dish>of()
                    : tableFees(entity, store, checkNo, currency, charged, gifts);
            out.addAll(fees);
            due = Math.addExact(due, sum(fees));
            fee = Math.addExact(fee, sum(fees));
        } catch (RuntimeException unavailable) {
            if (settling) throw unavailable;
            LOG.warn("[food] 整桌附加费算不出来：{}", checkNo, unavailable);
            unknown = true;
        }
        // 台币收不了角分：零头当整单优惠减掉；各批的应收（parts）不动
        long payable = collectable(due, currency);
        return new Receivables(currency, payable, Math.addExact(discount, due - payable), fee, parts, out, gifts,
                unknown);
    }

    /**
     * 顾客看的整桌帐单（TDD-餐饮整桌帐单）：和结帐同一段计算，只读，不锁桌、不建结帐单、不占优惠。会话由调用方核过。
     *
     * @param titles 商品号 → 现在的菜名；查不到的不放
     */
    public TableBillVO bill(String entity, String store, String checkNo,
            Function<List<String>, Map<String, String>> titles) {
        outside();
        var check = sql(() -> checks.find(entity, store, checkNo));
        if (check == null || !CheckSettlementState.live(check.getStatus())) throw missing();
        var accepted = sql(() -> accepted(entity, store, checkNo));
        long pending = sql(() -> pendingBatches(entity, checkNo));
        var sum = receivables(entity, store, "SYSTEM", checkNo, accepted, false);
        // 单独付清、取消的批次不在结帐里，这里也不列
        var counted = Stream.concat(sum.parts().stream().map(Part::batchNo), sum.gifts().stream().map(Gift::batchNo))
                .distinct().toList();
        var shown = accepted.stream().map(Root::batch).filter(b -> counted.contains(b.getBatchNo())).toList();
        var mine = accepted.stream().collect(Collectors.toMap(root -> root.batch().getBatchNo(), root -> root));
        var rows = shown.isEmpty() ? List.<FnbOrderLine>of() : sql(() -> lines.selectList(
                Wrappers.<FnbOrderLine>lambdaQuery()
                        .eq(FnbOrderLine::getTenantNo, "MAIN")
                        .eq(FnbOrderLine::getEntityNo, entity)
                        .in(FnbOrderLine::getBatchNo, counted)
                        .orderByAsc(FnbOrderLine::getId))).stream()
                .filter(l -> mine.get(l.getBatchNo()).owns(l.getFoodLineNo())).toList();
        var names = titles.apply(rows.stream().map(FnbOrderLine::getGoodsNo).filter(Objects::nonNull).distinct()
                .toList());
        var amounts = new HashMap<String, Long>();
        for (var dish : sum.dishes())
            if (!dish.foodLineNo().isEmpty())
                amounts.merge(dish.foodLineNo(), dish.line().amountMinor(), Math::addExact);
        var out = new ArrayList<TableBillVO.BatchVO>();
        for (var batch : shown) {
            var returned = unbilled == null ? Map.<String, BigDecimal>of() : sql(() -> unbilled.returnedLines(batch));
            out.add(new TableBillVO.BatchVO(batch.getBatchNo(),
                    batch.getCreatedAt() == null ? null : batch.getCreatedAt().toInstant(ZoneOffset.UTC),
                    rows.stream().filter(l -> batch.getBatchNo().equals(l.getBatchNo()))
                            .map(l -> {
                                var own = mine.get(batch.getBatchNo()).counts(l,
                                        returned.getOrDefault(l.getFoodLineNo(), BigDecimal.ZERO));
                                return new TableBillVO.LineVO(l.getFoodLineNo(),
                                        l.getGoodsNo() == null ? null : names.get(l.getGoodsNo()),
                                        OrderLineDisplay.read(json, l.getDisplaySnapshot()).options(), own.qty(),
                                        own.returned(), amounts.getOrDefault(l.getFoodLineNo(), 0L), own.gifted());
                            })
                            .toList()));
        }
        long listed = Math.addExact(sum.dueMinor(), sum.discountMinor());
        // 开始收款后以那张门店订单为准：活动和券都已算好；没开始前要到结帐才选，只能算预估
        var settlement = CheckSettlementState.SETTLING.equals(check.getStatus())
                ? sql(() -> collecting(entity, store, checkNo)) : null;
        long payable = sum.dueMinor(), paid = 0, fee = sum.feeMinor();
        boolean unknown = sum.feesUnknown();
        if (settlement != null && settlement.getCoreCashierRef() != null) {
            var order = storeOrders().get(entity, store, settlement.getCoreCashierRef());
            var frozen = postpay(settlement);
            payable = order.totalMinor();
            listed = frozen.listedMinor();
            fee = Objects.requireNonNullElse(frozen.feeMinor(), fee);
            paid = Math.subtractExact(order.paidMinor(), order.refundedMinor());
            unknown = false;
        }
        return new TableBillVO(settlement == null ? "OPEN" : settlement.getStatus(), sum.currency(), clock.instant(),
                settlement == null, out, Math.toIntExact(pending), listed - fee, listed - payable,
                fee, payable, paid, Math.max(0, payable - paid), unknown ? true : null);
    }

    private long pendingBatches(String entity, String checkNo) {
        return batches.selectCount(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getCheckNo, checkNo)
                .in(FnbOrderBatch::getStatus, BATCH_PENDING));
    }

    /** 正在收款，或刚付清、帐单还没关的那一张。 */
    private FnbSettlement collecting(String entity, String store, String checkNo) {
        return settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getQuoteRef, QUOTE_PREFIX + checkNo)
                .in(FnbSettlement::getStatus, "COLLECTING", "SETTLED")
                .orderByDesc(FnbSettlement::getId)
                .last("LIMIT 1"));
    }

    /** 一批里归这桌的部分：应收 = 各行金额 + 批次级差额（费用为正，优惠为负）。 */
    private record Share(long dueMinor, long diffMinor, List<Dish> dishes, List<Gift> gifts) { }

    /**
     * 整批都归这桌就用这批的应收；只有一部分时取这几道菜的金额，批次级差额按退后金额分摊。分摊只看这一批自己的行，
     * 与谁来算无关，所以各桌加起来等于这批的应收。
     */
    private Share share(Root root, IndustryOrderPort.Result actual) {
        long receivable = receivable(actual);
        var all = lines(root.batch(), actual);
        if (root.whole()) {
            long listed = all.stream().mapToLong(d -> d.line().amountMinor()).reduce(0, Math::addExact);
            return new Share(receivable, Math.subtractExact(receivable, listed), all, List.of());
        }
        // 对不上菜的行没有归属，和批次级差额一起分摊
        var dishes = pieces(root, all.stream().filter(d -> !d.foodLineNo().isEmpty())
                .sorted(Comparator.comparing(Dish::foodLineNo)).toList());
        var gifts = dishes.stream().filter(p -> p.mine() && p.gifted()).map(Piece::gift).toList();
        long listed = dishes.stream().mapToLong(Piece::amountMinor).reduce(0, Math::addExact);
        long diff = Math.subtractExact(receivable, listed);
        // 菜都退光了还有批次级费用：没有金额可分摊，归这批第一道菜所在的桌
        if (diff != 0 && listed == 0) {
            long whole = root.owns(first(root.batch())) && gifts.isEmpty() ? diff : 0;
            return new Share(whole, whole, List.of(), gifts);
        }
        long seen = 0, given = 0, mine = 0, own = 0, free = 0, step = cashStep.applyAsLong(actual.currency());
        for (var dish : dishes) {
            seen = Math.addExact(seen, dish.amountMinor());
            // 先乘后除，累计取整：每行分到累计数的差，最后一行正好分完
            long upTo = diff == 0 ? 0 : BigDecimal.valueOf(diff).multiply(BigDecimal.valueOf(seen))
                    .divide(BigDecimal.valueOf(listed), 0, RoundingMode.DOWN).longValueExact();
            // 分到各桌的也要收得到；最后一道菜拿剩下的，零头不会丢
            if (seen != listed) upTo -= upTo % step;
            if (dish.charged()) {
                mine = Math.addExact(mine, upTo - given);
                own = Math.addExact(own, dish.amountMinor());
            } else if (dish.gifted()) free = Math.addExact(free, dish.amountMinor() + upTo - given);
            given = upTo;
        }
        // 另一桌已经付清：扣掉它付的、各桌赠掉的，剩下多少收多少。这之后本桌又退过菜，按比例重新分会差几分钱。
        // 分过份的，本桌的份都赠了、退了又没有批次级费用时不收：剩的只会是取整差
        long goods = all.stream().mapToLong(d -> d.line().amountMinor()).reduce(0, Math::addExact);
        boolean nothingLeft = own == 0 && !root.portions().isEmpty() && (!gifts.isEmpty() || receivable == goods);
        var collected = nothingLeft ? null : collectedElsewhere(root);
        if (collected != null) mine = Math.max(0, receivable - collected - free) - own;
        return new Share(Math.addExact(own, mine), mine,
                dishes.stream().filter(Piece::charged).map(Piece::dish).toList(), gifts);
    }

    /**
     * 把一批的各道菜展开成份：没分过份的整道一件；分过的按份，全退掉的份不列。有零售订单的批次，付款后退掉的份还在原单的
     * 应收里（钱从结帐的门店订单退），要照样列着占住它那部分，不然会被当成批次级费用摊给别桌。
     */
    private static List<Piece> pieces(Root root, List<Dish> dishes) {
        var result = new ArrayList<Piece>();
        for (var dish : dishes) {
            var split = root.portions().stream().filter(p -> p.foodLineNo().equals(dish.foodLineNo())).toList();
            if (split.isEmpty()) result.add(new Piece(dish, root.owns(dish.foodLineNo()), false));
            for (var part : split) {
                boolean ordered = root.binding() != null;
                var qty = ordered ? part.ordered() : part.kept();
                if (qty.signum() <= 0) continue;
                var line = dish.line();
                result.add(new Piece(new Dish(dish.foodLineNo(), part.portionNo(), new IndustryStoreOrderPort.Line(
                        line.sourceBatchNo(), line.skuNo(), line.name(),
                        qty.setScale(0, RoundingMode.CEILING).intValueExact(),
                        ordered ? part.orderedMinor() : part.keptMinor())),
                        part.checkNo().equals(root.checkNo()), part.gifted()));
            }
        }
        return result;
    }

    /** 这批别桌的菜都已付清时，它们一共收了多少；还有没付的回空。 */
    private Long collectedElsewhere(Root root) {
        var batch = root.batch();
        return sql(() -> {
            var others = lines.owners(batch.getEntityNo(), batch.getBatchNo()).stream()
                    .map(o -> o.checkNo()).filter(no -> !no.equals(root.checkNo())).collect(Collectors.toSet());
            long sum = 0;
            for (var check : others) {
                var scopes = items.selectList(Wrappers.<FnbSettlementItem>lambdaQuery()
                        .eq(FnbSettlementItem::getTenantNo, "MAIN")
                        .eq(FnbSettlementItem::getEntityNo, batch.getEntityNo())
                        .eq(FnbSettlementItem::getScopeKey, QUOTE_PREFIX + check + ":" + batch.getBatchNo()));
                var paid = scopes.isEmpty() ? List.<String>of() : settlements.selectList(
                        Wrappers.<FnbSettlement>lambdaQuery()
                                .eq(FnbSettlement::getTenantNo, "MAIN")
                                .eq(FnbSettlement::getEntityNo, batch.getEntityNo())
                                .eq(FnbSettlement::getStatus, "SETTLED")
                                .in(FnbSettlement::getSettlementNo, scopes.stream()
                                        .map(FnbSettlementItem::getSettlementNo).toList())).stream()
                        .map(FnbSettlement::getSettlementNo).toList();
                if (paid.isEmpty()) return null;
                for (var scope : scopes)
                    if (paid.contains(scope.getSettlementNo())) sum = Math.addExact(sum, scope.getDueAmount());
            }
            return sum;
        });
    }

    private String first(FnbOrderBatch batch) {
        return sql(() -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, batch.getEntityNo())
                .eq(FnbOrderLine::getBatchNo, batch.getBatchNo()))).stream()
                .map(FnbOrderLine::getFoodLineNo).min(Comparator.naturalOrder()).orElseThrow();
    }

    /** 店员看的待收帐单：每批归这桌的应收，和还没付的菜该收的整桌附加费。没有零售订单的批次拒绝。 */
    public Owned ownedBatches(String entity, String store, String actor, String checkNo) {
        outside();
        var result = new ArrayList<OwnedBatch>();
        var charged = new ArrayList<Dish>();
        var gifts = new ArrayList<Gift>();
        String currency = null;
        for (var root : sql(() -> accepted(entity, store, checkNo))) {
            if (root.binding() == null) throw conflict();
            var actual = roots().getForStore(new Scope("MAIN", entity, store), actor,
                    root.binding().getPaymentRootNo());
            if (actual == null
                    || !root.binding().getPaymentRootNo().equals(actual.orderNo())
                    || !root.binding().getStoreOrderNo().equals(actual.subOrderNo())
                    || actual.currency() == null) throw conflict();
            var share = share(root, actual);
            result.add(new OwnedBatch(root.batch().getBatchNo(), actual, share.dueMinor()));
            if (Set.of("PAID", "CANCELLED").contains(actual.status())) continue;
            currency = actual.currency();
            charged.addAll(share.dishes());
            gifts.addAll(share.gifts());
        }
        return new Owned(result, sum(tableFees(entity, store, checkNo, currency, charged, gifts)));
    }

    /** @param feeMinor 整桌附加费，不属于哪一批 */
    public record Owned(List<OwnedBatch> batches, long feeMinor) { }

    public record OwnedBatch(String batchNo, IndustryOrderPort.Result order, long dueMinor) { }

    /** 一批的菜：核心分摊（有退菜时用退后的）按来源行合并，品项取下单时的 SKU；全退的行不列 */
    private List<Dish> lines(FnbOrderBatch batch, IndustryOrderPort.Result actual) {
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
        var returned = unbilled == null ? Map.<String, BigDecimal>of() : sql(() -> unbilled.returnedLines(batch));
        var result = new ArrayList<Dish>();
        merged.forEach((ref, sum) -> {
            if (sum[0] <= 0 && sum[1] == 0) return;
            if (sum[1] < 0) throw conflict();
            var source = sources.stream().filter(l -> ref.equals(l.getSourceLineRef())).findFirst().orElse(null);
            // 件数也扣掉退了的：金额已经是退后的，件数不扣，结帐后再退一份就会只退到一部分
            var gone = source == null ? null : returned.get(source.getFoodLineNo());
            long kept = gone == null ? sum[0] : source.getQty().subtract(gone)
                    .setScale(0, RoundingMode.CEILING).longValueExact();
            // 整道退光、也不收钱的不列；零售有时还按原来的件数报
            if (kept <= 0 && sum[1] == 0) return;
            result.add(new Dish(source == null ? "" : source.getFoodLineNo(), new IndustryStoreOrderPort.Line(
                    batch.getBatchNo(), source == null ? null : source.getSkuNo(), source == null ? "餐饮" : null,
                    (int) Math.max(1, kept), sum[1])));
        });
        return result;
    }

    /**
     * 按店员选的会员、活动、券试算，应收换成优惠后的，把真正用上的固定下来。用不上在这里就整笔拒绝，还没有落结帐单，
     * 桌台由 {@link #settling} 退回。各批的应收（{@code parts}）仍是优惠前的。
     */
    private Postpay promoted(String entity, String store, Postpay frozen, DiningCheckoutBenefit chosen) {
        if (chosen == null) return frozen;
        if (frozen.free()) {
            // 整桌全赠，没有应收可减
            if (chosen.manual() != null || chosen.couponNo() != null || chosen.activityNos() != null
                    && !chosen.activityNos().isEmpty()) throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
            return frozen;
        }
        var manual = chosen.manual();
        if (manual == null) return benefited(entity, store, frozen, chosen);
        if (manuals == null) throw unsupported();
        // 券与人工折扣二选一；活动可以一起用，折扣在活动之后算
        if (chosen.couponNo() != null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var after = benefited(entity, store, frozen, chosen);
        long fee = Objects.requireNonNullElse(after.feeMinor(), 0L);
        return after.reduced(ManualDiscounts.off(manual, after.dueMinor() - fee, fee, after.currency(),
                cashStep.applyAsLong(after.currency())), manual.reason());
    }

    /** 会员、活动、券：由零售试算 */
    private Postpay benefited(String entity, String store, Postpay frozen, DiningCheckoutBenefit chosen) {
        if (chosen.activityMode() == null && chosen.activityNos() == null && chosen.couponNo() == null)
            return frozen.promoted(frozen.dueMinor(), new Promotion(chosen, null, null));
        IndustryStoreOrderPort.Quote quote;
        try {
            quote = storeOrders().quote(command(entity, store, numberOf(frozen), frozen, chosen.memberNo(),
                    new Benefit(chosen.activityMode(), chosen.activityNos(), chosen.couponNo(), null)));
        } catch (BizException refused) {
            throw named(refused, entity, store, frozen, chosen.memberNo(), chosen.activityNos());
        }
        var used = quote.discounts().stream().filter(d -> Discount.ACTIVITY.equals(d.kind())).map(Discount::refNo)
                .toList();
        return frozen.promoted(quote.totalMinor(),
                new Promotion(chosen, used.isEmpty() ? null : used, quote.discounts()));
    }

    /**
     * 活动用不上时，在错误里带上是哪几个（{@code unavailableActivityNos}），店员去掉它们就能接着结。零售给的原因与差多少
     * （{@code reason}、{@code unusable} 等）原样留着；它也列「不能一起用」的，那种不必都去掉，所以选了几个时仍逐个试算。
     * 单个都能用、只是不能一起用，或这时试算不了，就不带，照原来的错误回。
     */
    private BizException named(BizException refused, String entity, String store, Postpay frozen, String memberNo,
            List<String> activityNos) {
        if (refused.errorCode() != ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE || activityNos == null
                || activityNos.isEmpty()) return refused;
        var gone = new ArrayList<String>();
        if (activityNos.size() == 1) gone.addAll(activityNos);
        else for (var no : activityNos) {
            try {
                storeOrders().quote(command(entity, store, numberOf(frozen), frozen, memberNo,
                        new Benefit(Benefit.EXPLICIT, List.of(no), null, null)));
            } catch (BizException one) {
                if (one.errorCode() != ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE) return refused;
                gone.add(no);
            }
        }
        if (gone.isEmpty()) return refused;
        var details = new LinkedHashMap<String, Object>();
        if (refused instanceof BizDetailedException detailed) details.putAll(detailed.details());
        details.put("unavailableActivityNos", List.copyOf(gone));
        return new BizDetailedException(refused.errorCode(), details);
    }

    private static IndustryStoreOrderPort.CreateCommand command(String entity, String store, String number,
            Postpay frozen, String memberNo, Benefit benefit) {
        return new IndustryStoreOrderPort.CreateCommand(entity, store, frozen.actor(), "FOOD",
                frozen.checkNo() == null ? Fulfillments.STORE_PICKUP : Fulfillments.DINE_IN,
                number, number, frozen.currency(), frozen.lines(), frozen.discountMinor(), memberNo, null, benefit);
    }

    /**
     * 店员取消还没收钱的结帐：先让零售取消门店订单（它在订单锁内拦收过钱与进行中的收款，还开着的收款码先作废），
     * 再走 {@link #recover} 收尾。中断在两步之间，由取消事件或轮询走同一段收尾。
     */
    public DiningSettlementVO cancel(FnbSettlement source, String actor, long version, String reason) {
        outside();
        if ("CANCELLED".equals(source.getStatus())) return get(source);
        if (!"COLLECTING".equals(source.getStatus()) || source.getVersion() != version) throw conflict();
        String entity = source.getEntityNo(), store = source.getStoreNo(), order = source.getCoreCashierRef();
        var actual = storeOrders().get(entity, store, order);
        // 零售只看现在挂着的钱；收过又退掉的也留给收银员、店长
        if (actual.paidMinor() > 0 || actual.refundedMinor() > 0)
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (!"CANCELLED".equals(actual.status())) storeOrders().cancel(entity, store, actor, order, reason);
        return recover(source);
    }

    /** 门店订单明确没有建成：选的优惠用不上，或者这种单零售不收（{@code BAD_REQUEST}）。其余当结果不明，留给轮询。 */
    private static boolean refusedOutright(BizException refused) {
        return refused.errorCode() == ErrorCode.BAD_REQUEST
                || IndustryStoreOrderPort.REFUSALS.contains(refused.errorCode());
    }

    /**
     * 建门店订单被明确拒绝：冻结的结帐单取消。留着它这桌（这张外带）既收不了款也加不了菜，轮询再送也还是同样被拒。
     * 回这一次有没有取消。
     */
    private boolean cancelRefused(FnbSettlement source) {
        return transaction(() -> {
            var locked = lock(source);
            if (!"FROZEN".equals(locked.getStatus())) return false;
            locked.setStatus("CANCELLED");
            update(locked);
            return true;
        });
    }

    /**
     * 建门店订单并记单号；已记过的直接返回。
     *
     * @param settling 在 {@link #settling} 里：没建成时桌台由它退回，这里不重复退
     */
    private DiningSettlementVO complete(FnbSettlement source, boolean settling) {
        var frozen = postpay(source);
        if (!"FROZEN".equals(source.getStatus())) return view(source, frozen);
        if (frozen.free()) return given(source, frozen);
        var promotion = frozen.promotion();
        IndustryStoreOrderPort.View created;
        try {
            created = storeOrders().create(command(source.getEntityNo(), source.getStoreNo(),
                    source.getSettlementNo(), frozen, promotion == null ? null : promotion.chosen().memberNo(),
                    promotion == null ? null : promotion.benefit(frozen.dueMinor())));
        } catch (BizException refused) {
            if (refusedOutright(refused) && cancelRefused(source) && !settling && frozen.checkNo() != null)
                sql(() -> checks.reopen(source.getEntityNo(), source.getStoreNo(), frozen.checkNo(),
                        Objects.requireNonNullElse(frozen.actor(), "SYSTEM")));
            throw promotion == null ? refused : named(refused, source.getEntityNo(), source.getStoreNo(), frozen,
                    promotion.chosen().memberNo(), promotion.activityNos());
        }
        if (created.totalMinor() != frozen.dueMinor() || !frozen.currency().equals(created.currency()))
            throw conflict();
        // 记在转成收款中之前：中断了由轮询再走一遍，不会漏记
        if (promotion != null && promotion.chosen().manual() != null && manuals != null)
            sql(() -> {
                manuals.record(source, frozen, batchOf(frozen),
                        Objects.requireNonNullElse(frozen.actor(), "SYSTEM"));
                return null;
            });
        var saved = transaction(() -> {
            var locked = lock(source);
            if (!"FROZEN".equals(locked.getStatus())) return locked;
            locked.setCoreCashierRef(created.storeOrderNo());
            locked.setStatus("COLLECTING");
            update(locked);
            settlementChanged(locked, frozen, "STARTED");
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
                item.setDueAmount(part.dueMinor());
                item.setCoreVersion(String.valueOf(part.sourceVersion()));
                item.setScopeKey(frozen.checkNo() == null ? refOf(frozen)
                        : QUOTE_PREFIX + frozen.checkNo() + ":" + part.batchNo());
                items.insert(item);
            }
            return locked;
        });
        return view(saved, frozen);
    }

    /** 整桌全赠：没有钱要收，结帐单直接付清，随后照付清的关帐单、走清台。中断了由轮询从这里接着做 */
    private DiningSettlementVO given(FnbSettlement source, Postpay frozen) {
        var done = transaction(() -> {
            var locked = lock(source);
            if (!"FROZEN".equals(locked.getStatus())) return locked;
            locked.setStatus("SETTLED");
            update(locked);
            settlementChanged(locked, frozen, "SETTLED");
            return locked;
        });
        if ("SETTLED".equals(done.getStatus())) close(done, frozen);
        return view(done, frozen);
    }

    /**
     * 付清：预点单 → 已关（桌子等菜上完再转待清，见 {@link PaidCheckTables}）。结帐后又受理了新批次的不关，退回开着，留给下一次结帐
     * （启用结帐中之后不会再有新批次进来，这一支只照顾上线前发起的结帐）。
     */
    private void close(FnbSettlement settlement, Postpay frozen) {
        String entity = settlement.getEntityNo(), store = settlement.getStoreNo(), checkNo = frozen.checkNo();
        String actor = Objects.requireNonNullElse(frozen.actor(), "SYSTEM");
        if (checkNo == null) {
            // 外带没有桌要关，记一笔已收清，待收清单不再读它；漏记了也只是多读一次
            if (pickups != null) sql(() -> pickups.collected(settlement, batchOf(frozen), actor));
            return;
        }
        if (!sql(() -> sameRoots(frozen, accepted(entity, store, checkNo)))) {
            sql(() -> checks.reopen(entity, store, checkNo, actor));
            return;
        }
        // 关闭和「预点单变更」事件在同一个事务里：入桌一侧收到后撤这张预点单的顾客会话。
        sql(() -> checkWrite.execute(status -> {
            if (checks.close(entity, store, checkNo, actor))
                checks.publish(entity, store, checkNo, "CLOSE", settlement.getSettlementNo(), "PAID");
            return null;
        }));
    }

    /** 预点单、批次在行业库时给它的事务管理器；要在 {@link #withEvents} 之前装。 */
    public DiningPostpayCheckout withOrderManager(PlatformTransactionManager orderManager) {
        this.checkWrite = new TransactionTemplate(orderManager);
        this.checkWrite.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return this;
    }

    /**
     * 装上后发事件：预点单转结帐中、退回开着、付清关单发「预点单变更」（入桌一侧收到关单后撤会话）；
     * 结帐开始收款、取消、付清发「结帐变了」。没装配时不发（会话靠每次使用时的状态校验失效）。
     */
    public DiningPostpayCheckout withEvents(OutboxPublisher publisher) {
        this.events = publisher;
        checks.withEvents(publisher, checkWrite.getTransactionManager());
        return this;
    }

    /** 在调用方的事务里发「结帐变了」。 */
    private void settlementChanged(FnbSettlement row, Postpay frozen, String action) {
        if (events == null) return;
        String checkNo = frozen.checkNo(), batchNo = batchOf(frozen);
        events.publish(new DiningSettlementChanged(row.getEntityNo(), row.getStoreNo(), checkNo,
                row.getSettlementNo(), row.getCoreCashierRef(), action, batchNo),
                new PublishOptions(checkNo == null ? "FOOD:BATCH:" + batchNo : "FOOD_CHECK:" + checkNo, 1));
    }

    /** 一行里归这桌的数量：点了几件、退了几件、赠掉几件（没赠为空） */
    private record Counts(BigDecimal qty, BigDecimal returned, BigDecimal gifted) { }

    /**
     * @param owned    这批里归这桌的菜；整批都归这桌时为空
     * @param checkNo  哪张帐单；外带按批次结为空
     * @param portions 这批分过份的菜的份，包括归别桌的
     */
    private record Root(FnbOrderBatch batch, FnbCoreOrderBinding binding, Set<String> owned, String checkNo,
            List<LinePortions.Portion> portions) {
        /** 整批都归这桌、没分过份：直接用这批的应收 */
        boolean whole() {
            return owned == null && portions.isEmpty();
        }

        /** @param returned 这道菜一共退了几件 */
        Counts counts(FnbOrderLine line, BigDecimal returned) {
            var split = portions.stream().filter(p -> p.foodLineNo().equals(line.getFoodLineNo())).toList();
            var mine = split.stream().filter(p -> p.checkNo().equals(checkNo)).toList();
            var gifted = sum(mine.stream().filter(LinePortions.Portion::gifted).toList(), LinePortions.Portion::kept);
            // 分到几桌的只列这桌的份；分份之前退掉的不知道算谁的，都在一桌时才列
            return mine.size() == split.size()
                    ? new Counts(line.getQty(), returned, gifted.signum() == 0 ? null : gifted)
                    : new Counts(sum(mine, LinePortions.Portion::qty), sum(mine, LinePortions.Portion::returned),
                            gifted.signum() == 0 ? null : gifted);
        }

        private static BigDecimal sum(List<LinePortions.Portion> rows,
                Function<LinePortions.Portion, BigDecimal> value) {
            return rows.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        boolean owns(String foodLineNo) {
            return owned == null || owned.contains(foodLineNo);
        }
    }

    /** 有菜归这桌的已受理后付批次。 */
    private List<Root> accepted(String entity, String store, String checkNo) {
        var owned = owned(entity, store, checkNo);
        if (owned.isEmpty()) return List.of();
        var accepted = batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .in(FnbOrderBatch::getBatchNo, owned.keySet())
                .eq(FnbOrderBatch::getPayMode, "POSTPAY")
                .eq(FnbOrderBatch::getStatus, "ACCEPTED")
                .orderByAsc(FnbOrderBatch::getId));
        return bound(entity, accepted, owned, checkNo);
    }

    /** 每批对上它的零售订单；从来没有过零售订单的留空，对不清楚的拒绝。 */
    private List<Root> bound(String entity, List<FnbOrderBatch> accepted, Map<String, Set<String>> owned,
            String checkNo) {
        if (accepted.isEmpty()) return List.of();
        return bound(accepted, owned, dishes(entity, accepted), bindings(entity, accepted), checkNo,
                portionsOf(entity, accepted));
    }

    private static List<Root> bound(List<FnbOrderBatch> accepted, Map<String, Set<String>> owned,
            List<FnbOrderLine> dishes, List<FnbCoreOrderBinding> known, String checkNo, LinePortions.Loaded portions) {
        var result = new ArrayList<Root>();
        for (var batch : accepted) {
            var mine = owned.get(batch.getBatchNo());
            var split = portions.batch(batch.getBatchNo());
            var part = dishes.stream().anyMatch(l -> batch.getBatchNo().equals(l.getBatchNo())
                    && !mine.contains(l.getFoodLineNo())) ? mine : null;
            var all = known.stream().filter(b -> batch.getBatchNo().equals(b.getBatchNo())).toList();
            // 先吃后付、堂食，而且从来没有过零售订单的对应关系（StoreTradingOptions）
            if (all.isEmpty() && "DINE_IN".equals(batch.getFulfillment()) && batch.getCheckNo() != null) {
                result.add(new Root(batch, null, part, checkNo, split));
                continue;
            }
            var matches = all.stream().filter(b -> "BOUND".equals(b.getStatus())).toList();
            if (matches.size() != 1) throw conflict();
            result.add(new Root(batch, matches.getFirst(), part, checkNo, split));
        }
        return result;
    }

    private List<FnbOrderLine> dishes(String entity, Collection<FnbOrderBatch> rows) {
        return lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, entity)
                .in(FnbOrderLine::getBatchNo, rows.stream().map(FnbOrderBatch::getBatchNo).toList()));
    }

    private List<FnbCoreOrderBinding> bindings(String entity, Collection<FnbOrderBatch> rows) {
        return bindings.selectList(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                .eq(FnbCoreOrderBinding::getEntityNo, entity)
                .in(FnbCoreOrderBinding::getBatchNo, rows.stream().map(FnbOrderBatch::getBatchNo).toList()));
    }

    private record Unbilled(String currency, List<Dish> lines, List<Gift> gifts) { }

    /** 没有零售订单的一批：逐行应收见 {@link UnbilledBatchReceivable}；退菜还没定案的批次不能结帐，全退的行不列。 */
    private Unbilled unbilledLines(Root root, boolean settling) {
        var batch = root.batch();
        if (unbilled == null) throw conflict();
        var read = sql(() -> unbilled.read(batch));
        // 拆开的批次：退的是不是自己的菜，前面已逐张看过
        if (settling && root.whole() && read.returnsPending()) throw conflict();
        return mine(root, read);
    }

    /** 没有零售订单的一批里归这桌的 */
    private static Unbilled mine(Root root, UnbilledBatchReceivable.Batch read) {
        var pieces = pieces(root, dishes(root.batch(), read));
        return new Unbilled(read.currency(), pieces.stream().filter(Piece::charged).map(Piece::dish).toList(),
                pieces.stream().filter(p -> p.mine() && p.gifted()).map(Piece::gift).toList());
    }

    /** 没有零售订单的一批还剩的菜；全退的不列 */
    private static List<Dish> dishes(FnbOrderBatch batch, UnbilledBatchReceivable.Batch read) {
        return read.lines().stream().filter(l -> l.keptQty().signum() != 0)
                .map(l -> new Dish(l.foodLineNo(), new IndustryStoreOrderPort.Line(batch.getBatchNo(), l.skuNo(), null,
                        l.keptQty().setScale(0, RoundingMode.CEILING).intValueExact(), l.effectiveMinor()))).toList();
    }

    /**
     * 这张帐单上几道菜现在还剩几件、值多少，建份用（赠菜、按份拆）。分过份的菜也给整道的，由调用方改用份。要问零售，只能在事务外调。
     *
     * @param facts 读的时候各批次、退菜的状态摘要；锁住帐单后用 {@link #facts} 再比，变了就要重来
     */
    public record Remaining(String facts, Map<String, Dishes> dishes) { }

    public record Dishes(FnbOrderBatch batch, FnbOrderLine line, BigDecimal qty, long amountMinor, String currency) { }

    public Remaining remaining(String entity, String store, String actor, String checkNo) {
        outside();
        String facts = facts(entity, store, checkNo);
        var result = new HashMap<String, Dishes>();
        for (var root : sql(() -> accepted(entity, store, checkNo))) {
            String currency;
            List<Dish> dishes;
            if (root.binding() == null) {
                if (unbilled == null) throw unsupported();
                var read = sql(() -> unbilled.read(root.batch()));
                currency = read.currency();
                dishes = dishes(root.batch(), read);
            } else {
                var actual = roots().getForStore(new Scope("MAIN", entity, store), actor,
                        root.binding().getPaymentRootNo());
                if (actual == null || !root.binding().getStoreOrderNo().equals(actual.subOrderNo())) throw conflict();
                // 已单独收过、取消的不能再改
                if ("PAID".equals(actual.status()) || "CANCELLED".equals(actual.status())) continue;
                currency = actual.currency();
                dishes = lines(root.batch(), actual);
            }
            var gone = unbilled == null ? Map.<String, BigDecimal>of()
                    : sql(() -> unbilled.returnedLines(root.batch()));
            for (var line : sql(() -> dishes(entity, List.of(root.batch())))) {
                if (!root.owns(line.getFoodLineNo())) continue;
                var kept = line.getQty().subtract(gone.getOrDefault(line.getFoodLineNo(), BigDecimal.ZERO));
                var dish = dishes.stream().filter(d -> line.getFoodLineNo().equals(d.foodLineNo())).findFirst()
                        .orElse(null);
                if (kept.signum() > 0 && dish != null) result.put(line.getFoodLineNo(),
                        new Dishes(root.batch(), line, kept, dish.line().amountMinor(), currency));
            }
        }
        return new Remaining(facts, result);
    }

    /** 收得到的最小一笔 */
    public long step(String currency) {
        return cashStep.applyAsLong(currency);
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
                || !source.getQuoteRef().equals(refOf(frozen))
                || !Objects.equals(source.getScopeHash(), PricingSnapshotHash.of(frozen))) throw conflict();
        return frozen;
    }

    private DiningSettlementVO view(FnbSettlement source, Postpay frozen) {
        String order = source.getCoreCashierRef();
        return new DiningSettlementVO(source.getSettlementNo(), source.getStoreNo(), batchOf(frozen),
                frozen.checkNo(), order,
                order, source.getStatus(), source.getCurrency(), source.getDueAmount(), source.getScopeHash(),
                source.getScopeHash(), source.getVersion(), null, null, null, false, order, null,
                frozen.promotion() == null ? null : frozen.promotion().discounts());
    }

    /** @param ref 前缀加帐单号或批次号 */
    private FnbSettlement activeCheckout(String entity, String store, String ref) {
        return settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getQuoteRef, ref)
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
