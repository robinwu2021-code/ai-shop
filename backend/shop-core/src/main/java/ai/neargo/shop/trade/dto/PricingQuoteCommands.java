package ai.neargo.shop.trade.dto;

import ai.neargo.shop.common.pricing.BenefitSelection;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.PricingFacts;
import ai.neargo.shop.common.pricing.PricingPortion;
import ai.neargo.shop.common.pricing.PricingRuleFacts.UnitPolicy;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.MemberPrice;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Discount;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Selection;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Plan;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

import java.util.List;
import java.util.Map;

/**
 * Backend-only owner-admitted contracts. None is an HTTP request, customer VO, or debit
 * authorization.
 */
public final class PricingQuoteCommands {
    private PricingQuoteCommands() {}

    public record Context(
            String tenantNo, String entityNo, String storeNo, String subjectNo, String actorNo) {}

    public enum Phase {
        LIVE,
        FROZEN_UNPAID
    }

    public enum LineKind {
        GOODS,
        ADDON,
        BUNDLE_COMPONENT,
        FEE
    }

    public enum Kind {
        ACTIVITY_DISCOUNT,
        COUPON_DISCOUNT,
        MANUAL_DISCOUNT,
        POINTS_DISCOUNT,
        WAIVER,
        POINTS_CONSIDERATION,
        STORED_PLAN,
        OTHER_PLAN,
        CASH_PLAN
    }

    public record Amounts(
            long goodsMinor,
            long priceAdjustmentMinor,
            long activityDiscountMinor,
            long couponDiscountMinor,
            long manualDiscountMinor,
            long pointsDiscountMinor,
            long waiverMinor,
            long feeMinor,
            long netMinor,
            long taxMinor,
            long receivableMinor,
            long considerationOffsetMinor) {}

    public record Funding(
            long storedPlannedMinor,
            long otherPlannedMinor,
            long cashDueMinor,
            Long cashTenderMinor) {}

    public record Intent(BenefitSelection selection, Funding funding) {}

    public record Line(
            PricingUnit source,
            String parentSourceLineNo,
            LineKind kind,
            TaxClass taxClass,
            Amounts amounts,
            long invoiceBaseMinor,
            UnitPolicy eligibility) {}

    public record Funder(String funderRef, long amountMinor) {}

    public record Allocation(
            PricingPortion portion,
            Kind kind,
            int stepOrder,
            String benefitRef,
            String owner,
            String ownerQuoteRef,
            String applicationRef,
            String ruleNo,
            String ruleVersion,
            long basisMinor,
            long amountMinor,
            Integer payableRateBp,
            String algorithmVersion,
            List<Funder> funders) {
        public Allocation {
            funders = funders == null ? null : List.copyOf(funders);
        }
    }

    /**
     * 这张报价选了什么优惠、减成什么样（零售-先付单用活动券与整单折扣）。建单按它占用，所以要冻结。
     *
     * @param userNo      按谁算的；散客为空
     * @param discounts   只带会员号、没有选优惠时为空
     * @param itemLines   单品活动减在哪几行（报价行的次序）
     * @param memberPrice 会员价；没有为空
     */
    @JsonInclude(Include.NON_NULL)
    public record Benefits(
            Selection selection,
            String userNo,
            List<Discount> discounts,
            Map<String, List<Integer>> itemLines,
            MemberPrice memberPrice) {}

    public record SaveReq(
            PricingSourceRef source,
            String industry,
            String channel,
            Phase phase,
            String storeRevisionNo,
            String templateRevisionNo,
            String engineSpecVersion,
            PricingFacts facts,
            MerchantTaxSnapshot tax,
            Intent intent,
            List<Line> lines,
            List<Allocation> allocations,
            int lifetimeSeconds,
            String orchestrationHash,
            @JsonInclude(Include.NON_NULL) Plan feePlan,
            @JsonInclude(Include.NON_NULL) Benefits benefits) {
        public SaveReq(
                PricingSourceRef source,
                String industry,
                String channel,
                Phase phase,
                String storeRevisionNo,
                String templateRevisionNo,
                String engineSpecVersion,
                PricingFacts facts,
                MerchantTaxSnapshot tax,
                Intent intent,
                List<Line> lines,
                List<Allocation> allocations,
                int lifetimeSeconds,
                String orchestrationHash,
                Plan feePlan) {
            this(
                    source,
                    industry,
                    channel,
                    phase,
                    storeRevisionNo,
                    templateRevisionNo,
                    engineSpecVersion,
                    facts,
                    tax,
                    intent,
                    lines,
                    allocations,
                    lifetimeSeconds,
                    orchestrationHash,
                    feePlan,
                    null);
        }

        public SaveReq(
                PricingSourceRef source,
                String industry,
                String channel,
                Phase phase,
                String storeRevisionNo,
                String templateRevisionNo,
                String engineSpecVersion,
                PricingFacts facts,
                MerchantTaxSnapshot tax,
                Intent intent,
                List<Line> lines,
                List<Allocation> allocations,
                int lifetimeSeconds,
                String orchestrationHash) {
            this(
                    source,
                    industry,
                    channel,
                    phase,
                    storeRevisionNo,
                    templateRevisionNo,
                    engineSpecVersion,
                    facts,
                    tax,
                    intent,
                    lines,
                    allocations,
                    lifetimeSeconds,
                    orchestrationHash,
                    null);
        }

        public SaveReq(
                PricingSourceRef source,
                String industry,
                String channel,
                Phase phase,
                String storeRevisionNo,
                String templateRevisionNo,
                String engineSpecVersion,
                PricingFacts facts,
                MerchantTaxSnapshot tax,
                Intent intent,
                List<Line> lines,
                List<Allocation> allocations,
                int lifetimeSeconds) {
            this(
                    source,
                    industry,
                    channel,
                    phase,
                    storeRevisionNo,
                    templateRevisionNo,
                    engineSpecVersion,
                    facts,
                    tax,
                    intent,
                    lines,
                    allocations,
                    lifetimeSeconds,
                    null);
        }

        public SaveReq {
            lines = lines == null ? null : List.copyOf(lines);
            allocations = allocations == null ? null : List.copyOf(allocations);
        }
    }

    /** Full internal evidence, deliberately not returned by a consumer controller. */
    public record QuoteVO(
            String quoteNo,
            String status,
            String expiresAt,
            String factsHash,
            String requestHash,
            String economicsHash,
            String factsSnapshot,
            String configSnapshot,
            String planSnapshot,
            String resultSnapshot,
            String retainedRef,
            Map<String, String> lineNos) {
        /** {@code lineNos}：报价行号，键见 {@link #lineKey}。 */
        public QuoteVO {
            lineNos = lineNos == null ? Map.of() : Map.copyOf(lineNos);
        }

        public QuoteVO(String quoteNo, String status, String expiresAt, String factsHash, String requestHash,
                String economicsHash, String factsSnapshot, String configSnapshot, String planSnapshot,
                String resultSnapshot, String retainedRef) {
            this(quoteNo, status, expiresAt, factsHash, requestHash, economicsHash, factsSnapshot, configSnapshot,
                    planSnapshot, resultSnapshot, retainedRef, Map.of());
        }

        /** 报价行的定位键：来源行号、组件、数量区间起点（与 {@code ord_price_quote_line} 同一组列）。 */
        public static String lineKey(String sourceLineNo, String componentRef, java.math.BigDecimal quantityStart) {
            return sourceLineNo + "|" + (componentRef == null ? "" : componentRef) + "|"
                    + (quantityStart == null ? "" : quantityStart.stripTrailingZeros().toPlainString());
        }
    }

    public record Receipt(String quoteNo) {}
}
