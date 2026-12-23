package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.CheckoutResult;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.CouponResult;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Funder;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.StoreResult;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.Allocation;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.OnlineQuote;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.QuoteLine;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.Kind;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.LineKind;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.Status;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 线上一次提交落的报价（TDD-试算与报价统一 §4.5、§6.8）：一张门店订单一套，建单时落、直接是已用状态。
 * 与订单同一个事务，不会有没人用的报价。
 */
@Component
class OnlineSaleQuote {
    private final PosActivitySaleMapper facts;
    private final CashSteps cashSteps;

    OnlineSaleQuote(PosActivitySaleMapper facts, CashSteps cashSteps) {
        this.facts = facts;
        this.cashSteps = cashSteps;
    }

    /** @param lines 付钱的行，与算价时同序；赠品不在里面 */
    record Placed(OrdSubOrder order, List<OrdItem> lines) {}

    /**
     * @param used        占到的，与几张单同序；每张里先活动、后券
     * @param priceDigest 顾客看到的价的摘要，几张单同一个
     */
    void record(List<Placed> placed, CheckoutResult result, List<List<Occupied>> used, String priceDigest) {
        DataScopeContext.executeWithoutScope(() -> {
            for (int s = 0; s < placed.size(); s++) {
                record(placed.get(s), result.stores().get(s), result.coupon(), used.get(s), priceDigest);
            }
        });
    }

    private void record(Placed placed, StoreResult priced, CouponResult usedCoupon, List<Occupied> used,
                        String priceDigest) {
        var order = placed.order();
        var lines = placed.lines();
        String tenant = order.getTenantNo() == null ? "MAIN" : order.getTenantNo();
        String subNo = order.getStoreOrderNo();
        String quoteNo = BizKey.next("PQ");
        long[] activity = new long[lines.size()];
        for (var item : priced.granted()) {
            for (int i = 0; i < activity.length; i++) activity[i] += item.applied().lineMinor().get(i);
        }
        long activityMinor = java.util.Arrays.stream(activity).sum();
        long couponMinor = priced.couponMinor().stream().mapToLong(Long::longValue).sum();
        facts.insertOnlineQuote(new OnlineQuote(tenant, quoteNo, order.getPayGroupNo(), subNo, order.getEntityNo(),
                order.getStoreNo(), order.getCaller(), order.getUserNo(), order.getCurrency(), order.getGoodsAmount(),
                activityMinor, couponMinor, order.getFreightAmount(), order.getPayAmount(), priceDigest));
        String[] quoteLines = new String[lines.size()];
        for (int i = 0; i < quoteLines.length; i++) {
            var item = lines.get(i);
            String sourceLineNo = BizKey.next("OL");
            quoteLines[i] = BizKey.next("QL");
            PosSaleQuote.requireLinked(facts.linkLine(tenant, subNo, item.getId(), sourceLineNo));
            facts.insertQuoteLine(new QuoteLine(tenant, quoteNo, quoteLines[i], sourceLineNo,
                    CheckoutDigests.hash(sourceLineNo), i, item.getGoodsNo(), item.getSkuNo(), item.getTitle(),
                    item.getTaxClass(), item.getQty(), item.getPrice(), item.getAmount(), activity[i],
                    priced.couponMinor().get(i), 0, item.getPaidShareMinor()));
        }
        if (order.getFreightAmount() > 0) freightLine(order, tenant, quoteNo, lines.size());
        var allocations = new Allocations(order, tenant, quoteNo, quoteLines, cashSteps.of(order.getCurrency()));
        for (int n = 0; n < used.size(); n++) {
            var kind = used.get(n).kind();
            boolean coupon = kind == OrderBenefitPort.Kind.COUPON;
            long total = used.get(n).lineMinor().stream().mapToLong(Long::longValue).sum();
            long platformMinor = !coupon ? priced.granted().get(n).platformMinor()
                    : usedCoupon.funder() == Funder.PLATFORM ? total : 0;
            String name = QuotedDiscounts.name(coupon ? usedCoupon.title() : priced.granted().get(n).applied().name());
            if (kind == OrderBenefitPort.Kind.MEMBER_PRICE) allocations.memberPrice(used.get(n), name);
            else allocations.add(coupon ? Kind.COUPON : Kind.ACTIVITY, used.get(n), name, total, platformMinor);
        }
        PosSaleQuote.requireLinked(facts.linkOnlineQuote(tenant, subNo, order.getPayGroupNo(), quoteNo));
    }

    /** 这张单的优惠，按算的先后；没有报价、分摊说不全的是空表 */
    List<OrderVO.DiscountLine> discountLines(OrdSubOrder order) {
        return QuotedDiscounts.of(facts, order);
    }

    /** 这张单的会员价；没有为空 */
    OrderVO.DiscountLine memberPrice(OrdSubOrder order) {
        var shares = DataScopeContext.executeWithoutScope(() -> facts.memberPrices(
                order.getTenantNo() == null ? "MAIN" : order.getTenantNo(), order.getStoreOrderNo()));
        return shares.isEmpty() ? null : new OrderVO.DiscountLine(OrderVO.DiscountLine.MEMBER_PRICE,
                shares.getFirst().name(), shares.stream().mapToLong(s -> s.amountMinor()).sum(), Funder.MERCHANT.name());
    }

    /** 付清：占的活动与券算用掉了。没有报价的单不动 */
    void paid(OrdSubOrder order) {
        decide(order, Status.COMMITTED);
    }

    void cancelled(OrdSubOrder order) {
        decide(order, Status.CANCELLED);
    }

    private void decide(OrdSubOrder order, String status) {
        DataScopeContext.executeWithoutScope(() -> facts.decideOnlineAllocations(
                order.getTenantNo() == null ? "MAIN" : order.getTenantNo(), order.getStoreOrderNo(), status));
    }

    /** 配送费自己一行：各行的应收加起来才等于头 */
    private void freightLine(OrdSubOrder order, String tenant, String quoteNo, int sort) {
        String sourceLineNo = BizKey.next("OL");
        long fee = order.getFreightAmount();
        facts.insertQuoteLine(new QuoteLine(tenant, quoteNo, BizKey.next("QL"), sourceLineNo,
                CheckoutDigests.hash(sourceLineNo), sort, "", "", "", null, 1, fee, 0, 0, 0, 0, fee, LineKind.FREIGHT, fee));
    }

    /** 一笔优惠平台与商家都出钱时记成两条，各记各的；次序号每条不同 */
    private final class Allocations {
        private final OrdSubOrder order;
        private final String tenant;
        private final String quoteNo;
        private final String[] quoteLines;
        private final long step;
        private int next;

        private Allocations(OrdSubOrder order, String tenant, String quoteNo, String[] quoteLines, long step) {
            this.order = order;
            this.tenant = tenant;
            this.quoteNo = quoteNo;
            this.quoteLines = quoteLines;
            this.step = step;
        }

        private void add(String kind, Occupied used, String name, long total, long platformMinor) {
            long[] line = used.lineMinor().stream().mapToLong(Long::longValue).toArray();
            long[] platform = LineShares.allocate(platformMinor, line, step);
            for (int i = 0; i < line.length; i++) line[i] -= platform[i];
            if (platformMinor > 0) insert(kind, Status.APPLIED, Funder.PLATFORM, used, platform, name);
            if (platformMinor < total) insert(kind, Status.APPLIED, Funder.MERCHANT, used, line, name);
        }

        private void memberPrice(Occupied used, String name) {
            insert(Kind.MEMBER_PRICE, null, Funder.MERCHANT, used,
                    used.lineMinor().stream().mapToLong(Long::longValue).toArray(), name);
        }

        private void insert(String kind, String status, Funder owner, Occupied used, long[] minor, String name) {
            int order = next++;
            for (int i = 0; i < minor.length; i++) {
                if (minor[i] == 0) continue;
                facts.insertAllocation(new Allocation(tenant, BizKey.next("QA"), quoteNo, quoteLines[i],
                        this.order.getPayGroupNo(), this.order.getStoreOrderNo(), kind, status, order, used.useNo(),
                        used.benefitNo(), PosSaleQuote.ruleVersion(used.versionNo()), used.versionNo(),
                        used.basisMinor().get(i), minor[i], this.order.getCurrency(), this.order.getUserNo(), owner.name(), name, null));
            }
        }
    }
}
