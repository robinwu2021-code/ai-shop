package ai.neargo.shop.product.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.SkuIdentityService.BarcodeVO;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdSkuBarcode;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsRevisionMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.ServiceDefinitionMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuBarcodeMapper;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 商家视角整页批量：一页商品的门店价、各店库存、市场价、门店行、草稿、服务定义各只查一次（Pocket 商品页首屏）。 */
class MerchantGoodsViewTest {

    private final GoodsSkuStock stock = mock(GoodsSkuStock.class);
    private final CatalogItemMapper catalogItems = mock(CatalogItemMapper.class);
    private final GoodsRevisionMapper revisions = mock(GoodsRevisionMapper.class);
    private final ServiceDefinitionMapper definitions = mock(ServiceDefinitionMapper.class);
    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final GoodsDetailAssembler assembler = new GoodsDetailAssembler(JsonMapper.builder().build(), merchants);
    private final SaleRestrictionPort restrictions = mock(SaleRestrictionPort.class);
    private final SkuBarcodeMapper barcodes = mock(SkuBarcodeMapper.class);
    private final MerchantGoodsView view = new MerchantGoodsView(stock, assembler, catalogItems, revisions, definitions,
            restrictions, new SkuBarcodeBook(barcodes, null, null));

    private static PrdSkuBarcode code(String skuNo, String barcode, String packLevel, String packQty, int primary) {
        PrdSkuBarcode b = new PrdSkuBarcode();
        b.setSkuNo(skuNo);
        b.setBarcode(barcode);
        b.setPackLevel(packLevel);
        b.setPackQty(new BigDecimal(packQty));
        b.setIsPrimary(primary);
        return b;
    }

    private static PrdGoods goods(String no) {
        PrdGoods g = new PrdGoods();
        g.setGoodsNo(no);
        g.setEntityNo("E1");
        g.setAuditStatus("APPROVED");
        g.setOnSale(1);
        return g;
    }

    private static PrdSku sku(String goodsNo, String skuNo) {
        PrdSku s = new PrdSku();
        s.setGoodsNo(goodsNo);
        s.setSkuNo(skuNo);
        s.setMarket("CN");
        s.setPrice(100L);
        return s;
    }

    @Test
    void a_page_queries_each_overlay_source_once() {
        when(merchants.find(any())).thenReturn(Optional.empty());
        List<PrdGoods> rows = List.of(goods("G1"), goods("G2"), goods("G3"));
        rows.get(2).setType("SERVICE");
        Map<String, GoodsVO> bases = new LinkedHashMap<>();
        for (PrdGoods g : rows) {
            bases.put(g.getGoodsNo(), assembler.base(g, List.of(sku(g.getGoodsNo(), g.getGoodsNo() + "-S")), Map.of(), null));
        }
        PrdCatalogItem offHere = new PrdCatalogItem();
        offHere.setGoodsNo("G1");
        offHere.setStoreNo("S1");
        offHere.setEnabled(0);
        when(catalogItems.selectList(any())).thenReturn(List.of(offHere));
        PrdGoodsRevision draft = new PrdGoodsRevision();
        draft.setGoodsNo("G2");
        when(revisions.selectList(any())).thenReturn(List.of(draft));
        when(stock.allMarketSkus(anyCollection())).thenReturn(List.of(sku("G1", "G1-S"), sku("G2", "G2-S"), sku("G3", "G3-S")));
        when(stock.storePrices(eq("S1"), anyList())).thenReturn(Map.of("G3-S", 90L));
        when(stock.perStoreRows(anyList())).thenReturn(Map.of());
        when(restrictions.states(eq("S1"), anyList())).thenReturn(Map.of(
                "G1-S", new SaleRestrictionPort.State(true, null, null), "G2-S", new SaleRestrictionPort.State(false, null, 3)));
        when(barcodes.selectList(any())).thenReturn(List.of(code("G1-S", "4710088000014", "UNIT", "1", 1),
                code("G2-S", "4710088000021", "UNIT", "1", 1), code("G1-S", "14710088000011", "CASE", "24", 0)));

        List<GoodsVO> out = view.ofAll(rows, bases, "S1", true, null);

        assertThat(out).extracting(GoodsVO::goodsNo).containsExactly("G1", "G2", "G3");
        assertThat(out).extracting(GoodsVO::status).containsExactly("OFF_SALE", "ON_SALE", "ON_SALE");
        assertThat(out).extracting(GoodsVO::hasDraft).containsExactly(false, true, false);
        assertThat(out.get(2).skus().get(0).storePrice()).isEqualTo(90L);
        assertThat(out).extracting(GoodsVO::storeOnSale).containsExactly(false, null, null);
        assertThat(out).extracting(g -> g.skus().getFirst().salePaused()).containsExactly(true, false, false);
        assertThat(out).extracting(g -> g.skus().getFirst().saleLimitLeft()).containsExactly(null, 3, null);
        // 全部在用的码连同包装数量，离线比对用；没有码是空列表
        assertThat(out.getFirst().skus().getFirst().barcodes()).containsExactly(
                new BarcodeVO("4710088000014", null, "UNIT", BigDecimal.ONE, true),
                new BarcodeVO("14710088000011", null, "CASE", new BigDecimal("24"), false));
        assertThat(out.get(2).skus().getFirst().barcodes()).isEmpty();
        verify(barcodes, times(1)).selectList(any());
        verify(restrictions, times(1)).states(eq("S1"), anyList());
        verify(catalogItems, times(1)).selectList(any());
        verify(revisions, times(1)).selectList(any());
        verify(definitions, times(1)).selectList(any());
        verify(stock, times(1)).allMarketSkus(anyCollection());
        verify(stock, times(1)).storePrices(eq("S1"), anyList());
        verify(stock, times(1)).perStoreRows(anyList());
    }

    @Test
    void without_a_store_the_counter_only_fields_stay_empty() {
        when(merchants.find(any())).thenReturn(Optional.empty());
        PrdGoods g = goods("G1");
        GoodsVO base = assembler.base(g, List.of(sku("G1", "G1-S")), Map.of(), null);

        GoodsVO out = view.of(g, base, null, List.of(sku("G1", "G1-S")));

        assertThat(out.skus().getFirst().salePaused()).isNull();
        assertThat(out.skus().getFirst().barcodes()).isNull();
        verifyNoInteractions(barcodes, restrictions);
    }
}
