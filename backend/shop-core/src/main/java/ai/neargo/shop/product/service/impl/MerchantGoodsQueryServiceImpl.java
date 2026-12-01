package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.MerchantGoodsQueryService;
import ai.neargo.shop.product.service.MerchantGoodsService.SaveCommand;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 商家商品详情与草稿，读门店交易库生成的 Mapper（重构方案 S1 商品读取 3a）。 */
@Slf4j
@Service
public class MerchantGoodsQueryServiceImpl implements MerchantGoodsQueryService {

    private final GoodsMapper goods;
    private final GoodsSkuStock stock;
    private final GoodsDetailAssembler assembler;
    private final MerchantGoodsView view;
    private final CampaignPort campaigns;
    private final ObjectMapper json;

    public MerchantGoodsQueryServiceImpl(GoodsMapper goods, GoodsSkuStock stock, GoodsDetailAssembler assembler,
                                         MerchantGoodsView view, CampaignPort campaigns, ObjectMapper json) {
        this.goods = goods;
        this.stock = stock;
        this.assembler = assembler;
        this.view = view;
        this.campaigns = campaigns;
        this.json = json;
    }

    @Override
    public GoodsVO detail(String merchantNo, String goodsNo, String storeNo) {
        PrdGoods g = mine(merchantNo, goodsNo);
        List<PrdSku> allMarkets = stock.allMarketSkus(List.of(goodsNo));
        List<PrdSku> skus = stock.homeOnly(allMarkets);
        // 单件详情与买家侧同一套价格与库存口径；门店维度的叠加在 view 里
        GoodsVO base = assembler.base(g, skus, stock.defaultAvailable(g, skus),
                campaigns.flashPrices(List.of(goodsNo)).get(goodsNo));
        return view.of(g, base, storeNo, allMarkets);
    }

    @Override
    public SaveCommand draft(String merchantNo, String goodsNo) {
        // 先核归属：草稿按 goods_no 查，不核的话拿别家的单号也读得到
        PrdGoods live = mine(merchantNo, goodsNo);
        PrdGoodsRevision draft = view.draft(live.getGoodsNo());
        if (draft == null) {
            return null;
        }
        try {
            return json.readValue(draft.getPayload(), SaveCommand.class);
        } catch (RuntimeException e) {
            log.warn("[草稿] payload 解析失败，按无草稿返回：goods={}", goodsNo, e);
            return null;
        }
    }

    private PrdGoods mine(String merchantNo, String goodsNo) {
        PrdGoods g = DataScopeContext.executeWithoutScope(() -> goods.selectOne(Wrappers.<PrdGoods>lambdaQuery()
                .eq(PrdGoods::getGoodsNo, goodsNo).eq(PrdGoods::getEntityNo, merchantNo).last("LIMIT 1")));
        if (g == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return g;
    }
}
