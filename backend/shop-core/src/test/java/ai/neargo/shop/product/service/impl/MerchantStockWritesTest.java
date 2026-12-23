package ai.neargo.shop.product.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.product.service.MerchantGoodsQueryService;
import ai.neargo.shop.spi.product.OnlineQuotaPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** 商家改库存、建品设初始库存：数量全部经库存端口写（TDD-商品域对数量只读 AC1）。 */
class MerchantStockWritesTest {

    private final StoreSkuWrites rows = mock(StoreSkuWrites.class);
    private final StockPort stock = mock(StockPort.class);
    private final OnlineQuotaPort online = mock(OnlineQuotaPort.class);
    private MerchantGoodsStoreServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        BizContext.set(new BizContext("M", Set.of(), Set.of(), Set.of("S"), "S", true));
        var writes = mock(GoodsWriteSupport.class);
        var goods = new PrdGoods();
        goods.setStoreNo("S");
        when(writes.mine(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(goods);
        var skus = mock(SkuMapper.class);
        when(skus.selectCount(any())).thenReturn(1L);
        var home = mock(GoodsSkuStock.class);
        when(home.homeMarket()).thenReturn("CN");
        ObjectProvider<OnlineQuotaPort> quota = mock(ObjectProvider.class);
        when(quota.getIfAvailable()).thenReturn(online);
        service = new MerchantGoodsStoreServiceImpl(writes, rows, skus, home, stock, quota, mock(OutboxEventBus.class),
                mock(MerchantGoodsQueryService.class));
    }

    @AfterEach
    void clear() {
        BizContext.clear();
    }

    @Test
    @DisplayName("★★★ 改本店库存：先经端口开本店库存，再经端口设数")
    void storeStockGoesThroughThePort() {
        service.saveStoreStock("M", "S", "G", "SKU", 8);
        var order = inOrder(stock, online);
        order.verify(stock).startStoreStock("M", "S", "SKU");
        order.verify(online).setOnlineQuota("M", "S", "G", "SKU", 8);
        order.verify(stock).setOnHand("SKU", "S", 8, "OTHER");
        verifyNoMoreInteractions(rows);
    }

    @Test
    @DisplayName("★★ 本店开了库存同步：改的是线上放多少，不设实物数")
    void onlineQuotaTakesTheNumberWhenItApplies() {
        when(online.setOnlineQuota("M", "S", "G", "SKU", 8)).thenReturn(true);
        service.saveStoreStock("M", "S", "G", "SKU", 8);
        verify(stock).startStoreStock("M", "S", "SKU");
        verify(stock, never()).setOnHand(anyString(), any(), anyInt(), anyString());
    }

    @Test
    @DisplayName("★★ 改主体库存：没按店管的写主体，按店管的写当前门店")
    void entityStockGoesThroughThePort() {
        service.saveStock("M", "G", "SKU", 6);
        verify(stock).setOnHand("SKU", null, 6, "OTHER");
        when(rows.storeManaged("SKU")).thenReturn(true);
        service.saveStock("M", "G", "SKU", 7);
        verify(stock).setOnHand("SKU", "S", 7, "OTHER");
    }

    @Test
    @DisplayName("★★ 定门店价建的行不带任何数量")
    void pricingAStoreCarriesNoQuantity() {
        service.saveStorePrice("M", "S", "G", "SKU", 500L, null);
        var row = ArgumentCaptor.forClass(PrdStoreSku.class);
        verify(rows).insertReviving(row.capture());
        assertThat(row.getValue().getSellableQty()).isNull();
        assertThat(row.getValue().getLockedQty()).isNull();
        verifyNoMoreInteractions(stock);
    }

    @Test
    @DisplayName("★★★ 建品：初始库存写在所属门店，没有门店写主体池；其他已分店管的门店补一行")
    void newSkusAreSeededThroughThePort() {
        var mapper = mock(StoreSkuMapper.class);
        var seeding = new SkuStockSeeding(mapper, stock);
        seeding.seedInitial("M", "S", Map.of("SKU", 3));
        seeding.seedInitial("M", null, Map.of("POOL", 4));
        var order = inOrder(stock);
        order.verify(stock).startStoreStock("M", "S", "SKU");
        order.verify(stock).seedOnHand("SKU", "S", 3, "OTHER");
        order.verify(stock).startStoreStock("M", "", "POOL");
        order.verify(stock).seedOnHand(eq("POOL"), eq(null), eq(4), eq("OTHER"));

        var there = new PrdStoreSku();
        there.setStoreNo("S2");
        there.setSkuNo("OLD");
        when(mapper.selectList(any())).thenReturn(List.of(there));
        seeding.ensureStoreRows("M", Set.of("OLD", "NEW"));
        order.verify(stock).startStoreStock("M", "S2", "NEW");
        verify(stock, never()).startStoreStock("M", "S2", "OLD");
    }
}
