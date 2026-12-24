package ai.neargo.shop.product.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.product.service.InvManagedService;
import ai.neargo.shop.spi.product.ProductEvents.SkuUpserted;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 新 SKU 的初始库存随 {@code SKU_UPSERTED} 带给库存服务（TDD-新商家库存开账与商品补投 §2.4） */
class SkuUpsertedInitialStockTest {

    @Test
    @DisplayName("★★★ 保存商品：新 SKU 带填的库存与所属门店，原有的 SKU 不带数")
    void onlyNewSkusCarryTheirInitialStock() {
        var events = mock(OutboxEventBus.class);
        var support = new GoodsSaveSupport(null, null, null, null, mock(InvManagedService.class), events, null, null);
        var goods = new PrdGoods();
        goods.setGoodsNo("G");
        goods.setStoreNo("S");

        support.publishSkuUpserted("M", goods,
                new GoodsSkuWriter.Saved(List.of(sku("OLD"), sku("NEW")), Map.of("NEW", 30)));

        var sent = ArgumentCaptor.forClass(SkuUpserted.class);
        verify(events, times(2)).publish(sent.capture());
        assertThat(sent.getAllValues()).extracting(SkuUpserted::skuNo, SkuUpserted::initialStock)
                .containsExactly(tuple("OLD", null),
                        tuple("NEW", 30));
        assertThat(sent.getAllValues()).extracting(SkuUpserted::initialStoreNo).containsOnly("S");
    }

    private static PrdSku sku(String no) {
        var row = new PrdSku();
        row.setSkuNo(no);
        return row;
    }
}
