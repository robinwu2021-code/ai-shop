package ai.neargo.shop.product.api.biz;

import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.SkuIdentityService.BarcodeVO;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RegisterProductTest {
    @Test
    void registerProjectionUsesStorePriceAndExcludesManagementFields() {
        var sku = new GoodsVO.SkuVO("S1", List.of(), null, 200L, null, 5, null, null,
                125L, 50L, "12345", null, null);
        var standard = new GoodsVO.SkuVO("S2", List.of(), null, 200L, null, 1, null, null,
                null, 50L, "23456", null, null);
        var item = mock(GoodsVO.class);
        when(item.skus()).thenReturn(List.of(sku, standard));
        when(item.type()).thenReturn("SERVICE");
        var result = BizRegisterController.RegisterProduct.from(item, Map.of());
        assertThat(result.type()).isEqualTo("SERVICE");
        assertThat(result.skus().getFirst().price()).isEqualTo(125L);
        assertThat(result.skus().get(1).price()).isEqualTo(200L);
        assertThat(result.getClass().getRecordComponents()).extracting(java.lang.reflect.RecordComponent::getName)
                .containsExactly("goodsNo", "title", "cover", "skus", "type", "weighed");
        assertThat(result.skus().getFirst().getClass().getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .containsExactly("skuNo", "optionValues", "barcode", "price", "stock", "salePaused", "saleLimitLeft",
                        "saleUnit", "barcodes", "merchantSkuCode");
        // 目录内售价在门店价与默认价之前，标 0 就是卖 0 元
        assertThat(BizRegisterController.RegisterProduct.from(item, Map.of("S1", 90L, "S2", 0L)).skus())
                .extracting(BizRegisterController.RegisterSku::price).containsExactly(90L, 0L);
    }

    /** 停售、限量、单位、条码、货号都照搬商家商品列表的，这里不另算（TDD-收银读端补字段与小修 §2.1 到 §2.3、§2.8） */
    @Test
    void registerCarriesTheSameSaleFactsAsTheMerchantList() {
        var codes = List.of(new BarcodeVO("14710088000011", "ITF14", "CASE", new BigDecimal("24"), false));
        var paused = new GoodsVO.SkuVO("S1", List.of(), null, 200L, null, 5, null, null, null, null, null, "A-001",
                "斤", true, null, codes);
        var limited = new GoodsVO.SkuVO("S2", List.of(), null, 200L, null, 5, null, null, null, null, null, null,
                "件", false, 3, List.of());
        var item = mock(GoodsVO.class);
        when(item.skus()).thenReturn(List.of(paused, limited));
        when(item.weighed()).thenReturn(true);

        var result = BizRegisterController.RegisterProduct.from(item, Map.of());

        assertThat(result.weighed()).isTrue();
        assertThat(result.skus()).extracting(BizRegisterController.RegisterSku::salePaused).containsExactly(true, false);
        assertThat(result.skus()).extracting(BizRegisterController.RegisterSku::saleLimitLeft).containsExactly(null, 3);
        assertThat(result.skus()).extracting(BizRegisterController.RegisterSku::saleUnit).containsExactly("斤", "件");
        assertThat(result.skus().getFirst().barcodes()).isEqualTo(codes);
        assertThat(result.skus()).extracting(BizRegisterController.RegisterSku::merchantSkuCode)
                .containsExactly("A-001", null);
    }
}
