package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;

/**
 * 订单的收款码 / 付款链接到账后写一条收款回执，门店设备据此播报、收件人据此收到站内信（订单领域 F5）。
 * 同一支付单只写一条；刷卡不写（收银员就在终端前）。没开收款播报的部署没有实现。
 */
public interface StoreCollectionReceipts {

    void record(PaidCollection paid);
}
