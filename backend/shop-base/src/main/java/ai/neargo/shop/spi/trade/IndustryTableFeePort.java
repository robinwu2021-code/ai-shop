package ai.neargo.shop.spi.trade;

import ai.neargo.shop.common.pricing.TaxClass;
import java.math.BigDecimal;
import java.util.List;

/**
 * 整桌附加费（零售-整桌附加费只读接口）：餐饮先吃后付结帐时，按这桌退后剩下的菜算一次服务费、茶位费、低消差额。
 * 只读、只算：不记累计，每次都从零算整桌，同样的输入得到同样的结果。哪些菜归这桌、几个人、挂了哪些附加费由行业给。
 *
 * <p>嵌入部署直接调核心；餐饮独立部署经 {@link IndustryTableFeeInternalApi}。
 */
public interface IndustryTableFeePort {

    /**
     * 规则查不到回 {@code NOT_FOUND}；给了版本却不是现行的、种类、币种或单位对不上回 {@code CONFLICT}，不能当成不收。
     * 停用的规则与免收的一样，金额是 0。
     */
    Quote quote(Query query);

    /**
     * @param lines 现在归这桌、退后还剩的菜，{@code lineRef} 不能重复
     * @param fees  这桌挂的附加费，一条规则一项
     */
    record Query(PricingSourceFactsPort.Scope scope, String currency, List<Line> lines, List<Fee> fees) {
        public Query {
            lines = lines == null ? List.of() : List.copyOf(lines);
            fees = fees == null ? List.of() : List.copyOf(fees);
        }
    }

    /**
     * @param baseMinor        这道菜连加料、套餐的优惠前金额；赠菜是 0
     * @param minimumBaseMinor 算低消用的金额，赠菜给赠掉之前的；空 = 与 {@code baseMinor} 相同
     */
    record Line(String lineRef, long baseMinor, Long minimumBaseMinor) { }

    /**
     * 按整桌的菜算。
     *
     * @param revisionNo     空 = 用现行的版本
     * @param kind           只收 {@code SERVICE}、{@code TEA}、{@code MINIMUM}：打包费、锅底跟着每次点单收
     * @param quantity       按人收填人数，其余填 1
     * @param waiverEvidence 免收的依据，空 = 照收
     */
    record Fee(String ruleNo, String revisionNo, PricingFeeFacts.Kind kind, BigDecimal quantity, String unit,
            String waiverEvidence) { }

    /** @param fees 与请求一一对应；{@code totalMinor} 是各项之和 */
    record Quote(String currency, long totalMinor, List<FeeResult> fees) { }

    /**
     * @param revisionNo 算的时候用的是哪一版
     * @param basisMinor 按多少钱算的；固定收费、按人收费的金额与它无关
     */
    record FeeResult(String ruleNo, String revisionNo, PricingFeeFacts.Kind kind, PricingFeeFacts.Method method,
            long basisMinor, long amountMinor, TaxClass taxClass) { }
}
