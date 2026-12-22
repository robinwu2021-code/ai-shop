package ai.neargo.shop.promotion.service;

import ai.neargo.shop.spi.marketing.TimesCardSalePort;

/** 次卡的售卖：能不能卖、能不能退，以及付清、退款后发卡和收卡。 */
public interface TimesCardSaleService extends TimesCardSalePort {

    /** 按订单现在的样子补发或收回次卡。重复调用、先退款后付清，结果都一样 */
    void sync(String storeOrderNo);
}
