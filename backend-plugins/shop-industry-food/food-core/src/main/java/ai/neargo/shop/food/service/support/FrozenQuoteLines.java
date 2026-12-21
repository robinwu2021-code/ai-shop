package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO;

import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 从批次上冻结的试算结果算每一行的应收。
 *
 * <p>批次行现在没有价格栏位，行的金额原来只在零售返回的分摊里；后付不建零售订单之后没有分摊可读，
 * 出品、改单、结帐要用行金额时从这里取。换库给批次行加上价格栏位后，这个类就只剩回填用。
 */
public final class FrozenQuoteLines {
    private FrozenQuoteLines() {
    }

    /**
     * 键是购物车行的来源行号，值是这一行（连同它的加料、套餐组件）的应收，单位是最小货币单位。
     * 各行相加必须等于试算的应收合计，对不上说明冻结的内容不是这里认识的样子，直接拒绝而不是给一个近似值。
     */
    public static Map<String, Long> receivableBySourceLine(ObjectMapper json, String frozenRequest) {
        QuoteVO quote = json.treeToValue(json.readTree(frozenRequest).path("quote"), QuoteVO.class);
        if (quote == null || quote.totals() == null) throw BizException.of(ErrorCode.CONFLICT);
        Map<String, Long> lines = new LinkedHashMap<>();
        long sum = 0;
        for (var line : quote.lines()) {
            if (line.sourceLineNo() == null) throw BizException.of(ErrorCode.CONFLICT);
            lines.merge(line.sourceLineNo(), line.receivableMinor(), Math::addExact);
            sum = Math.addExact(sum, line.receivableMinor());
        }
        if (sum != quote.totals().receivableMinor()) throw BizException.of(ErrorCode.CONFLICT);
        return lines;
    }

    /** 键是「来源行号:组件引用」，值是这个组件（主菜、加料或套餐组件）自己的应收；退加料、退组件时按它扣。 */
    public static Map<String, Long> receivableByComponent(ObjectMapper json, String frozenRequest) {
        receivableBySourceLine(json, frozenRequest);
        QuoteVO quote = json.treeToValue(json.readTree(frozenRequest).path("quote"), QuoteVO.class);
        Map<String, Long> components = new LinkedHashMap<>();
        for (var line : quote.lines())
            if (line.componentRef() != null)
                components.merge(
                        line.sourceLineNo() + ":" + line.componentRef(), line.receivableMinor(), Math::addExact);
        return components;
    }

    /** 冻结试算的币种。 */
    public static String currency(ObjectMapper json, String frozenRequest) {
        String currency = json.readTree(frozenRequest).path("quote").path("currency").asString(null);
        if (currency == null) throw BizException.of(ErrorCode.CONFLICT);
        return currency;
    }
}
