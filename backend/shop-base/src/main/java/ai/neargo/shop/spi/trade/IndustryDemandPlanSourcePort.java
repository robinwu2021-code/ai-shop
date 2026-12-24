package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;

/** 行业先付单下单时冻结的需求计划：付清与关单只拿得到单号，靠它找回计划。 */
public interface IndustryDemandPlanSourcePort {
    /** @param owner 按哪个行业占的库存 */
    record Source(String owner, Plan plan) {}

    /** 不是先付单、或不按计划占库存时返回 null；存的计划对不上摘要或单号时抛错 */
    Source prepaid(String orderNo);
}
