package ai.neargo.shop.spi.marketing;

import java.util.Collection;
import java.util.Map;

/** 交易 → 营销：次卡能不能卖、卖出去的能不能退。 */
public interface TimesCardSalePort {

    /** 次卡当商品卖时的商品类型 */
    String GOODS_TYPE = "CARD";

    /**
     * 停售或已结束的次卡、没有买家的单都拒绝。没绑次卡定义的规格放行，只卖货不发卡。
     *
     * @param buyerKnown 这一单知不知道买家是谁；柜台没选会员时为 false
     */
    void requireSellable(String entityNo, Collection<String> skuNos, boolean buyerKnown);

    /**
     * 要退的张数多于没用过的张数就拒绝（{@code TIMES_CARD_USED}）。
     *
     * @param lines 订单行号 → 件数；空 = 整单
     */
    void requireRefundable(String storeOrderNo, Map<String, Integer> lines);
}
