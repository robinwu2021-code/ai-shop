package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.LeastDue;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.policy.QuoteConfirmationDigest;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.PosHoldService;
import ai.neargo.shop.trade.service.PosHoldService.Counter;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Body;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Buyer;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 柜台试算与带报价号建单（TDD-零售柜台服务端算价 §2）。
 *
 * <p>优惠怎么算在 {@link StoreOrderBenefitPricing}（行业结账共用）：活动 → 券 → 人工，摊法与建单主干相同，
 * 所以报价上的每行应付就是建单后订单行上的实付分摊。这里管标价、改价权限和报价的存取。
 *
 * <p>建单不另写一条链：把库里的报价翻成 {@link CreateCmd} 交给 {@link StoreOrderService#create}，活动由它按报价金额
 * 重算扣量、券由它占用、报价由它在同一事务里标成已用。
 */
@Service
public class CounterQuoteServiceImpl implements CounterQuoteService {
    private static final String TENANT = StoreOrderServiceImpl.TENANT;
    /** 零售柜台用了优惠后至少收多少 */
    private static final LeastDue LEAST = LeastDue.NOTHING;

    private final PriceQuoteMapper quotes;
    private final GoodsQueryPort goods;
    private final SaleRestrictionPort saleRestrictions;
    private final StoreOrderBenefitPricing pricing;
    private final PosSaleMemberPort members;
    private final StoreOrderService orders;
    private final PosHoldService holds;
    private final ObjectMapper json;
    private final TransactionTemplate writes;
    private final long ttlSeconds;

    public CounterQuoteServiceImpl(PriceQuoteMapper quotes, GoodsQueryPort goods, SaleRestrictionPort saleRestrictions,
            OrderBenefitPort benefits, PosSaleMemberPort members, StoreOrderService orders, PosHoldService holds,
            ObjectMapper json, CashSteps cashSteps,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Value("${shop.retail.counter.quote-ttl-seconds:300}") long ttlSeconds) {
        this.quotes = quotes;
        this.goods = goods;
        this.saleRestrictions = saleRestrictions;
        this.pricing = new StoreOrderBenefitPricing(benefits, cashSteps);
        this.members = members;
        this.orders = orders;
        this.holds = holds;
        this.json = json;
        this.writes = new TransactionTemplate(manager);
        this.ttlSeconds = ttlSeconds;
    }

    // ------------------------------------------------------------------ 试算

    @Override
    public QuoteView create(Scope scope, QuoteCmd cmd) {
        return unscoped(() -> {
            var held = held(scope, cmd);
            // 挂单的行不带单价 = 按门店现价重算，不用挂单时的价
            var sent = held == null ? cmd.lines() : held.lines().stream().map(l -> new LineCmd(OrdItem.LINE_SKU,
                    l.skuNo(), l.quantity(), null, null, null, null)).toList();
            int n = sent.size();
            var snapshots = snapshots(scope, sent.stream().filter(l -> OrdItem.LINE_SKU.equals(l.kind()))
                    .map(LineCmd::skuNo).distinct().toList());
            long[] unit = new long[n];
            long[] amounts = new long[n];
            var skus = new SkuSnapshot[n];
            var tagged = new boolean[n];
            var cart = new ArrayList<OrderBenefitPort.Line>(n);
            for (int i = 0; i < n; i++) {
                var line = sent.get(i);
                if (OrdItem.LINE_SKU.equals(line.kind())) {
                    var sku = skus[i] = snapshots.get(line.skuNo());
                    if (!StoreOrderServiceImpl.sellsHere(scope, sku)) throw BizException.of(ErrorCode.NOT_FOUND);
                    // 从标价开始，限时特价由会员营销减；端上送来的是特价后的价，也是没改过价
                    tagged[i] = line.unitPriceMinor() == null || line.unitPriceMinor() == sku.price()
                            || line.unitPriceMinor() == sku.listPrice();
                    unit[i] = tagged[i] ? sku.listPrice() : line.unitPriceMinor();
                    if (!tagged[i] && !scope.mayReprice())
                        throw StoreOrderServiceImpl.forbidden(BizPerms.ORDER_REPRICE);
                } else {
                    unit[i] = line.unitPriceMinor();
                }
                amounts[i] = Math.multiplyExact(unit[i], (long) line.quantity());
                // 与建单主干交给营销的行同形：自订行货号为空串，不参与任何活动
                cart.add(new OrderBenefitPort.Line(skus[i] == null ? "" : skus[i].goodsNo(),
                        skus[i] == null ? null : skus[i].categoryNo(), line.quantity(), amounts[i], tagged[i],
                        skus[i] != null && !tagged[i]));
            }
            // 停售、限量不够的不出报价，问的是建单时的同一处。这个单号已经建过单的不问：建单只会回那一单，限量可能正是它占掉的
            if (!placed(scope, cmd.clientOrderNo())) {
                saleRestrictions.requireSellable(scope.storeNo(), IntStream.range(0, n).filter(i -> skus[i] != null)
                        .mapToObj(i -> new SaleRestrictionPort.Line(skus[i].skuNo(), skus[i].title(),
                                sent.get(i).quantity())).toList());
            }
            String userNo = cmd.memberNo() == null ? null
                    : members.userOf(TENANT, scope.entityNo(), scope.storeNo(), cmd.memberNo());
            var priced = pricing.counter(scope, new Buyer(cmd.memberNo(), userNo), cmd.currency(), cart,
                    new StoreOrderBenefitPricing.Choice(cmd.activityMode(), cmd.activityNos(), cmd.couponNo()),
                    (base, step) -> manual(scope, cmd.manual(), base, step));
            LEAST.require(priced.receivableMinor(), cmd.currency());
            long[] payable = priced.payable();
            var lines = new ArrayList<LineView>(n);
            for (int i = 0; i < n; i++) {
                var line = sent.get(i);
                lines.add(new LineView(i + 1, line.kind(), line.skuNo(), skus[i] == null ? line.name() : skus[i].title(),
                        line.quantity(), skus[i] == null ? null : skus[i].listPrice(), unit[i], amounts[i],
                        amounts[i] - payable[i], payable[i], line.taxType(), line.storeItemNo(),
                        held == null ? null : heldPrice(held.lines().get(i).unitPriceMinor(), skus[i])));
            }
            var body = new Body(cmd.memberNo(), lines, priced.discounts(), priced.unavailable(),
                    held == null ? null : held.claim(), priced.itemLines(), priced.memberPrice());
            String snapshot = json.writeValueAsString(body);

            var row = StoreOrderBenefitPricing.row(scope, StoreOrderValues.Caller.RETAIL, userNo, cmd.clientOrderNo(),
                    cmd.currency(), priced, snapshot, ttlSeconds);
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

    /** 这个端上单号已经按报价建成过门店订单（建单的回应没收到，报价过期后又来试算） */
    private boolean placed(Scope scope, String clientOrderNo) {
        return quotes.selectCount(counter(new QueryWrapper<OrdPriceQuote>(), scope).eq("source_no", clientOrderNo)
                .eq("status", PriceQuoteStatus.CONSUMED)) > 0;
    }

    /** 挂单记的是当时的成交价。它就是现在的特价时按标价给：价没有变，不能让收银员看到「挂单后改过价」 */
    private static long heldPrice(long unitPriceMinor, SkuSnapshot sku) {
        return unitPriceMinor == sku.price() ? sku.listPrice() : unitPriceMinor;
    }

    private PosHoldService.Claimed held(Scope scope, QuoteCmd cmd) {
        return cmd.hold() == null ? null : holds.claimed(
                new Counter(scope.entityNo(), scope.storeNo(), scope.operatorNo()), cmd.hold().holdNo(),
                cmd.hold().token(), cmd.currency());
    }

    /** 整单人工优惠：在活动与券之后的金额上算。 */
    private static List<DiscountView> manual(Scope scope, ManualCmd manual, long base, long step) {
        if (manual == null) return List.of();
        if (!scope.mayReprice()) throw StoreOrderServiceImpl.forbidden(BizPerms.ORDER_REPRICE);
        return List.of(StoreOrderBenefitPricing.reprice(manual.kind(), manual.amountMinor(), manual.payableRateBp(),
                manual.reason(), base, step));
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
                : UtcTime.nowTruncatedToMillis().isBefore(row.getExpiresAt()) ? PriceQuoteStatus.READY
                : PriceQuoteStatus.EXPIRED;
        long discount = row.getActivityDiscountMinor() + row.getCouponDiscountMinor() + row.getManualDiscountMinor();
        return new QuoteView(row.getQuoteNo(), status, row.getExpiresAt().toInstant(ZoneOffset.UTC).toString(),
                QuoteConfirmationDigest.of(row.getQuoteNo(), row.getEconomicsHash(), row.getExpiresAt()),
                row.getCurrency(), row.getSourceNo(), body.memberNo(), body.lines(), body.discounts(),
                body.unavailable(), new Totals(row.getGoodsMinor(), discount, row.getReceivableMinor()),
                row.getRetainedRef(), body.hold() == null ? null : body.hold().holdNo());
    }

    // ------------------------------------------------------------------ 带报价号建单

    @Override
    public StoreSaleView createOrder(Scope scope, OrderCmd cmd) {
        var row = unscoped(() -> require(scope, cmd.quoteNo()));
        if (!row.getSourceNo().equals(cmd.clientOrderNo())) throw BizException.of(ErrorCode.CONFLICT);
        // 这张报价已经建过单（重送、断网后重试）：回那一单
        if (PriceQuoteStatus.CONSUMED.equals(row.getStatus())) return orders.get(scope, row.getRetainedRef());
        if (!PriceQuoteStatus.ACTIVE.equals(row.getStatus())
                || !UtcTime.nowTruncatedToMillis().isBefore(row.getExpiresAt())
                || !QuoteConfirmationDigest.of(row.getQuoteNo(), row.getEconomicsHash(), row.getExpiresAt())
                        .equals(cmd.confirmationDigest())) throw BizException.of(ErrorCode.CHECKOUT_QUOTE_STALE);
        var body = json.readValue(row.getResultSnapshot(), Body.class);
        if (!sameLines(body.lines(), cmd.lines())) throw BizException.of(ErrorCode.CHECKOUT_QUOTE_STALE);
        // 报价之后门店改了标价：不按旧价卖，也不悄悄换成新价，让收银员重新试算。特价变没变由占名额那一步认
        var snapshots = unscoped(() -> snapshots(scope, body.lines().stream()
                .filter(l -> OrdItem.LINE_SKU.equals(l.kind())).map(LineView::skuNo).distinct().toList()));
        for (var line : body.lines()) {
            if (!OrdItem.LINE_SKU.equals(line.kind())) continue;
            var sku = snapshots.get(line.skuNo());
            if (!StoreOrderServiceImpl.sellsHere(scope, sku) || sku.listPrice() != line.listPriceMinor())
                throw BizException.of(ErrorCode.PRICE_CHANGED);
        }
        // 挂单是第一次建单，不会是「保留原单，另开新单」的那张新单
        if (body.hold() != null && cmd.replacesStoreOrderNo() != null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var order = new CreateCmd(cmd.idempotencyKey(), cmd.clientOrderNo(), CHANNEL,
                row.getCurrency(), body.lines().stream().map(l -> new StoreOrderService.LineCmd(l.kind(), l.skuNo(),
                        l.quantity(), l.unitPriceMinor(), l.name(), l.taxType(), l.storeItemNo())).toList(),
                StoreOrderBenefitPricing.adjustments(body.discounts()), cmd.buyer(), cmd.invoiceTiming(),
                StoreOrderBenefitPricing.FACTS_VERSION, body.memberNo(),
                cmd.replacesStoreOrderNo(), StoreOrderService.Source.RETAIL, cmd.remark(),
                StoreOrderBenefitPricing.quoted(row.getQuoteNo(), body.discounts(), body.itemLines(),
                        body.memberPrice()));
        return body.hold() == null ? orders.create(scope, order) : holds.order(scope, body.hold(), order);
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

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
