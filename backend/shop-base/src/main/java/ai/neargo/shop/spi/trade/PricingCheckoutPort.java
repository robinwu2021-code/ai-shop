package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

import java.math.BigDecimal;
import java.util.List;

/**
 * Consumer-safe calculated prices. No owner receipts, credentials or internal snapshots are
 * exposed.
 */
public interface PricingCheckoutPort {
    /**
     * 这一单用哪些优惠（零售-先付单用活动券与整单折扣 §3）。活动可以跟券或整单折扣一起用；券与整单折扣二选一。
     *
     * @param couponNos  至多一张，要有会员或已登录的顾客
     * @param activities 空 = 不用活动
     * @param memberNo   店员报价时顾客的会员号；顾客自己报价不能带
     * @param manual     店员给的整单折扣；顾客自己报价不能带
     */
    public record Selection(List<String> couponNos, String storedValueAccountNo, Long pointsToUse,
            @JsonInclude(Include.NON_NULL) Activities activities, @JsonInclude(Include.NON_NULL) String memberNo,
            @JsonInclude(Include.NON_NULL) Manual manual) {
        public Selection {
            couponNos = couponNos == null ? List.of() : List.copyOf(couponNos);
        }

        public Selection(List<String> couponNos, String storedValueAccountNo, Long pointsToUse) {
            this(couponNos, storedValueAccountNo, pointsToUse, null, null, null);
        }

        public static Selection none() {
            return new Selection(List.of(), null, null);
        }
    }

    /**
     * @param mode 与 {@link IndustryStoreOrderPort.Benefit#activityMode} 同义：{@code AUTO} 自动带出 / {@code EXPLICIT}
     *             只用点名的 / {@code NONE} 不用；空 = 点了名按点名，没点就不用
     */
    public record Activities(String mode, List<String> activityNos) {
        public Activities {
            activityNos = activityNos == null ? List.of() : List.copyOf(activityNos);
        }
    }

    /** 与 {@link IndustryStoreOrderPort.Manual} 同义，形状不对同样拒绝 */
    @JsonInclude(Include.NON_NULL)
    public record Manual(String kind, Long amountMinor, Integer payableRateBp, String reason) {
        public Manual {
            new IndustryStoreOrderPort.Manual(kind, amountMinor, payableRateBp, reason);
        }
    }

    public record TotalsVO(
            long goodsMinor,
            long discountMinor,
            long netMinor,
            long taxMinor,
            long receivableMinor,
            long remainingDueMinor,
            @JsonInclude(Include.NON_NULL) Long feeMinor) {
        public TotalsVO(long goods, long discount, long net, long tax, long due, long remaining) {
            this(goods, discount, net, tax, due, remaining, null);
        }
    }

    public record LineVO(
            String sourceLineNo,
            String componentRef,
            String invoiceLineRef,
            String kind,
            String goodsNo,
            String skuNo,
            BigDecimal quantityStart,
            BigDecimal quantityEnd,
            long goodsMinor,
            long netMinor,
            long taxMinor,
            long receivableMinor,
            @JsonInclude(Include.NON_NULL) Long feeMinor,
            /** 报价行号：T1 开单的 {@code quoteLineRef}（TDD-T0报价接主干开单 §2.1）。 */
            @JsonInclude(Include.NON_NULL) String quoteLineNo) {
        public LineVO(
                String source,
                String component,
                String invoice,
                String kind,
                String goods,
                String sku,
                BigDecimal from,
                BigDecimal to,
                long amount,
                long net,
                long tax,
                long due,
                Long fee) {
            this(source, component, invoice, kind, goods, sku, from, to, amount, net, tax, due, fee, null);
        }

        public LineVO(
                String source,
                String component,
                String invoice,
                String kind,
                String goods,
                String sku,
                BigDecimal from,
                BigDecimal to,
                long amount,
                long net,
                long tax,
                long due) {
            this(
                    source, component, invoice, kind, goods, sku, from, to, amount, net, tax, due,
                    null);
        }
    }

    /**
     * @param discounts 减了哪几项，取值与整桌结帐返回的相同；请求带了优惠才有，没减成是空表
     * @param manual    店员给的整单折扣，原样带回：下单时凭它判断要不要授权，不能看 {@code discounts} ——
     *                  标价带零头时抹掉的「取整」也记成 {@code MANUAL}
     */
    public record QuoteVO(
            String quoteNo,
            String status,
            String expiresAt,
            long sourceVersion,
            String sourceHash,
            String currency,
            List<LineVO> lines,
            TotalsVO totals,
            String confirmationDigest,
            @JsonInclude(Include.NON_NULL) List<IndustryStoreOrderPort.Discount> discounts,
            @JsonInclude(Include.NON_NULL) Manual manual) {
        public QuoteVO {
            lines = List.copyOf(lines);
            discounts = discounts == null ? null : List.copyOf(discounts);
        }

        public QuoteVO(String quoteNo, String status, String expiresAt, long sourceVersion, String sourceHash,
                String currency, List<LineVO> lines, TotalsVO totals, String confirmationDigest) {
            this(quoteNo, status, expiresAt, sourceVersion, sourceHash, currency, lines, totals, confirmationDigest,
                    null, null);
        }
    }

    /**
     * 这家门店能不能用这个来源试算：来源已登记，且门店有唯一一份启用的定价配置（TDD-美业与零售隔离 §2.1）。
     * 只看配置，不代表这次试算一定成功；行业据此决定走试算还是门店现价。
     */
    default boolean configured(Scope scope, String sourceSystem) {
        return false;
    }

    QuoteVO quoteStaff(
            Scope scope, String actorNo, PricingSourceRef source, Selection selection, String key);

    QuoteVO quoteCustomer(
            PricingSourceRef source, Credentials credentials, Selection selection, String key);

    QuoteVO getStaff(Scope scope, String actorNo, PricingSourceRef source, String quoteNo);

    QuoteVO getCustomer(PricingSourceRef source, Credentials credentials, String quoteNo);

    QuoteVO revalidateStaff(
            Scope scope, String actorNo, PricingSourceRef source, String quoteNo, String digest);

    QuoteVO revalidateCustomer(
            PricingSourceRef source, Credentials credentials, String quoteNo, String digest);
}
