package ai.neargo.shop.spi.marketing;

import ai.neargo.shop.spi.product.GoodsTypes;
import java.util.Collection;
import java.util.Map;

/** 交易 → 营销：次卡能不能卖、卖出去的能不能退。 */
public interface TimesCardSalePort {

    /** 次卡当商品卖时的商品类型 */
    String GOODS_TYPE = GoodsTypes.CARD;

    /**
     * 停售或已结束的次卡、没有买家的单都拒绝。没绑次卡定义的规格放行，只卖货不发卡。
     *
     * @param buyerKnown 这一单知不知道买家是谁；柜台没选会员时为 false
     */
    void requireSellable(String entityNo, Collection<String> skuNos, boolean buyerKnown);

    /** 次卡类商品上架前：每个规格都要绑着没结束的次卡定义，否则拒绝（{@code TIMES_CARD_NOT_DEFINED}）。还没有规格号的算没绑 */
    void requireDefined(String entityNo, Collection<String> skuNos);

    /**
     * 占住这一单的次卡名额：超过总量上限（{@code TIMES_CARD_SOLD_OUT}）或每人限购（{@code TIMES_CARD_USER_LIMIT}）就拒绝。
     * 在建单事务里、订单行落库之后调；事务没提交成自动放开。
     */
    void hold(String storeOrderNo);

    /**
     * 要退的张数多于没用过的张数就拒绝（{@code TIMES_CARD_USED}）。
     *
     * @param lines 订单行号 → 件数；空 = 整单
     */
    void requireRefundable(String storeOrderNo, Map<String, Integer> lines);
}
