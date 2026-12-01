package ai.neargo.shop.product.assembler;

import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 商品基础详情：门店交易库的商品 + 本国市场 SKU + 默认可售量 + 秒杀价 → {@link GoodsVO}
 * （与买家侧旧组装 {@code GoodsServiceImpl#toVO} 同一套口径；商家侧在其上叠门店与审核信息）。
 */
@Component
public class GoodsDetailAssembler {

    private static final String SALE_NORMAL = "NORMAL";

    private final ObjectMapper json;
    private final MerchantQueryPort merchants;

    public GoodsDetailAssembler(ObjectMapper json, MerchantQueryPort merchants) {
        this.json = json;
        this.merchants = merchants;
    }

    /**
     * 多规格商品不吃单值秒杀价（落到哪一档说不清）；有秒杀价时划线价是自有最低价，否则是 SKU 原价最低。
     *
     * @param available SKU 号 → 默认可售量
     */
    public GoodsVO base(PrdGoods g, List<PrdSku> skus, Map<String, Integer> available, Long flashPriceRaw) {
        return base(g, skus, available, flashPriceRaw, brief(g.getEntityNo()));
    }

    /** 同上，商户简介由调用方给（整页批量时同一主体只查一次） */
    public GoodsVO base(PrdGoods g, List<PrdSku> skus, Map<String, Integer> available, Long flashPriceRaw,
                        GoodsVO.MerchantBriefVO brief) {
        Long flash = skus.size() > 1 ? null : flashPriceRaw;
        long listPrice = skus.stream().mapToLong(GoodsDetailAssembler::ownPrice).min().orElse(0L);
        long minPrice = flash != null ? flash : listPrice;
        Long minOrigin = flash != null ? Long.valueOf(listPrice)
                : skus.stream().map(PrdSku::getOriginPrice).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        return new GoodsVO(g.getGoodsNo(), g.getTitle(), g.getSubtitle(), g.getCover(), strings(g.getImages()),
                g.getDetail(), strings(g.getDetailImages()), g.getType(), g.getCategoryNo(), brief,
                g.getRating() == null ? 0d : g.getRating() / 10d, nz(g.getRatingCount()), minPrice, minOrigin,
                strings(g.getFulfillments()), specGroups(g.getSpecGroups()),
                skus.stream().map(s -> sku(s, flash, available.getOrDefault(s.getSkuNo(), 0))).toList(),
                nz(g.getSales()), g.getCutoffAt(), g.getArrivalDesc(), flag(g.getWeighed()), g.getOrigin(),
                g.getDurationMin(), g.getStoreName(), nz(g.getLimitPerUser()), Integer.valueOf(1).equals(g.getOnSale()),
                null, null, null, null, null, groupBuyConf(g), params(g.getParams()), null, null, null,
                g.getSaleMode() == null ? SALE_NORMAL : g.getSaleMode(), null, null, null, null,
                strings(g.getRestrictedRegions()));
    }

    /** 商品卡片上的商户简介；查不到时只带主体号 */
    public GoodsVO.MerchantBriefVO brief(String entityNo) {
        return merchants.find(entityNo)
                .map(m -> new GoodsVO.MerchantBriefVO(m.merchantNo(), m.merchantName(), m.logo(), m.rating(),
                        m.ratingCount(), m.verified(), m.breachCount(), m.selfOperated()))
                .orElseGet(() -> new GoodsVO.MerchantBriefVO(entityNo, "", "", 0d, 0, false, 0, false));
    }

    public static GoodsVO.GroupBuyConfVO groupBuyConf(PrdGoods g) {
        return g.getGroupPriceMinor() == null || g.getGroupMinCount() == null
                ? null : new GoodsVO.GroupBuyConfVO(g.getGroupMinCount(), g.getGroupPriceMinor());
    }

    public List<GoodsVO.GoodsParamVO> params(String raw) {
        return read(raw, new TypeReference<List<GoodsVO.GoodsParamVO>>() { }, List.of());
    }

    public Map<String, String> stringMap(String raw) {
        return read(raw, new TypeReference<Map<String, String>>() { }, Map.of());
    }

    private GoodsVO.SkuVO sku(PrdSku s, Long flash, int available) {
        long own = ownPrice(s);
        return new GoodsVO.SkuVO(s.getSkuNo(), strings(s.getOptionValues()), s.getSpec(), flash != null ? flash : own,
                flash != null ? Long.valueOf(own) : s.getOriginPrice(), Math.max(available, 0), s.getNominalGram(),
                null, null, null, null, null, s.getSaleUnit());
    }

    private List<String> strings(String raw) {
        return read(raw, new TypeReference<List<String>>() { }, List.of());
    }

    private List<GoodsVO.SpecGroupVO> specGroups(String raw) {
        return read(raw, new TypeReference<List<GoodsVO.SpecGroupVO>>() { }, List.of());
    }

    private <T> T read(String raw, TypeReference<T> type, T empty) {
        if (raw == null || raw.isBlank()) {
            return empty;
        }
        try {
            return json.readValue(raw, type);
        } catch (RuntimeException e) {
            return empty; // 脏 JSON 不让整件商品读失败
        }
    }

    private static long ownPrice(PrdSku s) {
        return s.getPrice() == null ? 0L : s.getPrice();
    }

    private static Boolean flag(Integer v) {
        return v == null ? null : v == 1;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
