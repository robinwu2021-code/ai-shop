package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Manual;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Quote;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.DiscountView;
import ai.neargo.shop.trade.service.CounterQuoteService.LineView;
import ai.neargo.shop.trade.service.IndustryBenefitOrderService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.LineCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Body;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Choice;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitPricing.Priced;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * 见 {@link IndustryBenefitOrderService}。
 *
 * <p>行业单用的是柜台报价同一张表、同一种来源（{@link CounterQuoteService#SOURCE_TYPE}），所以付清确认、取消放回、
 * 整单退完退回都由零售现有的代码认出并处理，这里没有第二套。
 */
@Service
public class IndustryBenefitOrderServiceImpl implements IndustryBenefitOrderService {
    private static final String TENANT = StoreOrderServiceImpl.TENANT;

    /**
     * @param userNo 买家：柜台会员，或行业代 H5 顾客下单给的；没有为空
     * @param order  建单要用的行：按门店现价的行业换成了标价，其余原样
     */
    private record Evaluated(String userNo, List<LineCmd> order, List<LineView> lines, Priced priced) {}

    private final PriceQuoteMapper quotes;
    private final GoodsQueryPort goods;
    private final StoreOrderBenefitPricing pricing;
    private final PosSaleMemberPort members;
    private final StoreOrderService orders;
    private final StoreOwnershipWritePort ownership;
    private final ObjectMapper json;
    private final long ttlSeconds;

    public IndustryBenefitOrderServiceImpl(PriceQuoteMapper quotes, GoodsQueryPort goods, OrderBenefitPort benefits,
            PosSaleMemberPort members, StoreOrderService orders, StoreOwnershipWritePort ownership,
            ObjectMapper json, CashSteps cashSteps,
            @Value("${shop.retail.counter.quote-ttl-seconds:300}") long ttlSeconds) {
        this.quotes = quotes;
        this.goods = goods;
        this.pricing = new StoreOrderBenefitPricing(benefits, cashSteps);
        this.members = members;
        this.orders = orders;
        this.ownership = ownership;
        this.json = json;
        this.ttlSeconds = ttlSeconds;
    }

    @Override
    public Quote quote(Scope scope, CreateCmd order, Benefit benefit) {
        var priced = unscoped(() -> evaluate(scope, order, benefit)).priced();
        return new Quote(priced.goodsMinor(), priced.receivableMinor(), priced.discounts().stream()
                .map(d -> new Discount(d.kind(), d.refNo(), d.name(), d.amountMinor())).toList());
    }

    @Override
    public StoreSaleView create(Scope scope, CreateCmd order, Benefit benefit) {
        String placed = unscoped(() -> placed(scope, order.clientOrderNo()));
        if (placed != null) return orders.get(scope, placed);
        try {
            return place(scope, order, benefit);
        } catch (BizException refused) {
            // 同一单号的另一次请求可能刚占了这张券、最后一个名额：等它的建单事务结束（同一把门店锁）再看一眼，
            // 建成了就是这一单；没有才是真的用不上
            String winner = unscoped(() -> ownership.withStoreLock(TENANT, scope.entityNo(), scope.storeNo(),
                    () -> placed(scope, order.clientOrderNo())));
            if (winner == null) throw refused;
            return orders.get(scope, winner);
        }
    }

    private StoreSaleView place(Scope scope, CreateCmd order, Benefit benefit) {
        var evaluated = unscoped(() -> evaluate(scope, order, benefit));
        var priced = evaluated.priced();
        if (benefit.expectedTotalMinor() != null && benefit.expectedTotalMinor() != priced.receivableMinor())
            throw BizException.of(ErrorCode.PRICE_CHANGED);
        String snapshot = json.writeValueAsString(new Body(order.memberNo(), evaluated.lines(), priced.discounts(),
                priced.unavailable(), null, priced.itemLines(), priced.memberPrice()));
        var row = StoreOrderBenefitPricing.row(scope, order.source().caller(), evaluated.userNo(),
                order.clientOrderNo(), order.currency(), priced, snapshot, ttlSeconds);
        // 不像柜台那样作废同单号的上一张：并发的两次请求会互相作废，两边都建不成
        unscoped(() -> quotes.insert(row));
        return orders.create(scope, new CreateCmd(order.idempotencyKey(), order.clientOrderNo(), order.channel(),
                order.currency(), evaluated.order(), StoreOrderBenefitPricing.adjustments(priced.discounts()),
                order.buyer(), order.invoiceTiming(), StoreOrderBenefitPricing.FACTS_VERSION, order.memberNo(),
                order.replacesStoreOrderNo(), order.source(), order.remark(),
                StoreOrderBenefitPricing.quoted(row.getQuoteNo(), priced.discounts(), priced.itemLines(),
                        priced.memberPrice())));
    }

    /** 这个单号已经建成的门店订单号；没有为空 */
    private String placed(Scope scope, String clientOrderNo) {
        var used = quotes.selectOne(new QueryWrapper<OrdPriceQuote>().eq("tenant_no", TENANT)
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .eq("source_type", CounterQuoteService.SOURCE_TYPE).eq("source_no", clientOrderNo)
                .eq("status", PriceQuoteStatus.CONSUMED).eq("deleted", 0).last("LIMIT 1"));
        return used == null ? null : used.getRetainedRef();
    }

    private Evaluated evaluate(Scope scope, CreateCmd order, Benefit benefit) {
        var policy = StoreOrderIndustryPolicy.of(order.source().caller())
                .orElseThrow(() -> BizException.of(ErrorCode.BAD_REQUEST));
        var skuNos = order.lines().stream().filter(l -> OrdItem.LINE_SKU.equals(l.kind())).map(LineCmd::skuNo)
                .distinct().toList();
        Map<String, SkuSnapshot> snapshots = skuNos.isEmpty() ? Map.of()
                : StoreOrderServiceImpl.snapshots(goods, scope, skuNos, policy.storePrice());
        var cart = new ArrayList<OrderBenefitPort.Line>();
        var sold = new ArrayList<LineCmd>();
        for (var sent : order.lines()) {
            var line = policy.storePrice() ? listed(sent, snapshots.get(sent.skuNo())) : sent;
            sold.add(line);
            var sku = line.skuNo() == null ? null : snapshots.get(line.skuNo());
            // 与建单主干同一口径：行业报价的单查不到货号照收、不参与按商品的活动；查到了却不是本店的，拒绝
            if (line.skuNo() != null && (sku != null || policy.storePrice())
                    && !StoreOrderServiceImpl.sellsHere(scope, sku)) throw BizException.of(ErrorCode.NOT_FOUND);
            cart.add(new OrderBenefitPort.Line(sku == null ? "" : sku.goodsNo(), sku == null ? null : sku.categoryNo(),
                    line.quantity(), line.amountMinor(), policy.storePrice() && atListPrice(line, sku), false,
                    StoreOrderIndustryPolicy.fee(order.source().caller(), line.kind())));
        }
        String userNo = order.memberNo() == null ? order.source().buyerUserNo()
                : members.requireUser(TENANT, scope.entityNo(), scope.storeNo(), order.memberNo());
        var priced = pricing.price(scope, userNo, order.currency(), cart, choice(benefit),
                (base, step) -> manual(order.adjustments(), benefit.manual(), base, step));
        // 优惠把一张有价的单减到 0：门店订单没有 0 元结清的入口，建出来付不清，先拒绝
        if (priced.receivableMinor() == 0 && !priced.discounts().isEmpty()
                && (benefit.manual() != null || priced.activityMinor() + priced.couponMinor() > 0))
            throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        var lines = new ArrayList<LineView>();
        for (int i = 0; i < cart.size(); i++) {
            var line = sold.get(i);
            var sku = line.skuNo() == null ? null : snapshots.get(line.skuNo());
            long payable = priced.payable()[i];
            lines.add(new LineView(i + 1, line.kind(), line.skuNo(), sku == null ? line.name() : sku.title(),
                    line.quantity(), sku == null ? null : sku.listPrice(), line.unitPriceMinor(), line.amountMinor(),
                    line.amountMinor() - payable, payable, line.taxType(), line.storeItemNo()));
        }
        return new Evaluated(userNo, sold, lines, priced);
    }

    /**
     * 按门店现价的行业（美业）送来的行金额是现价 × 件数，有限时特价时就是特价：换回标价，特价由会员营销减，与柜台一样。
     * 对不上现价的原样留着，建单时比价会拒绝。
     */
    private static LineCmd listed(LineCmd line, SkuSnapshot sku) {
        if (sku == null || sku.listPrice() == sku.price()
                || Math.multiplyExact(sku.price(), (long) line.quantity()) != line.amountMinor()) return line;
        return new LineCmd(line.kind(), line.skuNo(), line.quantity(), sku.listPrice(), line.name(), line.taxType(),
                line.storeItemNo(), line.sourceBatchNo(), Math.multiplyExact(sku.listPrice(), (long) line.quantity()));
    }

    private static boolean atListPrice(LineCmd line, SkuSnapshot sku) {
        return sku != null && Math.multiplyExact(sku.listPrice(), (long) line.quantity()) == line.amountMinor();
    }

    /** 没写怎么选活动：点了名按点名，没点名就是不用 —— 行业单不替店员自动带出 */
    private static Choice choice(Benefit benefit) {
        String mode = benefit.activityMode();
        if (mode == null) {
            boolean named = benefit.activityNos() != null && !benefit.activityNos().isEmpty();
            mode = named ? CounterQuoteService.ACTIVITY_EXPLICIT : CounterQuoteService.ACTIVITY_NONE;
        }
        return switch (mode) {
            case CounterQuoteService.ACTIVITY_AUTO, CounterQuoteService.ACTIVITY_EXPLICIT,
                    CounterQuoteService.ACTIVITY_NONE -> new Choice(mode, benefit.activityNos(), benefit.couponNo());
            default -> throw BizException.of(ErrorCode.BAD_REQUEST);
        };
    }

    /**
     * 店员改价，或行业自己的整单优惠（餐饮批次优惠、退菜差额）：排在活动和券之后，超过剩余金额就拒绝，不替它截断。
     * 店员改价只减商品，不减费用；行业自己的那一笔已经算好，可能含整桌的零头，只要不超过整单就收。
     */
    private static List<DiscountView> manual(List<AdjustmentCmd> adjustments, Manual manual, long base, long step) {
        if (manual != null) {
            if (!adjustments.isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
            var off = StoreOrderBenefitPricing.reprice(manual.kind(), manual.amountMinor(), manual.payableRateBp(),
                    manual.reason(), base, step);
            if (off.amountMinor() > base) throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
            return List.of(off);
        }
        return adjustments.stream().map(a -> new DiscountView(CounterQuoteService.DISCOUNT_MANUAL, null, a.name(),
                Math.negateExact(a.amountMinor()))).toList();
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
