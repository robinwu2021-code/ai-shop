package ai.neargo.shop.product;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.product.service.InvManagedService;
import ai.neargo.shop.spi.product.ProductEvents;
import ai.neargo.shop.product.service.SkuIdentityService.BarcodeBinding;
import ai.neargo.shop.product.service.impl.SkuBarcodeBook;
import ai.neargo.shop.product.service.impl.SkuIdentityServiceImpl;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 身份三列（条码 / 货号 / 单位）的写入不能波及别的列。
 *
 * <p>prd_sku 的划线价、成本价、标称克重也是 updateStrategy=ALWAYS：拿一个只填了三列的新对象去 updateById，
 * 这三列会被写成 NULL —— 商家只是绑个码，划线价和成本价就没了。
 */
class SkuIdentityKeepsOtherColumnsTest {

    @Test void importKeepsPriceColumnsAndPublishesTheChangedSku() {
        var skus = mock(SkuMapper.class);
        var goods = mock(GoodsMapper.class);
        var events = mock(OutboxEventBus.class);
        var managed = mock(InvManagedService.class);
        when(skus.selectList(any())).thenReturn(List.of(sku()));
        when(goods.selectList(any())).thenReturn(List.of());
        when(skus.updateById(any(PrdSku.class))).thenReturn(1);
        when(managed.managedSkus(anyList())).thenReturn(Set.of());
        var service = new SkuIdentityServiceImpl(skus, goods, events, managed, mock(SkuBarcodeBook.class));

        service.apply("E", "skuNo,单位\nSKU,KG");

        PrdSku written = written(skus);
        assertThat(written.getSaleUnit()).isEqualTo("KG");
        assertThat(written.getBarcode()).isEqualTo("690");
        assertPricesKept(written);
        var event = ArgumentCaptor.forClass(ProductEvents.SkuUpserted.class);
        verify(events).publish(event.capture());
        assertThat(event.getValue().skuNo()).isEqualTo("SKU");
        assertThat(event.getValue().saleUnit()).isEqualTo("KG");
    }

    @Test void barcodeBindingKeepsPriceColumns() {
        var skus = mock(SkuMapper.class);
        var goods = mock(GoodsMapper.class);
        var events = mock(OutboxEventBus.class);
        var managed = mock(InvManagedService.class);
        when(skus.selectList(any())).thenReturn(List.of(sku()));
        when(goods.selectList(any())).thenReturn(List.of());
        when(skus.updateById(any(PrdSku.class))).thenReturn(1);
        when(managed.managedSkus(anyList())).thenReturn(Set.of());
        var service = new SkuIdentityServiceImpl(skus, goods, events, managed, mock(SkuBarcodeBook.class));

        service.bindBarcode("E", new BarcodeBinding("SKU", "123", null, null, null, null));

        PrdSku written = written(skus);
        assertThat(written.getBarcode()).isEqualTo("123");
        assertThat(written.getSaleUnit()).isEqualTo("EA");
        assertPricesKept(written);
    }

    private static PrdSku written(SkuMapper skus) {
        var row = ArgumentCaptor.forClass(PrdSku.class);
        verify(skus).updateById(row.capture());
        return row.getValue();
    }

    private static void assertPricesKept(PrdSku written) {
        assertThat(written.getOriginPrice()).isEqualTo(1999L);
        assertThat(written.getCostPrice()).isEqualTo(800L);
        assertThat(written.getNominalGram()).isEqualTo(500);
    }

    private static PrdSku sku() {
        var row = new PrdSku();
        row.setId(1L);
        row.setSkuNo("SKU");
        row.setGoodsNo("G");
        row.setEntityNo("E");
        row.setVersion(4L);
        row.setBarcode("690");
        row.setSaleUnit("EA");
        row.setOriginPrice(1999L);
        row.setCostPrice(800L);
        row.setNominalGram(500);
        return row;
    }
}
