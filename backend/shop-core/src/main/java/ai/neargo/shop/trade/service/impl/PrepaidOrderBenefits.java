package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Cart;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Pick;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Benefits;
import ai.neargo.shop.trade.entity.OrdPriceQuoteAllocation;
import ai.neargo.shop.trade.entity.OrdPriceQuoteLine;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.Allocation;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteAllocationMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteLineMapper;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.Kind;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.Owner;
import ai.neargo.shop.trade.policy.PriceQuoteAllocationCodes.Status;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * 先付单建单时占用报价里选的优惠，并记在那张报价下面（零售-先付单用活动券与整单折扣 §4）。
 * 报价时的分摊只分活动、券、人工三项；占用之后换成一项优惠一条，订单页、付清与取消才认得。
 */
@Component
public class PrepaidOrderBenefits {
    private final OrderBenefitPort benefits;
    private final PosActivitySaleMapper facts;
    private final PriceQuoteLineMapper quoteLines;
    private final PriceQuoteAllocationMapper allocations;
    private final CashSteps cashSteps;

    public PrepaidOrderBenefits(OrderBenefitPort benefits, PosActivitySaleMapper facts, PriceQuoteLineMapper quoteLines,
            PriceQuoteAllocationMapper allocations, CashSteps cashSteps) {
        this.benefits = benefits;
        this.facts = facts;
        this.quoteLines = quoteLines;
        this.allocations = allocations;
        this.cashSteps = cashSteps;
    }

    /**
     * 在建单事务里、订单与行都写进去之后调。占不到就拒绝，整单回滚；事务没提交成，占用会自己放开。
     *
     * @param units            报价的收费行，次序不变
     * @param manualApprovedBy 整单折扣是谁授权的，记在那一条的凭据里
     */
    void occupy(OrdSubOrder order, String quoteNo, Benefits chosen, List<PricingUnit> units,
            Map<String, String> categories, String manualApprovedBy) {
        if (chosen.discounts() == null || chosen.discounts().isEmpty()) return;
        var picks = new ArrayList<Pick>();
        for (var discount : chosen.discounts()) {
            switch (discount.kind()) {
                case CounterQuoteService.DISCOUNT_ACTIVITY -> picks.add(Pick.activity(discount.refNo(),
                        discount.amountMinor(), chosen.itemLines().get(discount.refNo())));
                case CounterQuoteService.DISCOUNT_MEMBER_PRICE -> picks.add(Pick.memberPrice(chosen.memberPrice()));
                case CounterQuoteService.DISCOUNT_COUPON ->
                        picks.add(Pick.coupon(discount.refNo(), discount.amountMinor()));
                default -> { } // 整单折扣没有名额可占
            }
        }
        var used = picks.isEmpty() ? List.<Occupied>of() : benefits.occupy(order.getStoreOrderNo(),
                new Cart(order.getTenantNo(), order.getEntityNo(), order.getStoreNo(), chosen.userNo(),
                        order.getCurrency(), PrepaidBenefits.cart(units, categories)), picks);
        new Recording(order, quoteNo, chosen, manualApprovedBy).write(used);
        PosSaleQuote.requireLinked(facts.linkOnlineQuote(order.getTenantNo(), order.getStoreOrderNo(),
                order.getPayGroupNo(), quoteNo));
    }

    private final class Recording {
        private final OrdSubOrder order;
        private final String quoteNo;
        private final Benefits chosen;
        private final String approvedBy;
        private final List<OrdPriceQuoteLine> lines;
        private int next;

        private Recording(OrdSubOrder order, String quoteNo, Benefits chosen, String approvedBy) {
            this.order = order;
            this.quoteNo = quoteNo;
            this.chosen = chosen;
            this.approvedBy = approvedBy;
            this.lines = quoteLines.selectList(Wrappers.<OrdPriceQuoteLine>lambdaQuery()
                    .eq(OrdPriceQuoteLine::getTenantNo, order.getTenantNo()).eq(OrdPriceQuoteLine::getQuoteNo, quoteNo)
                    .orderByAsc(OrdPriceQuoteLine::getSortOrder));
        }

        private void write(List<Occupied> used) {
            allocations.delete(Wrappers.<OrdPriceQuoteAllocation>lambdaQuery()
                    .eq(OrdPriceQuoteAllocation::getTenantNo, order.getTenantNo())
                    .eq(OrdPriceQuoteAllocation::getQuoteNo, quoteNo));
            for (var item : used) {
                if (!item.kind().beforeCoupon()) continue;
                boolean memberPrice = item.kind() == OrderBenefitPort.Kind.MEMBER_PRICE;
                insert(memberPrice ? Kind.MEMBER_PRICE : Kind.ACTIVITY, memberPrice ? null : Status.APPLIED, item,
                        unboxed(item.basisMinor()), unboxed(item.lineMinor()), name(item), null);
            }
            long[] left = lines.stream().mapToLong(l -> l.getGoodsMinor() - l.getActivityDiscountMinor()).toArray();
            long[] coupon = lines.stream().mapToLong(OrdPriceQuoteLine::getCouponDiscountMinor).toArray();
            for (var item : used) {
                if (!item.kind().beforeCoupon())
                    insert(Kind.COUPON, Status.APPLIED, item, left, coupon, name(item), null);
            }
            for (int i = 0; i < left.length; i++) left[i] -= coupon[i];
            var asked = chosen.discounts().stream().filter(d -> CounterQuoteService.DISCOUNT_MANUAL.equals(d.kind()))
                    .map(d -> new AdjustmentCmd(StoreOrderService.ADJUSTMENT_DISCOUNT, d.name(), -d.amountMinor()))
                    .toList();
            long[] manual = lines.stream().mapToLong(OrdPriceQuoteLine::getManualDiscountMinor).toArray();
            for (var item : PosSaleQuote.manualItems(manual, asked, cashSteps.of(order.getCurrency()))) {
                insert(Kind.MANUAL, null, null, left, item.lineMinor(), null, item.reason());
                for (int i = 0; i < left.length; i++) left[i] -= item.lineMinor()[i];
            }
        }

        private String name(Occupied item) {
            return chosen.discounts().stream().filter(d -> Objects.equals(d.refNo(), item.benefitNo())).findFirst()
                    .map(Discount::name).map(QuotedDiscounts::name).orElse(null);
        }

        /** @param item 占到的那一项；人工减额没有可占的，为空 */
        private void insert(String kind, String status, Occupied item, long[] basis, long[] minor, String name,
                String reason) {
            int step = next++;
            for (int i = 0; i < minor.length; i++) {
                if (minor[i] == 0) continue;
                facts.insertAllocation(new Allocation(order.getTenantNo(), BizKey.next("QA"), quoteNo,
                        lines.get(i).getQuoteLineNo(), order.getPayGroupNo(), order.getStoreOrderNo(), kind, status,
                        step, item == null ? null : item.useNo(), item == null ? null : item.benefitNo(),
                        item == null ? null : PosSaleQuote.ruleVersion(item.versionNo()),
                        item == null ? null : item.versionNo(), basis[i], minor[i], order.getCurrency(),
                        chosen.userNo(), Owner.MERCHANT, name, reason, item == null ? approvedBy : null));
            }
        }
    }

    private static long[] unboxed(List<Long> values) {
        return values.stream().mapToLong(Long::longValue).toArray();
    }
}
