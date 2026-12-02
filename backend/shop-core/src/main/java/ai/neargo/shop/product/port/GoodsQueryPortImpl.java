package ai.neargo.shop.product.port;

import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import ai.neargo.shop.product.service.impl.GoodsServiceImpl;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CustomerParty;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** {@link GoodsQueryPort} 实现。查询同样要豁免数据域，理由见 {@link GoodsServiceImpl} 类注释。 */
@Component
public class GoodsQueryPortImpl implements GoodsQueryPort {

    /**
     * 本市场：SKU 以这个市场的那一行为准。按部署配置 {@code shop.merchant.default-market}（正式环境 TW），
     * 不写死；没配时与 {@code StoreMarkets} 一样回落 CN。手工构造（单测）时也是 CN。
     */
    private String homeMarket = "CN";

    @Value("${shop.merchant.default-market:CN}")
    void setHomeMarket(String market) {
        this.homeMarket = market.trim().toUpperCase(Locale.ROOT);
    }

    private final SkuMapper skuMapper;
    private final GoodsMapper goodsMapper;
    private final ObjectMapper json;
    /** 限时特价要覆盖售价。product → marketing 走 Port，不直连（ArchUnit 守着） */
    private final CampaignPort campaignPort;

    /** 门店价：取价入口唯一的覆盖层来源 */
    private final ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper storePriceMapper;

    /** 门店级上下架：这一列此前在买家链路上**没有任何读者**，见 {@link #storeOffSale} */
    private final ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper storeGoodsMapper;
    /** 店级库存的唯一一份判据（覆盖层规则） */
    private final ai.neargo.shop.product.service.StoreStockReader storeStockReader;

    public GoodsQueryPortImpl(SkuMapper skuMapper, GoodsMapper goodsMapper, ObjectMapper json,
                              ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper storePriceMapper,
                              ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper storeGoodsMapper,
                              CampaignPort campaignPort,
                              ai.neargo.shop.product.service.StoreStockReader storeStockReader) {
        this.storeStockReader = storeStockReader;
        this.storePriceMapper = storePriceMapper;
        this.storeGoodsMapper = storeGoodsMapper;
        this.skuMapper = skuMapper;
        this.goodsMapper = goodsMapper;
        this.json = json;
        this.campaignPort = campaignPort;
    }

    /** 默认库存行（主体池优先、其次所属门店）的手写 SQL */
    private ai.neargo.shop.product.mapper.SkuSqlMapper skuSql;

    @org.springframework.beans.factory.annotation.Autowired
    public void setSkuSql(ai.neargo.shop.product.mapper.SkuSqlMapper skuSql) {
        this.skuSql = skuSql;
    }

    /**
     * 商品草稿：只给待审看板用 —— 在售商品提交的草稿待审时 live 行保持 APPROVED，
     * 积压只能从提交历史里的待审草稿数出来（批次 2-f）。setter 注入：构造函数被切片测试直接 new，缺了就只数商品行。
     */
    private ai.neargo.shop.store.mapper.GoodsMappers.GoodsRevisionMapper draftMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDraftMapper(ai.neargo.shop.store.mapper.GoodsMappers.GoodsRevisionMapper draftMapper) {
        this.draftMapper = draftMapper;
    }

    @Override
    public java.util.Optional<String> firstStoreThatCanFulfil(
            String merchantNo, List<String> storeNosInPreference, Map<String, Integer> skuQty) {
        if (storeNosInPreference == null || storeNosInPreference.isEmpty()) {
            return java.util.Optional.empty();
        }
        if (skuQty == null || skuQty.isEmpty()) {
            // 没有件就没有可判的东西 —— 退回第一顺位，行为与加这道闸之前相同
            return java.util.Optional.of(storeNosInPreference.get(0));
        }
        List<String> skuNos = List.copyOf(skuQty.keySet());
        // 在架判的是**商品**不是 SKU：店级上下架的粒度是货，一件货下架则它的全部规格都不卖
        Map<String, String> goodsOfSku = new HashMap<>();
        /*
         * **开着预售的主体级 SKU 不按现货判**（P-3.3.1）：预售的意思就是「现在没现货也能卖」，
         * StockPort.lock 现货不够会回落到额度。这里只按现货判，纯预售的货（现货 0）一家店都选不出，
         * 当场 20001 —— 额度成了摆设。只认「开着」不认「还剩几件」，理由与用总库存相同：
         * 落店一单跑好几趟，额度在中间那趟已被本单自己占掉；够不够由 lockPresale 的条件更新把关。
         * 按店管的 SKU 不回落（lock 也不回落：给没设库存的店叠主体额度等于开后门），所以照旧按店判。
         */
        java.util.Set<String> presaleOpen = new java.util.HashSet<>();
        LocalDateTime now = LocalDateTime.now();
        for (PrdSku s : DataScopeContext.executeWithoutScope(() -> skuMapper.selectList(
                Wrappers.<PrdSku>lambdaQuery().in(PrdSku::getSkuNo, skuNos)))) {
            goodsOfSku.put(s.getSkuNo(), s.getGoodsNo());
            if (nz(s.getPresaleQuota()) > 0 && (s.getCutoffAt() == null || s.getCutoffAt().isAfter(now))
                    && !storeStockReader.managedByStore(s.getSkuNo())) {
                presaleOpen.add(s.getSkuNo());
            }
        }
        for (String storeNo : storeNosInPreference) {
            if (storeNo == null || storeNo.isBlank()) {
                continue;
            }
            /*
             * 逐店问两件事。**顺序无所谓、但两件都要问** ——
             * 只判在架会把单发给一家摆着牌子却没货的店，只判有货会发给一家已经下架的店。
             */
            /*
             * **总库存，不是可售量**：落店解析在一次下单里会跑好几趟，
             * 而可售量在中间那趟之后已经被本单自己锁走了（见 StoreStockReader#total）。
             */
            Map<String, Integer> avail = storeStockReader.total(skuNos, storeNo);
            java.util.Set<String> offHere = storeOffSale(java.util.Map.of(merchantNo, storeNo),
                    List.copyOf(new java.util.HashSet<>(goodsOfSku.values())));
            boolean ok = true;
            for (Map.Entry<String, Integer> e : skuQty.entrySet()) {
                String goodsNo = goodsOfSku.get(e.getKey());
                if (goodsNo != null && offHere.contains(goodsNo)) {
                    ok = false;
                    break;
                }
                if (avail.getOrDefault(e.getKey(), 0) < nz(e.getValue()) && !presaleOpen.contains(e.getKey())) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                return java.util.Optional.of(storeNo);
            }
        }
        return java.util.Optional.empty();
    }

    @Override
    public java.util.Optional<SkuSnapshot> snapshotOfGoods(String goodsNo) {
        if (goodsNo == null || goodsNo.isBlank()) {
            return java.util.Optional.empty();
        }
        // 取首个 SKU：开团、分享这类「以商品为单位」的动作只需要一份代表性的价与库存
        PrdSku sku = DataScopeContext.executeWithoutScope(() ->
                skuMapper.selectOne(Wrappers.<PrdSku>lambdaQuery()
                        .eq(PrdSku::getGoodsNo, goodsNo)
                        .eq(PrdSku::getMarket, homeMarket)
                        .orderByAsc(PrdSku::getId)
                        .last("limit 1")));
        if (sku == null) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.ofNullable(snapshot(List.of(sku.getSkuNo())).get(sku.getSkuNo()));
    }

    @Override
    public Map<String, SkuSnapshot> snapshot(List<String> skuNos) {
        return snapshot(skuNos, Map.of());
    }

    @Override
    public Map<String, Long> storePrices(Map<String, String> storeByEntity, List<String> skuNos) {
        if (storeByEntity == null || storeByEntity.isEmpty() || skuNos == null || skuNos.isEmpty()) {
            return Map.of();
        }
        List<String> storeNos = storeByEntity.values().stream()
                .filter(no -> no != null && !no.isBlank()).distinct().toList();
        if (storeNos.isEmpty()) {
            return Map.of();
        }
        /*
         * 一次查完再按主体过滤，而不是按店逐次查：一单最多几家商家，
         * 而「多查几行再丢掉」比「多打几次库」便宜得多。
         */
        List<ai.neargo.shop.store.entity.PrdStoreSku> rows =
                DataScopeContext.executeWithoutScope(() -> storePriceMapper.selectList(
                        Wrappers.<ai.neargo.shop.store.entity.PrdStoreSku>lambdaQuery()
                                .in(ai.neargo.shop.store.entity.PrdStoreSku::getSkuNo, skuNos)
                                .in(ai.neargo.shop.store.entity.PrdStoreSku::getStoreNo, storeNos)
                                .eq(ai.neargo.shop.store.entity.PrdStoreSku::getMarket, homeMarket)));
        Map<String, Long> out = new HashMap<>();
        for (var r : rows) {
            // 只认「这家主体这一单要走的那家店」的行：别的店的价不该串进来
            if (r.getPrice() != null && r.getStoreNo().equals(storeByEntity.get(r.getEntityNo()))) {
                out.put(r.getSkuNo(), r.getPrice());
            }
        }
        return out;
    }

    /** 在售商品的 SKU 逐个按门店口径取可售量（{@code StoreStockReader}），数 ≤ 阈值的；规则与进销存问答的低库存清单相同 */
    @Override
    public long lowStockCount(String entityNo, String storeNo, int threshold) {
        List<String> onSale = DataScopeContext.executeWithoutScope(() -> goodsMapper.selectList(
                        Wrappers.<PrdGoods>lambdaQuery().select(PrdGoods::getGoodsNo)
                                .eq(PrdGoods::getEntityNo, entityNo).eq(PrdGoods::getOnSale, true)))
                .stream().map(PrdGoods::getGoodsNo).toList();
        if (onSale.isEmpty()) {
            return 0;
        }
        List<String> skuNos = DataScopeContext.executeWithoutScope(() -> skuMapper.selectList(
                        Wrappers.<PrdSku>lambdaQuery().select(PrdSku::getSkuNo)
                                .eq(PrdSku::getEntityNo, entityNo).in(PrdSku::getGoodsNo, onSale)))
                .stream().map(PrdSku::getSkuNo).toList();
        Map<String, Integer> available = storeStockReader.available(skuNos, storeNo);
        return skuNos.stream().filter(no -> available.getOrDefault(no, 0) <= threshold).count();
    }

    /**
     * 这一单要落的那家店里，哪些商品是<b>不卖</b>的。
     *
     * <p>判据与 {@code MerchantGoodsServiceImpl.storeOnSale} 逐条同款（三态语义）：
     * <ul>
     *   <li>这件货一条店级行都没有 → 跟随主体级 {@code prd_goods.on_sale}，不进这个集合
     *   <li>有了任意一条 → 整体转店级管理，<b>本店那行是 false、或者本店根本没有行</b>，都算不卖
     * </ul>
     *
     * <p><b>为什么两种长相都要认。</b> 线上（虹选科技，4 店 15 件）两种都存在：
     * 香梨只在鲜果两店有行，在粮油店<b>没有行</b>；金龙鱼四店都有行，
     * 鲜果两店那行是 {@code on_sale=0}。只认「有行且为 0」的话，
     * 香梨在粮油店照样能被买走；只认「有没有行」的话，金龙鱼在鲜果店照样能被买走。
     *
     * <p>这一列此前在买家链路上<b>没有任何读者</b>：列表的可见性按它算（所以搜不到），
     * 而详情直链与下单校验读的都是主体总闸 —— 店主在 A 店点了下架，
     * 货从列表里消失了，分享链接却照样下单成功，且不报任何错。
     *
     * @param storeByEntity 主体号 → 这一单在这家主体落的门店号；空表示没有门店上下文，
     *                      此时返回空集（行为与改造前逐字相同）
     */
    private java.util.Set<String> storeOffSale(Map<String, String> storeByEntity, List<String> goodsNos) {
        if (storeByEntity == null || storeByEntity.isEmpty() || goodsNos.isEmpty()) {
            return java.util.Set.of();
        }
        List<ai.neargo.shop.store.entity.PrdCatalogItem> rows =
                DataScopeContext.executeWithoutScope(() -> storeGoodsMapper.selectList(
                        ai.neargo.shop.product.policy.CatalogItems.storeLevel()
                                .in(ai.neargo.shop.store.entity.PrdCatalogItem::getGoodsNo, goodsNos)));
        if (rows.isEmpty()) {
            return java.util.Set.of();
        }
        // 先分组：一次遍历同时得到「哪些货按店管理」与「本店哪些在卖」
        java.util.Set<String> managed = new java.util.HashSet<>();
        java.util.Set<String> onHere = new java.util.HashSet<>();
        for (var r : rows) {
            managed.add(r.getGoodsNo());
            if (Integer.valueOf(1).equals(r.getEnabled())
                    && r.getStoreNo() != null
                    && r.getStoreNo().equals(storeByEntity.get(r.getEntityNo()))) {
                onHere.add(r.getGoodsNo());
            }
        }
        managed.removeAll(onHere);
        return managed;
    }

    @Override
    public Map<String, SkuSnapshot> snapshot(List<String> skuNos, Map<String, String> storeByEntity) {
        return snapshots(null, skuNos, storeByEntity);
    }

    @Override
    public Map<String, SkuSnapshot> snapshotFor(
            String buyerNo, List<String> skuNos, Map<String, String> storeByEntity) {
        if (buyerNo == null || buyerNo.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return snapshots(buyerNo, skuNos, storeByEntity);
    }

    @Override
    public Map<String, SkuSnapshot> snapshotForCounter(
            CustomerParty party, List<String> skuNos, Map<String, String> storeByEntity) {
        if (party == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return snapshots(party.userNo(), skuNos, storeByEntity, party);
    }

    private Map<String, SkuSnapshot> snapshots(
            String buyerNo, List<String> skuNos, Map<String, String> storeByEntity) {
        return snapshots(buyerNo, skuNos, storeByEntity, null);
    }

    private Map<String, SkuSnapshot> snapshots(String buyerNo, List<String> skuNos,
            Map<String, String> storeByEntity, CustomerParty party) {
        return snapshots(buyerNo, skuNos, storeByEntity, party, null);
    }

    @Override
    public SkuSnapshot bookingSnapshot(String entity, String store, String sku) {
        return snapshots(null, List.of(sku), Map.of(entity, store), null, new BookingScope(entity, store)).get(sku);
    }

    private record BookingScope(String entity, String store) { }

    private Map<String, SkuSnapshot> snapshots(String buyerNo, List<String> skuNos,
            Map<String, String> storeByEntity, CustomerParty party, BookingScope booking) {
        if (skuNos == null || skuNos.isEmpty()) {
            return Map.of();
        }
        /*
         * ★ 显式豁免：这是**下单与购物车共用的唯一价格入口**，调用方是 C 端会话（SELF 维度）。
         * prd_sku 登记 MERCHANT 锚点之后不豁免就是 1=0 —— 症状是「购物车空了、下单说商品不存在」，
         * 而日志干净。同一个类里 snapshotOfGoods 一直是豁免的，这一条漏了。
         */
        List<PrdSku> skus = DataScopeContext.executeWithoutScope(() ->
                skuMapper.selectList(Wrappers.<PrdSku>lambdaQuery()
                        .in(PrdSku::getSkuNo, skuNos)
                        .eq(PrdSku::getMarket, homeMarket)));
        if (skus.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> availableOf = DataScopeContext.executeWithoutScope(() -> skuSql.defaultAvailable(skus));

        List<String> goodsNos = skus.stream().map(PrdSku::getGoodsNo).distinct().toList();
        Map<String, PrdGoods> goodsMap = DataScopeContext.executeWithoutScope(() ->
                        goodsMapper.selectList(Wrappers.<PrdGoods>lambdaQuery().in(PrdGoods::getGoodsNo, goodsNos)))
                .stream().collect(Collectors.toMap(PrdGoods::getGoodsNo, Function.identity(), (a, b) -> a));

        /*
         * 限时特价：**在这里覆盖价格，而不是在调用方**。
         *
         * <p>snapshot() 是下单、预览、购物车三条路共用的唯一价格入口 ——
         * 放在这里，三条路自动一致；放在调用方就要改三处，而漏掉一处的症状是
         * 「购物车显示特价、下单按原价扣钱」，最难查的那类。
         *
         * <p>下单时**重新查一次**而不是信端上传来的价：活动可能在用户
         * 加购之后、提交之前结束。以下单那一刻为准是唯一说得清的口径。
         */
        /*
         * 多规格商品**不套用**商品级特价：活动价只有一个，套上去会把
         * 20 斤装拉到 10 斤装的价。这是防御历史数据 —— 新建活动已经在
         * CampaignService 里拦住了，但库里可能已经有这种活动。
         *
         * 宁可「特价不生效」也不能「按错的价卖」：前者商家会来问，后者没人会发现。
         */
        Map<String, Integer> counts = skuCounts(goodsNos);
        Map<String, CampaignPort.PriceOffer> flash;
        if (booking != null) {
            if (goodsNos.stream().anyMatch(no -> !scopedBookingService(goodsMap.get(no), booking))) {
                return Map.of();
            }
            flash = new HashMap<>(campaignPort.bookingFlashOffers(booking.entity(), booking.store(), goodsNos));
        } else if (party != null) {
            flash = new HashMap<>();
        } else {
            flash = new HashMap<>(buyerNo == null ? campaignPort.flashOffers(goodsNos)
                    : campaignPort.flashOffersFor(buyerNo, goodsNos));
        }
        flash.keySet().removeIf(no -> counts.getOrDefault(no, 1) > 1);

        /*
         * 门店价：**基准价的覆盖层，落在特价之前**（批 C）。
         *
         * 顺序不能反 —— 反了就是「活动期间按门店价卖」，而活动是平台承诺给买家的。
         * 没有门店行的 SKU 保持主体价（fail-back），与库存的「无行视为 0」刻意相反：
         * 价格视为 0 就是白送。
         */
        /*
         * ★ 每件货按**它自己的门店**取（V384，ADR-031）：商品只属于一家门店，
         * 同一主体两家店的货进同一单时，各按各的店取价与上下架。没有归属的（测试种子）
         * 才按调用方给的「主体 → 门店」。
         */
        Map<String, String> storeOfGoods = new HashMap<>();
        for (PrdGoods g : goodsMap.values()) {
            String st = g.getStoreNo() != null && !g.getStoreNo().isBlank() ? g.getStoreNo()
                    : storeByEntity == null ? null : storeByEntity.get(g.getEntityNo());
            if (st != null && !st.isBlank()) {
                storeOfGoods.put(g.getGoodsNo(), st);
            }
        }
        Map<String, Long> storePrice = storePricesAt(skus, storeOfGoods);

        /*
         * 门店级下架：与门店价同一个覆盖层，但**方向相反** ——
         * 价格「没有行就用主体价」，上下架「有行的商品，没有本店那行就是不卖」。
         * 相反是对的：价格取错是白送，上下架取错是把店主已经下掉的货接着卖。
         */
        java.util.Set<String> offHere = storeOffSaleAt(storeOfGoods);

        Map<String, SkuSnapshot> result = new HashMap<>();
        for (PrdSku sku : skus) {
            PrdGoods g = goodsMap.get(sku.getGoodsNo());
            if (g == null) {
                continue;
            }
            int available = availableOf.getOrDefault(sku.getSkuNo(), 0);
            long basePrice = storePrice.getOrDefault(sku.getSkuNo(), sku.getPrice() == null ? 0L : sku.getPrice());
            CampaignPort.PriceOffer offer = flash.get(sku.getGoodsNo());
            boolean discounted = offer != null && offer.priceMinor() < basePrice;
            long price = discounted ? offer.priceMinor() : basePrice;
            result.put(sku.getSkuNo(), new SkuSnapshot(
                    sku.getSkuNo(), sku.getGoodsNo(), sku.getEntityNo(),
                    g.getTitle(), g.getCover(), sku.getSpec(), g.getType(), g.getCategoryNo(),
                    price,
                    Math.max(available, 0),
                    Integer.valueOf(1).equals(g.getOnSale()) && "APPROVED".equals(g.getAuditStatus())
                            && !offHere.contains(sku.getGoodsNo()),
                    readList(g.getFulfillments()),
                    g.getGroupPriceMinor(), g.getGroupMinCount(),
                    g.getSaleMode(), g.getLimitPerUser(), sku.getNominalGram(), g.getStoreNo(),
                    discounted ? offer.activityNo() : null,
                    discounted && offer.activityNo() != null ? basePrice - price : 0));
        }
        return result;
    }

    private boolean scopedBookingService(PrdGoods goods, BookingScope booking) {
        return goods != null && ai.neargo.shop.product.policy.GoodsKinds.TYPE_SERVICE.equals(goods.getType())
                && booking.entity().equals(goods.getEntityNo()) && booking.store().equals(goods.getStoreNo());
    }

    /** 按每件货自己的门店取门店价（{@link #storePrices} 的逐件版：一单里同主体可能有两家店） */
    private Map<String, Long> storePricesAt(List<PrdSku> skus, Map<String, String> storeOfGoods) {
        if (storeOfGoods.isEmpty()) {
            return Map.of();
        }
        Map<String, String> storeOfSku = new HashMap<>();
        for (PrdSku s : skus) {
            String st = storeOfGoods.get(s.getGoodsNo());
            if (st != null) {
                storeOfSku.put(s.getSkuNo(), st);
            }
        }
        if (storeOfSku.isEmpty()) {
            return Map.of();
        }
        List<ai.neargo.shop.store.entity.PrdStoreSku> rows =
                DataScopeContext.executeWithoutScope(() -> storePriceMapper.selectList(
                        Wrappers.<ai.neargo.shop.store.entity.PrdStoreSku>lambdaQuery()
                                .in(ai.neargo.shop.store.entity.PrdStoreSku::getSkuNo, storeOfSku.keySet())
                                .in(ai.neargo.shop.store.entity.PrdStoreSku::getStoreNo,
                                        new java.util.HashSet<>(storeOfSku.values()))
                                .eq(ai.neargo.shop.store.entity.PrdStoreSku::getMarket, homeMarket)));
        Map<String, Long> out = new HashMap<>();
        for (var r : rows) {
            if (r.getPrice() != null && r.getStoreNo().equals(storeOfSku.get(r.getSkuNo()))) {
                out.put(r.getSkuNo(), r.getPrice());
            }
        }
        return out;
    }

    /** 按每件货自己的门店判店级下架（{@link #storeOffSale} 的逐件版，三态语义相同） */
    private java.util.Set<String> storeOffSaleAt(Map<String, String> storeOfGoods) {
        if (storeOfGoods.isEmpty()) {
            return java.util.Set.of();
        }
        List<ai.neargo.shop.store.entity.PrdCatalogItem> rows =
                DataScopeContext.executeWithoutScope(() -> storeGoodsMapper.selectList(
                        ai.neargo.shop.product.policy.CatalogItems.storeLevel()
                                .in(ai.neargo.shop.store.entity.PrdCatalogItem::getGoodsNo, storeOfGoods.keySet())));
        java.util.Set<String> managed = new java.util.HashSet<>();
        java.util.Set<String> onHere = new java.util.HashSet<>();
        for (var r : rows) {
            managed.add(r.getGoodsNo());
            if (Integer.valueOf(1).equals(r.getEnabled()) && r.getStoreNo() != null
                    && r.getStoreNo().equals(storeOfGoods.get(r.getGoodsNo()))) {
                onHere.add(r.getGoodsNo());
            }
        }
        managed.removeAll(onHere);
        return managed;
    }

    /**
     * 待审积压。**两个数一起查**，见接口注释。
     *
     * <p><b>不绕数据域</b>。第一版写的是 `executeWithoutScope`（照抄了看板上
     * 「待审商家」那一格），理由是「看板是平台视角」。这个理由站不住：
     * 这张卡是**待办**，点进去落到 `/ops/goods/audit-queue`，而那条队列<b>是接域的</b>。
     * 绕开的后果是配了商家域的审核员看到「194 件待审」、点进去只有 3 件 ——
     * 卡片朝着「更吓人」的方向撒谎，而这正是 {@code OpsDataScopeFlowTest}
     * 开头那段说的「看着生效、实际没有的限制」的同一类问题。
     *
     * <p>接上之后卡片与队列对任何人都是同一个数。社区域 / 自提点域的运营会得到 0
     * （`prd_goods` 只有商家锚点，fail-closed），而他们的队列同样是 0 —— 仍然一致。
     */
    @Override
    public AuditBacklog auditBacklog() {
        /*
         * 一次聚合查询取两个数，**不把行捞出来数**。第一版是 selectList 之后
         * .size()：194 行时无所谓，但这是看板端点，每次打开都要跑，
         * 而积压变大正是这张卡存在的场景 —— 它最该省的时候最费。
         */
        Map<String, Object> row = goodsMapper.selectMaps(Wrappers.<PrdGoods>query()
                        .select("COUNT(*) AS cnt", "MIN(updated_at) AS oldest")
                        .eq("audit_status", "AUDITING")
                        .eq("deleted", 0))
                .stream().findFirst().orElse(Map.of());

        long cnt = row.get("cnt") instanceof Number n ? n.longValue() : 0L;
        /*
         * 在售商品提交的草稿：待审记在提交历史的草稿行上（SUBMITTED，批次 2-f 起），live 行保持 APPROVED 照卖旧版。
         * 与待审队列同一个口径（MerchantGoodsServiceImpl#auditQueue），同样不绕数据域
         * （prd_goods_revision 也按 MERCHANT 登记了）—— 卡片与队列对任何人都得是同一个数。
         */
        Map<String, Object> drafts = draftMapper == null ? Map.of()
                : draftMapper.selectMaps(Wrappers.<ai.neargo.shop.store.entity.PrdGoodsRevision>query()
                                .select("COUNT(*) AS cnt", "MIN(updated_at) AS oldest")
                                .eq("status", ai.neargo.shop.product.policy.RevisionStates.SUBMITTED)
                                .eq("deleted", 0))
                        .stream().findFirst().orElse(Map.of());
        cnt += drafts.get("cnt") instanceof Number n ? n.longValue() : 0L;
        if (cnt == 0L) {
            return new AuditBacklog(0L, 0L);
        }
        /*
         * 用 `updated_at` 而不是 `created_at`：商家改一版重新提交，
         * 等待是从**这一次提交**开始算的。用创建时间会把「刚改完又交上来」
         * 的那件也算成等了两周，而催的人会去催一件其实刚到的单子。
         */
        LocalDateTime at = earlier(toTime(row.get("oldest")), toTime(drafts.get("oldest")));
        long days = at == null ? 0L
                : Math.max(0L, java.time.Duration.between(at, LocalDateTime.now()).toDays());
        return new AuditBacklog(cnt, days);
    }

    private static LocalDateTime toTime(Object v) {
        return v instanceof LocalDateTime t ? t
                : v instanceof java.sql.Timestamp ts ? ts.toLocalDateTime() : null;
    }

    private static LocalDateTime earlier(LocalDateTime a, LocalDateTime b) {
        return a == null ? b : b == null ? a : a.isBefore(b) ? a : b;
    }

    @Override
    public Map<String, Integer> skuCounts(java.util.Collection<String> goodsNos) {
        if (goodsNos == null || goodsNos.isEmpty()) {
            return Map.of();
        }
        List<PrdSku> all = DataScopeContext.executeWithoutScope(() ->
                skuMapper.selectList(Wrappers.<PrdSku>lambdaQuery()
                        .in(PrdSku::getGoodsNo, goodsNos)
                        .eq(PrdSku::getMarket, homeMarket)));
        Map<String, Integer> out = new HashMap<>();
        for (PrdSku s : all) {
            out.merge(s.getGoodsNo(), 1, Integer::sum);
        }
        return out;
    }

    @Override
    public java.util.Set<String> presaleGoods(java.util.Collection<String> goodsNos) {
        if (goodsNos == null || goodsNos.isEmpty()) {
            return java.util.Set.of();
        }
        return DataScopeContext.executeWithoutScope(() ->
                        skuMapper.selectList(Wrappers.<PrdSku>lambdaQuery()
                                .in(PrdSku::getGoodsNo, goodsNos)
                                .gt(PrdSku::getPresaleQuota, 0)))
                .stream().map(PrdSku::getGoodsNo).collect(java.util.stream.Collectors.toSet());
    }

    @Override
    public Map<String, String> freightTemplatesOf(java.util.Collection<String> goodsNos) {
        if (goodsNos == null || goodsNos.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new HashMap<>();
        for (PrdGoods g : DataScopeContext.executeWithoutScope(() ->
                goodsMapper.selectList(Wrappers.<PrdGoods>lambdaQuery()
                        .select(PrdGoods::getGoodsNo, PrdGoods::getFreightTemplateNo)
                        .in(PrdGoods::getGoodsNo, goodsNos)
                        .isNotNull(PrdGoods::getFreightTemplateNo)))) {
            if (g.getFreightTemplateNo() != null && !g.getFreightTemplateNo().isBlank()) {
                out.put(g.getGoodsNo(), g.getFreightTemplateNo());
            }
        }
        return out;
    }

    @Override
    public Map<String, java.util.Set<String>> restrictedProvincesOf(java.util.Collection<String> goodsNos) {
        if (goodsNos == null || goodsNos.isEmpty()) {
            return Map.of();
        }
        Map<String, java.util.Set<String>> out = new java.util.HashMap<>();
        for (PrdGoods g : DataScopeContext.executeWithoutScope(() ->
                goodsMapper.selectList(Wrappers.<PrdGoods>lambdaQuery()
                        .in(PrdGoods::getGoodsNo, goodsNos)
                        .isNotNull(PrdGoods::getRestrictedRegions)))) {
            List<String> codes = readList(g.getRestrictedRegions());
            if (!codes.isEmpty()) {
                out.put(g.getGoodsNo(), new java.util.HashSet<>(codes));
            }
        }
        return out;
    }

    private List<String> readList(String jsonArray) {
        if (jsonArray == null || jsonArray.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(jsonArray, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
