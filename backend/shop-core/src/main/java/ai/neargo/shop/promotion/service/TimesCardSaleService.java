package ai.neargo.shop.promotion.service;

import java.util.Collection;
import java.util.Map;

/** 次卡的售卖：能不能卖、能不能退，占名额，以及付清、退款后发卡和收卡。前三个的约定见 {@code TimesCardSalePort}。 */
public interface TimesCardSaleService {

    void requireSellable(String entityNo, Collection<String> skuNos, boolean buyerKnown);

    void hold(String storeOrderNo);

    void requireRefundable(String storeOrderNo, Map<String, Integer> lines);

    /** 占了名额很久没收尾的，按订单现状处理：订单不在就放开。返回处理了几条 */
    int recoverPending(int limit);

    /** 按订单现在的样子补发、收回次卡，或放开没付款就取消的名额。重复调用、先退款后付清，结果都一样 */
    void sync(String storeOrderNo);
}
