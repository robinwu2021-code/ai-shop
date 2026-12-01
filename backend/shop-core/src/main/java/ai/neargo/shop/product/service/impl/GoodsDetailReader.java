package ai.neargo.shop.product.service.impl;

import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 商家视角的商品详情组装（已取到的商品行 → GoodsVO），单件与整页同一套：基础详情（价格、默认库存、限时特价、商户简介）
 * 叠商家视角（门店价、本店库存、各市场价、状态、草稿）。调用方负责先核归属或数据域。
 */
@Component
public class GoodsDetailReader {

    private final GoodsSkuStock stock;
    private final GoodsDetailAssembler assembler;
    private final MerchantGoodsView view;
    private final CampaignPort campaigns;

    public GoodsDetailReader(GoodsSkuStock stock, GoodsDetailAssembler assembler, MerchantGoodsView view,
                             CampaignPort campaigns) {
        this.stock = stock;
        this.assembler = assembler;
        this.view = view;
        this.campaigns = campaigns;
    }

    /** 单件：storeNo 为当前门店（运营端为空） */
    public GoodsVO read(PrdGoods g, String storeNo) {
        List<PrdSku> allMarkets = stock.allMarketSkus(List.of(g.getGoodsNo()));
        List<PrdSku> skus = stock.homeOnly(allMarkets);
        GoodsVO base = assembler.base(g, skus, stock.defaultAvailable(g, skus),
                campaigns.flashPrices(List.of(g.getGoodsNo())).get(g.getGoodsNo()));
        return view.of(g, base, storeNo, allMarkets);
    }

    /**
     * 整页：SKU、默认库存、限时特价各一次，商户简介每个主体一次，商家视角叠加也整页各一次。
     * listRows：列表行要带「本店在售」标记。
     */
    public List<GoodsVO> readAll(List<PrdGoods> rows, String storeNo, boolean listRows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, PrdGoods> byNo = rows.stream().collect(Collectors.toMap(PrdGoods::getGoodsNo, Function.identity(), (a, b) -> a));
        List<PrdSku> allMarkets = stock.allMarketSkus(byNo.keySet());
        List<PrdSku> skus = stock.homeOnly(allMarkets);
        Map<String, Integer> available = stock.defaultAvailable(byNo, skus);
        Map<String, List<PrdSku>> skusByGoods = skus.stream().collect(Collectors.groupingBy(PrdSku::getGoodsNo));
        Map<String, Long> flash = campaigns.catalogFlashPrices(byNo.keySet(), rows.stream().map(PrdGoods::getEntityNo).toList());
        Map<String, GoodsVO.MerchantBriefVO> briefs = new HashMap<>();
        Map<String, GoodsVO> bases = new LinkedHashMap<>();
        rows.forEach(g -> bases.putIfAbsent(g.getGoodsNo(), assembler.base(g,
                skusByGoods.getOrDefault(g.getGoodsNo(), List.of()), available, flash.get(g.getGoodsNo()),
                briefs.computeIfAbsent(String.valueOf(g.getEntityNo()), e -> assembler.brief(g.getEntityNo())))));
        return view.ofAll(rows, bases, storeNo, listRows, allMarkets);
    }
}
