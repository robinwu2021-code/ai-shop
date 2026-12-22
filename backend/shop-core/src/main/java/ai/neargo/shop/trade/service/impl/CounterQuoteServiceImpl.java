package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.PosActivityPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.policy.QuoteConfirmationDigest;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Quoted;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 柜台试算与带报价号建单（TDD-零售柜台服务端算价 §2）。
 *
 * <p>活动、券各自的主人算各自的：活动走 {@link PosActivityPort#evaluate}（与建单扣量同一段算法），券走
 * {@link CouponPort#quoteOrdinary}。这里只定顺序（活动 → 券 → 人工）和把结果摊到行上，摊法与建单主干相同
 * （{@link LineShares}），所以报价上的每行应付就是建单后订单行上的实付分摊。
 *
 * <p>建单不另写一条链：把库里的报价翻成 {@link CreateCmd} 交给 {@link StoreOrderService#create}，活动由它按报价金额
 * 重算扣量、券由它占用、报价由它在同一事务里标成已用。
 */
@Service
public class CounterQuoteServiceImpl implements CounterQuoteService {
    private static final String TENANT = StoreOrderServiceImpl.TENANT;
    /** 建单时记的活动事实版本：按报价建的单一律留事实，取消时才认得出活动 */
    private static final int FACTS_VERSION = 1;

    /** 存在 {@code result_snapshot} 里的报价正文；看报价、建单都只读它 */
    record Body(String memberNo, List<LineView> lines, List<DiscountView> discounts,
            List<UnavailableView> unavailable) {}

    private final PriceQuoteMapper quotes;
    private final GoodsQueryPort goods;
    private final PosActivityPort activities;
    private final PosSaleMemberPort members;
    private final CouponPort coupons;
    private final StoreOrderService orders;
    private final ObjectMapper json;
    private final TransactionTemplate writes;
    private final long ttlSeconds;

    public CounterQuoteServiceImpl(PriceQuoteMapper quotes, GoodsQueryPort goods, PosActivityPort activities,
            PosSaleMemberPort members, CouponPort coupons, StoreOrderService orders, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Value("${shop.retail.counter.quote-ttl-seconds:300}") long ttlSeconds) {
        this.quotes = quotes;
        this.goods = goods;
        this.activities = activities;
        this.members = members;
        this.coupons = coupons;
        this.orders = orders;
        this.json = json;
        this.writes = new TransactionTemplate(manager);
        this.ttlSeconds = ttlSeconds;
    }

    // ------------------------------------------------------------------ 试算

    @Override
    public QuoteView create(Scope scope, QuoteCmd cmd) {
        return unscoped(() -> {
            int n = cmd.lines().size();
            var snapshots = snapshots(scope, cmd.lines().stream().filter(l -> OrdItem.LINE_SKU.equals(l.kind()))
                    .map(LineCmd::skuNo).distinct().toList());
            long[] unit = new long[n];
            long[] amounts = new long[n];
            var skus = new SkuSnapshot[n];
            var cart = new ArrayList<PosActivityPort.Line>(n);
            for (int i = 0; i < n; i++) {
                var line = cmd.lines().get(i);
                if (OrdItem.LINE_SKU.equals(line.kind())) {
                    var sku = skus[i] = snapshots.get(line.skuNo());
                    if (!StoreOrderServiceImpl.sellsHere(scope, sku)) throw BizException.of(ErrorCode.NOT_FOUND);
                    unit[i] = line.unitPriceMinor() == null ? sku.price() : line.unitPriceMinor();
                    if (unit[i] != sku.price() && !scope.mayReprice())
                        throw StoreOrderServiceImpl.forbidden(BizPerms.ORDER_REPRICE);
                } else {
                    unit[i] = line.unitPriceMinor();
                }
                amounts[i] = Math.multiplyExact(unit[i], (long) line.quantity());
                // 与建单主干拼给活动的购物车同形：自订行货号为空串，不参与任何活动
                cart.add(new PosActivityPort.Line(skus[i] == null ? "" : skus[i].goodsNo(),
                        skus[i] == null ? null : skus[i].categoryNo(), line.quantity(), unit[i]));
            }
            String userNo = cmd.memberNo() == null ? null
                    : members.requireUser(TENANT, scope.entityNo(), scope.storeNo(), cmd.memberNo());
            if (cmd.couponNo() != null && userNo == null) throw BizException.of(ErrorCode.BAD_REQUEST);

            var discounts = new ArrayList<DiscountView>();
            var unavailable = new ArrayList<UnavailableView>();
            long[] activityOff = activities(scope, cmd, userNo, cart, amounts, discounts, unavailable);
            long goodsMinor = Arrays.stream(amounts).reduce(0, Math::addExact);
            long activityMinor = Arrays.stream(activityOff).sum();
            long couponMinor = coupon(scope, cmd, userNo, goodsMinor - activityMinor, discounts, unavailable);
            long manualMinor = manual(scope, cmd.manual(), goodsMinor - activityMinor - couponMinor, discounts);
            long receivable = goodsMinor - activityMinor - couponMinor - manualMinor;

            // 每行应付：先扣这一行的活动优惠，剩下的按比例摊券与人工优惠 —— 建单主干同一摊法
            long[] remaining = new long[n];
            for (int i = 0; i < n; i++) remaining[i] = amounts[i] - activityOff[i];
            long[] payable = LineShares.allocate(receivable, remaining);
            var lines = new ArrayList<LineView>(n);
            for (int i = 0; i < n; i++) {
                var line = cmd.lines().get(i);
                lines.add(new LineView(i + 1, line.kind(), line.skuNo(), skus[i] == null ? line.name() : skus[i].title(),
                        line.quantity(), skus[i] == null ? null : skus[i].price(), unit[i], amounts[i],
                        amounts[i] - payable[i], payable[i], line.taxType(), line.storeItemNo()));
            }
            var body = new Body(cmd.memberNo(), lines, discounts, unavailable);
            String snapshot = json.writeValueAsString(body);

            var row = new OrdPriceQuote();
            row.setTenantNo(TENANT);
            row.setQuoteNo(BizKey.next("PQ"));
            row.setEntityNo(scope.entityNo());
            row.setStoreNo(scope.storeNo());
            row.setSubjectNo(userNo);
            row.setIndustryCode(StoreOrderValues.Caller.RETAIL);
            row.setSourceSystem(SOURCE_SYSTEM);
            row.setSourceType(SOURCE_TYPE);
            row.setSourceNo(cmd.clientOrderNo());
            row.setChannel(CHANNEL);
            row.setQuotePhase(PHASE);
            row.setCurrency(cmd.currency());
            row.setEngineSpecVersion(ENGINE);
            row.setSchemaVersion(FACTS_VERSION);
            row.setResultSnapshot(snapshot);
            row.setEconomicsHash(CheckoutDigests.hash(String.join("|", cmd.clientOrderNo(), cmd.currency(), snapshot)));
            row.setGoodsMinor(goodsMinor);
            row.setActivityDiscountMinor(activityMinor);
            row.setCouponDiscountMinor(couponMinor);
            row.setManualDiscountMinor(manualMinor);
            row.setReceivableMinor(receivable);
            row.setRemainingDueMinor(receivable);
            row.setStatus(PriceQuoteStatus.ACTIVE);
            row.setExpiresAt(now().plusSeconds(ttlSeconds));
            writes.executeWithoutResult(tx -> {
                // 同一端上单号只留一张可用的报价：购物车改了重新试算，上一张不能再拿来建单
                quotes.update(null, counter(new UpdateWrapper<OrdPriceQuote>(), scope)
                        .eq("source_no", cmd.clientOrderNo()).eq("status", PriceQuoteStatus.ACTIVE)
                        .set("status", PriceQuoteStatus.SUPERSEDED).set("superseded_by", row.getQuoteNo())
                        .setSql("version=version+1"));
                quotes.insert(row);
            });
            return view(row, body);
        });
    }

    /**
     * 活动：单品类先（一行至多一个），整单类只在没被单品活动减过的行上算、至多一个（取减得最多的）。
     * 与建单主干执行活动的顺序和「让出已减的行」同一规矩，所以这里给的金额建单时原样重算得出来。
     *
     * @return 每行的活动优惠
     */
    private long[] activities(Scope scope, QuoteCmd cmd, String userNo, List<PosActivityPort.Line> cart,
            long[] amounts, List<DiscountView> discounts, List<UnavailableView> unavailable) {
        long[] off = new long[cart.size()];
        String mode = cmd.activityMode() == null ? ACTIVITY_AUTO : cmd.activityMode();
        if (ACTIVITY_NONE.equals(mode)) return off;
        boolean explicit = ACTIVITY_EXPLICIT.equals(mode);
        List<String> candidates = explicit
                ? (cmd.activityNos() == null ? List.<String>of() : cmd.activityNos().stream().distinct().sorted().toList())
                : activities.running(TENANT, scope.entityNo(), scope.storeNo());
        var orderOffers = new ArrayList<String>();
        for (String no : candidates) {
            var offer = evaluate(scope, userNo, cmd.currency(), no, cart);
            if (offer == null) {
                if (explicit) unavailable.add(new UnavailableView(DISCOUNT_ACTIVITY, no, REASON_NOT_APPLICABLE));
            } else if (offer.orderOffer()) {
                orderOffers.add(no);
            } else if (!take(offer, off, amounts, discounts) && explicit) {
                unavailable.add(new UnavailableView(DISCOUNT_ACTIVITY, no, REASON_EXCLUSIVE));
            }
        }
        var eligible = new ArrayList<>(cart);
        for (int i = 0; i < off.length; i++) if (off[i] > 0) eligible.set(i, new PosActivityPort.Line("", null, 0, 0));
        PosActivityPort.Offer best = null;
        for (String no : orderOffers) {
            var offer = evaluate(scope, userNo, cmd.currency(), no, eligible);
            if (offer != null && (best == null || offer.amountMinor() > best.amountMinor())) best = offer;
        }
        if (best != null && !take(best, off, amounts, discounts)) best = null;
        if (explicit) {
            for (String no : orderOffers) {
                if (best == null || !no.equals(best.activityNo())) unavailable.add(new UnavailableView(
                        DISCOUNT_ACTIVITY, no, best == null ? REASON_NOT_APPLICABLE : REASON_EXCLUSIVE));
            }
        }
        return off;
    }

    private PosActivityPort.Offer evaluate(Scope scope, String userNo, String currency, String activityNo,
            List<PosActivityPort.Line> cart) {
        try {
            return activities.evaluate(TENANT, scope.entityNo(), scope.storeNo(), userNo, currency, activityNo, cart);
        } catch (BizException unavailable) {
            if (unavailable.errorCode() != ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE) throw unavailable;
            return null;
        }
    }

    /** 把一个活动的优惠摊到行上；碰到已经被别的活动减过的行、或减得比行金额还多，就不用它 */
    private static boolean take(PosActivityPort.Offer offer, long[] off, long[] amounts, List<DiscountView> discounts) {
        long[] shares = LineShares.allocate(offer.amountMinor(), offer.weights());
        for (int i = 0; i < shares.length; i++) {
            if (shares[i] != 0 && (off[i] != 0 || shares[i] > amounts[i])) return false;
        }
        if (Arrays.stream(shares).sum() != offer.amountMinor()) return false;
        for (int i = 0; i < shares.length; i++) off[i] += shares[i];
        discounts.add(new DiscountView(DISCOUNT_ACTIVITY, offer.activityNo(), offer.name(), offer.amountMinor()));
        return true;
    }

    /** 券：按活动之后的金额算；只收商家自己出资的券（平台出资的要平台补差，柜台单没有这条结算） */
    private long coupon(Scope scope, QuoteCmd cmd, String userNo, long base, List<DiscountView> discounts,
            List<UnavailableView> unavailable) {
        if (cmd.couponNo() == null) return 0;
        CouponPort.Allocation allocation = null;
        try {
            allocation = coupons.quoteOrdinary(userNo, cmd.couponNo(),
                    List.of(new CouponPort.MerchantAmount(scope.entityNo(), base, scope.storeNo())));
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.COUPON_NOT_APPLICABLE
                    && refused.errorCode() != ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION) throw refused;
        }
        if (allocation == null || !allocation.byMerchant() || allocation.totalDiscount() <= 0
                || allocation.totalDiscount() > base) {
            unavailable.add(new UnavailableView(DISCOUNT_COUPON, cmd.couponNo(), REASON_NOT_APPLICABLE));
            return 0;
        }
        discounts.add(new DiscountView(DISCOUNT_COUPON, cmd.couponNo(), allocation.title(), allocation.totalDiscount()));
        return allocation.totalDiscount();
    }

    /** 整单人工优惠：在活动与券之后的金额上算；按比例时实付四舍五入到最小货币单位 */
    private static long manual(Scope scope, ManualCmd manual, long base, List<DiscountView> discounts) {
        if (manual == null) return 0;
        if (!scope.mayReprice()) throw StoreOrderServiceImpl.forbidden(BizPerms.ORDER_REPRICE);
        long off = MANUAL_PERCENT.equals(manual.kind())
                ? base - (Math.multiplyExact(base, (long) manual.payableRateBp()) + 5_000) / 10_000
                : manual.amountMinor();
        if (off > base) throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        if (off > 0) discounts.add(new DiscountView(DISCOUNT_MANUAL, null, manual.reason(), off));
        return off;
    }

    // ------------------------------------------------------------------ 看报价

    @Override
    public QuoteView get(Scope scope, String quoteNo) {
        return unscoped(() -> {
            var row = require(scope, quoteNo);
            return view(row, json.readValue(row.getResultSnapshot(), Body.class));
        });
    }

    private OrdPriceQuote require(Scope scope, String quoteNo) {
        var row = quotes.selectOne(counter(new QueryWrapper<OrdPriceQuote>(), scope).eq("quote_no", quoteNo));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private QuoteView view(OrdPriceQuote row, Body body) {
        String status = !PriceQuoteStatus.ACTIVE.equals(row.getStatus()) ? row.getStatus()
                : now().isBefore(row.getExpiresAt()) ? PriceQuoteStatus.READY : PriceQuoteStatus.EXPIRED;
        long discount = row.getActivityDiscountMinor() + row.getCouponDiscountMinor() + row.getManualDiscountMinor();
        return new QuoteView(row.getQuoteNo(), status, row.getExpiresAt().toInstant(ZoneOffset.UTC).toString(),
                QuoteConfirmationDigest.of(row.getQuoteNo(), row.getEconomicsHash(), row.getExpiresAt()),
                row.getCurrency(), row.getSourceNo(), body.memberNo(), body.lines(), body.discounts(),
                body.unavailable(), new Totals(row.getGoodsMinor(), discount, row.getReceivableMinor()),
                row.getRetainedRef());
    }

    // ------------------------------------------------------------------ 带报价号建单

    @Override
    public StoreSaleView createOrder(Scope scope, OrderCmd cmd) {
        var row = unscoped(() -> require(scope, cmd.quoteNo()));
        if (!row.getSourceNo().equals(cmd.clientOrderNo())) throw BizException.of(ErrorCode.CONFLICT);
        // 这张报价已经建过单（重送、断网后重试）：回那一单
        if (PriceQuoteStatus.CONSUMED.equals(row.getStatus())) return orders.get(scope, row.getRetainedRef());
        if (!PriceQuoteStatus.ACTIVE.equals(row.getStatus()) || !now().isBefore(row.getExpiresAt())
                || !QuoteConfirmationDigest.of(row.getQuoteNo(), row.getEconomicsHash(), row.getExpiresAt())
                        .equals(cmd.confirmationDigest())) throw BizException.of(ErrorCode.CHECKOUT_QUOTE_STALE);
        var body = json.readValue(row.getResultSnapshot(), Body.class);
        if (!sameLines(body.lines(), cmd.lines())) throw BizException.of(ErrorCode.CHECKOUT_QUOTE_STALE);
        // 报价之后门店改了价：不按旧价卖，也不悄悄换成新价，让收银员重新试算
        var snapshots = unscoped(() -> snapshots(scope, body.lines().stream()
                .filter(l -> OrdItem.LINE_SKU.equals(l.kind())).map(LineView::skuNo).distinct().toList()));
        for (var line : body.lines()) {
            if (!OrdItem.LINE_SKU.equals(line.kind())) continue;
            var sku = snapshots.get(line.skuNo());
            if (!StoreOrderServiceImpl.sellsHere(scope, sku) || sku.price() != line.listPriceMinor())
                throw BizException.of(ErrorCode.PRICE_CHANGED);
        }
        String couponNo = null;
        var adjustments = new ArrayList<AdjustmentCmd>();
        for (var discount : body.discounts()) {
            switch (discount.kind()) {
                case DISCOUNT_ACTIVITY -> adjustments.add(new AdjustmentCmd(StoreOrderService.ADJUSTMENT_ACTIVITY,
                        discount.name(), -discount.amountMinor(), discount.refNo()));
                case DISCOUNT_COUPON -> {
                    couponNo = discount.refNo();
                    adjustments.add(new AdjustmentCmd(StoreOrderService.ADJUSTMENT_COUPON, discount.name(),
                            -discount.amountMinor()));
                }
                default -> adjustments.add(new AdjustmentCmd(StoreOrderService.ADJUSTMENT_DISCOUNT, discount.name(),
                        -discount.amountMinor()));
            }
        }
        return orders.create(scope, new CreateCmd(cmd.idempotencyKey(), cmd.clientOrderNo(), CHANNEL,
                row.getCurrency(), body.lines().stream().map(l -> new StoreOrderService.LineCmd(l.kind(), l.skuNo(),
                        l.quantity(), l.unitPriceMinor(), l.name(), l.taxType(), l.storeItemNo())).toList(),
                adjustments, cmd.buyer(), cmd.invoiceTiming(), FACTS_VERSION, body.memberNo(),
                cmd.replacesStoreOrderNo(), StoreOrderService.Source.RETAIL, cmd.remark(),
                new Quoted(row.getQuoteNo(), couponNo)));
    }

    /** 行数、顺序、种类、货号、件数、成交单价都要与报价一致 */
    private static boolean sameLines(List<LineView> quoted, List<OrderLine> sent) {
        if (quoted.size() != sent.size()) return false;
        for (int i = 0; i < sent.size(); i++) {
            var q = quoted.get(i);
            var s = sent.get(i);
            if (!q.kind().equals(s.kind()) || !Objects.equals(q.skuNo(), s.skuNo()) || q.quantity() != s.quantity()
                    || q.unitPriceMinor() != s.unitPriceMinor()) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, SkuSnapshot> snapshots(Scope scope, List<String> skuNos) {
        return skuNos.isEmpty() ? Map.of() : goods.snapshot(skuNos, Map.of(scope.entityNo(), scope.storeNo()));
    }

    /** 本店的柜台报价 */
    private static <W extends com.baomidou.mybatisplus.core.conditions.AbstractWrapper<OrdPriceQuote, String, W>> W counter(
            W wrapper, Scope scope) {
        return wrapper.eq("tenant_no", TENANT).eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .eq("source_type", SOURCE_TYPE).eq("deleted", 0);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
