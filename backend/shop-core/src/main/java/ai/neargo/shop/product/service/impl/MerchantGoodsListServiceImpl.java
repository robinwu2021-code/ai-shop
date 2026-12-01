package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.MerchantGoodsListService;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.marketing.SaleGatePort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.LinkedHashMap;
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
        if (MerchantGoodsFilters.OUT_OF_STOCK.equals(status)) {
            return outOfStockPage(w, filters.outOfStockGoodsNos(merchantNo), storeNo, page, size);
        }
        Page<PrdGoods> p = DataScopeContext.executeWithoutScope(() -> goods.selectPage(Page.of(page, size), w));
        return PageData.of(withActivityLive(assemble(p.getRecords(), storeNo)), p.getTotal(), page, size);
    }

    /**
     * 缺货页签：缺货是库存算出来的，落不到 prd_goods 的列上。先按其余条件只取编号（两列），在内存里与缺货集合求交、分页，
     * 再按本页编号取整行 —— IN 的长度只到一页，不随缺货件数增长。
     */
    private PageData<GoodsVO> outOfStockPage(LambdaQueryWrapper<PrdGoods> w, Set<String> out, String storeNo,
                                             long page, long size) {
        if (out.isEmpty()) {
            return PageData.empty(page, size);
        }
        List<String> hit = DataScopeContext.executeWithoutScope(() -> goods.selectList(
                        w.select(PrdGoods::getId, PrdGoods::getGoodsNo)))
                .stream().map(PrdGoods::getGoodsNo).filter(out::contains).toList();
        long from = Math.max(page - 1, 0) * size;
        if (from >= hit.size()) {
            return PageData.of(List.of(), hit.size(), page, size);
        }
        List<String> slice = hit.subList((int) from, (int) Math.min(from + size, hit.size()));
        List<PrdGoods> rows = DataScopeContext.executeWithoutScope(() -> goods.selectList(Wrappers.<PrdGoods>lambdaQuery()
                .in(PrdGoods::getGoodsNo, slice).orderByDesc(PrdGoods::getId)));
        return PageData.of(withActivityLive(assemble(rows, storeNo)), hit.size(), page, size);
    }

    /** 整页批量：SKU、默认库存、限时特价各一次；商户简介每个主体一次；商家视角叠加（门店价、门店行、草稿等）也整页各一次 */
    private List<GoodsVO> assemble(List<PrdGoods> rows, String storeNo) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, PrdGoods> byNo = rows.stream().collect(Collectors.toMap(PrdGoods::getGoodsNo, Function.identity(), (a, b) -> a));
        List<PrdSku> allMarkets = stock.allMarketSkus(byNo.keySet());
        List<PrdSku> skus = stock.homeOnly(allMarkets);
        Map<String, Integer> available = stock.defaultAvailable(byNo, skus);
        Map<String, List<PrdSku>> skusByGoods = skus.stream().collect(Collectors.groupingBy(PrdSku::getGoodsNo));
        Map<String, Long> flash = campaigns.catalogFlashPrices(byNo.keySet(), rows.stream().map(PrdGoods::getEntityNo).toList());
        Map<String, GoodsVO.MerchantBriefVO> briefs = new java.util.HashMap<>();
        Map<String, GoodsVO> bases = new LinkedHashMap<>();
        rows.forEach(g -> bases.putIfAbsent(g.getGoodsNo(), assembler.base(g,
                skusByGoods.getOrDefault(g.getGoodsNo(), List.of()), available, flash.get(g.getGoodsNo()),
                briefs.computeIfAbsent(String.valueOf(g.getEntityNo()), e -> assembler.brief(g.getEntityNo())))));
        return view.ofAll(rows, bases, storeNo, true, allMarkets);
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
