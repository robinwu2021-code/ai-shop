package ai.neargo.shop.product.api.biz;

import ai.neargo.shop.product.dto.GoodsVO;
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
                .containsExactly("goodsNo", "title", "cover", "skus", "type");
        assertThat(result.skus().getFirst().getClass().getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .containsExactly("skuNo", "optionValues", "barcode", "price", "stock");
        // 目录内售价在门店价与默认价之前，标 0 就是卖 0 元
        assertThat(BizRegisterController.RegisterProduct.from(item, Map.of("S1", 90L, "S2", 0L)).skus())
                .extracting(BizRegisterController.RegisterSku::price).containsExactly(90L, 0L);
    }
}
