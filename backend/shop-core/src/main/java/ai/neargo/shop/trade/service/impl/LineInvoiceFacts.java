package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.policy.InvoiceReadinessPolicy;

/**
 * 订单行建单时冻结的开票资料怎么取：品名用卖出时的名字，课税别先取商品的，商品没设（或不在课税范围）再取门店默认，
 * 都没有就留空待补。门店订单（含行业后付结帐）与行业先付单同一套。
 */
final class LineInvoiceFacts {

    private LineInvoiceFacts() {
    }

    /** @return 课税别还没有，要接着取门店默认 */
    static boolean goods(OrdItem item, String name, TaxClass taxClass) {
        item.setInvoiceName(name);
        item.setTaxClass(usable(taxClass) ? taxClass.name() : null);
        item.setInvoiceDataSource(StoreOrderServiceImpl.SOURCE_GOODS);
        return item.getTaxClass() == null;
    }

    /** 门店也没设就不动，不猜。默认值是店长设定的边界，零税率、免税不需另授权 */
    static void storeDefault(OrdItem item, String defaultTaxType) {
        if (defaultTaxType == null) return;
        item.setTaxClass(InvoiceReadinessPolicy.taxClass(defaultTaxType));
        item.setInvoiceDataSource(StoreOrderServiceImpl.SOURCE_STORE_DEFAULT);
    }

    /** 商品的课税别能直接上发票 */
    static boolean usable(TaxClass taxClass) {
        return taxClass != null && InvoiceReadinessPolicy.taxType(taxClass.name()) != null;
    }
}
