package ai.neargo.shop.trade.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.trade.entity.OrdItem;
import org.junit.jupiter.api.Test;

/** 建单冻结开票资料的取值顺序：商品 → 门店默认 → 留空待补（X47，门店订单与行业先付单共用）。 */
class LineInvoiceFactsTest {

    @Test
    void goodsTaxClassWins() {
        var item = new OrdItem();
        assertFalse(LineInvoiceFacts.goods(item, "牛肉面", TaxClass.EXEMPT));
        assertEquals("牛肉面", item.getInvoiceName());
        assertEquals("EXEMPT", item.getTaxClass());
        assertEquals("GOODS", item.getInvoiceDataSource());
    }

    @Test
    void goodsWithoutAnInvoiceableClassTakeTheStoreDefault() {
        for (var taxClass : new TaxClass[] {null, TaxClass.OUT_OF_SCOPE, TaxClass.UNKNOWN}) {
            var item = new OrdItem();
            assertTrue(LineInvoiceFacts.goods(item, "牛肉面", taxClass));
            LineInvoiceFacts.storeDefault(item, "TAXABLE");
            assertEquals("STANDARD", item.getTaxClass());
            assertEquals("STORE_DEFAULT", item.getInvoiceDataSource());
        }
    }

    @Test
    void nothingConfiguredIsLeftToFillIn() {
        var item = new OrdItem();
        LineInvoiceFacts.goods(item, "牛肉面", null);
        LineInvoiceFacts.storeDefault(item, null);
        assertNull(item.getTaxClass());
        assertEquals("GOODS", item.getInvoiceDataSource());
    }
}
