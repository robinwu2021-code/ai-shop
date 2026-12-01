package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.MerchantGoodsListService;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.marketing.SaleGatePort;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** 商家商品列表，读门店交易库生成的 Mapper，整页批量组装（重构方案 S1 商品读取 3b）。 */
@Service
public class MerchantGoodsListServiceImpl implements MerchantGoodsListService {

    private static final String ACTIVITY_ONLY = "ACTIVITY_ONLY";

    private final GoodsMapper goods;
    private final MerchantGoodsFilters filters;
    private final GoodsSkuStock stock;
    private final GoodsDetailAssembler assembler;
    private final MerchantGoodsView view;
    private final CampaignPort campaigns;
    private final ObjectProvider<SaleGatePort> saleGates;

    public MerchantGoodsListServiceImpl(GoodsMapper goods, MerchantGoodsFilters filters, GoodsSkuStock stock,
                                        GoodsDetailAssembler assembler, MerchantGoodsView view, CampaignPort campaigns,
                                        ObjectProvider<SaleGatePort> saleGates) {
        this.goods = goods;
        this.filters = filters;
        this.stock = stock;
        this.assembler = assembler;
        this.view = view;
        this.campaigns = campaigns;
        this.saleGates = saleGates;
    }

    @Override
    public PageData<GoodsVO> list(String merchantNo, String categoryNo, String keyword, String status, String storeNo,
                                  long page, long size) {
        boolean scoped = !blank(merchantNo) && !blank(storeNo);
        LambdaQueryWrapper<PrdGoods> w = Wrappers.<PrdGoods>lambdaQuery()
                .eq(!blank(merchantNo), PrdGoods::getEntityNo, merchantNo)
                .eq(!blank(categoryNo), PrdGoods::getCategoryNo, categoryNo)
                .like(!blank(keyword), PrdGoods::getTitle, keyword);
        if (MerchantGoodsFilters.OUT_OF_STOCK.equals(status)) {
            List<String> nos = filters.outOfStockGoodsNos(merchantNo);
            if (nos.isEmpty()) {
                return PageData.empty(page, size);
            }
            w.in(PrdGoods::getGoodsNo, nos);
        }
        // 商品只属于一家门店：站在哪家店就只列这家店的货（没有归属的按投影判）
        if (scoped) {
            w.and(x -> x.eq(PrdGoods::getStoreNo, storeNo).or().isNull(PrdGoods::getStoreNo));
        }
        if (scoped && ("ON_SALE".equals(status) || "OFF_SALE".equals(status))) {
            filters.storeScopedSale(w, merchantNo, storeNo, "ON_SALE".equals(status));
        } else {
            filters.status(w, status);
            if (blank(status)) {
                filters.excludeOffSaleHere(w, merchantNo, storeNo);
            }
        }
        w.orderByDesc(PrdGoods::getId); // 新建的排在前面：店主刚录完一件，第一件事是看它在不在
        // 豁免数据域：B 端会话维度是 SELF，prd_goods 只有 MERCHANT 锚点，接上就是 1=0
        Page<PrdGoods> p = DataScopeContext.executeWithoutScope(() -> goods.selectPage(Page.of(page, size), w));
        return PageData.of(withActivityLive(assemble(p.getRecords(), storeNo)), p.getTotal(), page, size);
    }

    /** 整页批量：SKU、默认库存、限时特价各一次；门店上下架行一次 */
    private List<GoodsVO> assemble(List<PrdGoods> rows, String storeNo) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, PrdGoods> byNo = rows.stream().collect(Collectors.toMap(PrdGoods::getGoodsNo, Function.identity(), (a, b) -> a));
        List<PrdSku> skus = stock.homeSkus(byNo.keySet());
        Map<String, Integer> available = stock.defaultAvailable(byNo, skus);
        Map<String, List<PrdSku>> skusByGoods = skus.stream().collect(Collectors.groupingBy(PrdSku::getGoodsNo));
        Map<String, Long> flash = campaigns.catalogFlashPrices(byNo.keySet(), rows.stream().map(PrdGoods::getEntityNo).toList());
        List<PrdCatalogItem> storeRows = blank(storeNo) ? List.of() : filters.storeRows(List.copyOf(byNo.keySet()));
        Set<String> managed = storeRows.stream().map(PrdCatalogItem::getGoodsNo).collect(Collectors.toSet());
        Set<String> onHere = storeRows.stream().filter(r -> storeNo.equals(r.getStoreNo()) && MerchantGoodsFilters.on(r))
                .map(PrdCatalogItem::getGoodsNo).collect(Collectors.toSet());
        return rows.stream().map(g -> {
            GoodsVO base = assembler.base(g, skusByGoods.getOrDefault(g.getGoodsNo(), List.of()), available,
                    flash.get(g.getGoodsNo()));
            Boolean storeOnSale = managed.contains(g.getGoodsNo()) ? onHere.contains(g.getGoodsNo()) : null;
            return view.of(g, base, storeNo, storeOnSale);
        }).toList();
    }

    /** 仅活动可售的商品标上「此刻有没有活动在跑」；判定端口缺席时不标 */
    private List<GoodsVO> withActivityLive(List<GoodsVO> vos) {
        List<String> only = vos.stream().filter(v -> ACTIVITY_ONLY.equals(v.saleMode())).map(GoodsVO::goodsNo).toList();
        SaleGatePort gate = saleGates.getIfAvailable();
        if (only.isEmpty() || gate == null) {
            return vos;
        }
        Set<String> live = gate.live(only, System.currentTimeMillis()).any();
        return vos.stream().map(v -> ACTIVITY_ONLY.equals(v.saleMode()) ? v.withSaleGate(null, live.contains(v.goodsNo())) : v).toList();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
