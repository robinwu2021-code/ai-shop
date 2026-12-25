package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.service.MerchantGoodsService.Sku;
import ai.neargo.shop.product.service.MerchantGoodsService.SpecGroup;
import ai.neargo.shop.product.service.SpecLibraryService;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.ProductEvents.SkuRetired;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 保存一件商品的 SKU（与旧 {@code saveSkus} 同口径）：按 (sku_no, market) 逐行写价格（一个 SKU 三个市场就是三行），
 * 已有行只改目录元数据、带版本号；不再提交的 SKU 先整组预检再退役；新 SKU 设初始库存。
 */
@Component
public class GoodsSkuWriter {

    private static final int MAX_SKUS = 100;

    private final SkuMapper skus;
    private final SkuSqlMapper sql;
    private final SkuRetirementPreflight preflight;
    private final SkuStockSeeding seeding;
    private final SpecLibraryService library;
    private final MarketPort markets;
    private final GoodsSkuStock stock;
    private final OutboxEventBus events;
    private final ObjectMapper json;
    private final SkuBarcodeBook barcodes;

    public GoodsSkuWriter(SkuMapper skus, SkuSqlMapper sql, SkuRetirementPreflight preflight, SkuStockSeeding seeding,
                          SpecLibraryService library, MarketPort markets, GoodsSkuStock stock, OutboxEventBus events,
                          ObjectMapper json, SkuBarcodeBook barcodes) {
        this.barcodes = barcodes;
        this.skus = skus;
        this.sql = sql;
        this.preflight = preflight;
        this.seeding = seeding;
        this.library = library;
        this.markets = markets;
        this.stock = stock;
        this.events = events;
        this.json = json;
    }

    /**
     * 供发 SKU 变更事件。
     *
     * @param rows         写过的行（新建与更新）
     * @param initialStock 这次新建的 SKU 各填了多少库存
     */
    public record Saved(List<PrdSku> rows, Map<String, Integer> initialStock) {
    }

    /** 请求里没带编号的是新规格 */
    static boolean isNew(Sku sku) {
        return sku.skuNo() == null || sku.skuNo().isBlank();
    }

    /** @param taxPreset 门店预设税别，只给新规格用；空 = 税别留空 */
    public Saved save(String merchantNo, String goodsNo, String ownerStore, List<Sku> given,
                      List<SpecGroup> groups, TaxClass taxPreset) {
        if (given.size() > MAX_SKUS) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<PrdSku> existing = DataScopeContext.executeWithoutScope(() -> skus.selectList(Wrappers.<PrdSku>lambdaQuery()
                .eq(PrdSku::getGoodsNo, goodsNo)));
        // 第一笔账务改动之前做完整组退役预检
        preflight.check(merchantNo, goodsNo, existing, given);
        Map<String, PrdSku> byKey = new LinkedHashMap<>();
        existing.forEach(s -> byKey.put(s.getSkuNo() + "@" + s.getMarket(), s));
        Set<String> own = existing.stream().map(PrdSku::getSkuNo).collect(Collectors.toSet());
        Map<Integer, Map<String, String>> valueNoByDim = valueNosByGroup(merchantNo, groups);
        Set<String> knownMarkets = given.stream().anyMatch(s -> s.priceByMarket() != null) ? marketCodes() : Set.of();
        Map<String, Integer> initial = new LinkedHashMap<>();
        List<PrdSku> saved = new ArrayList<>();
        Set<String> kept = new HashSet<>();
        for (Sku sku : given) {
            // 别家或别件商品的 SKU 号不能借来改
            boolean isNew = isNew(sku);
            if (!isNew && !own.contains(sku.skuNo())) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            String skuNo = isNew ? BizKey.next(BizKey.SKU) : sku.skuNo();
            if (isNew && sku.stock() < 0) {
                throw BizException.of(ErrorCode.BAD_REQUEST); // 负数会让它一上架就欠着货
            }
            for (var price : prices(sku, knownMarkets).entrySet()) {
                String key = skuNo + "@" + price.getKey();
                // 税别只认本市场那一行
                TaxClass tax = isNew && stock.homeMarket().equals(price.getKey()) ? taxPreset : null;
                saved.add(writeRow(byKey.get(key), merchantNo, goodsNo, skuNo, price, sku, valueNoByDim, tax));
                kept.add(key);
            }
            if (isNew) {
                initial.put(skuNo, sku.stock());
            }
        }
        seeding.seedInitial(merchantNo, ownerStore, initial);
        Set<String> keptSkuNos = kept.stream().map(k -> k.substring(0, k.indexOf('@'))).collect(Collectors.toSet());
        retire(merchantNo, goodsNo, byKey, keptSkuNos);
        List<PrdSku> home = saved.stream().filter(r -> stock.homeMarket().equals(r.getMarket())).toList();
        barcodes.requireFree(merchantNo, ownerStore, goodsNo,
                home.stream().map(r -> new SkuBarcodeBook.Wanted(r.getSkuNo(), r.getBarcode())).toList());
        barcodes.follow(home);
        seeding.ensureStoreRows(merchantNo, keptSkuNos);
        return new Saved(saved, initial);
    }

    /** 在售商品存草稿时先查重：等到运营过审换版才发现撞码，商家已经不在场了 */
    public void requireBarcodesFree(PrdGoods live, List<Sku> given) {
        barcodes.requireFree(live.getEntityNo(), live.getStoreNo(), live.getGoodsNo(), given.stream()
                .filter(s -> s.barcode() != null)
                .map(s -> new SkuBarcodeBook.Wanted(SkuFields.blankToNull(s.skuNo(), null), SkuFields.blankToNull(s.barcode(), null)))
                .toList());
    }

    /** 本国市场价 + 其他市场价；市场码只认已登记的，价格不能为负 */
    private Map<String, Long> prices(Sku sku, Set<String> knownMarkets) {
        Map<String, Long> out = new LinkedHashMap<>();
        out.put(stock.homeMarket(), sku.price());
        if (sku.priceByMarket() != null) {
            if (!knownMarkets.containsAll(sku.priceByMarket().keySet())) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            out.putAll(sku.priceByMarket());
        }
        if (out.values().stream().anyMatch(p -> p == null || p < 0)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return out;
    }

    private PrdSku writeRow(PrdSku current, String merchantNo, String goodsNo, String skuNo, Map.Entry<String, Long> price,
                            Sku sku, Map<Integer, Map<String, String>> valueNoByDim, TaxClass tax) {
        boolean fresh = current == null;
        PrdSku row = fresh ? new PrdSku() : current;
        if (fresh) {
            row.setSkuNo(skuNo);
            row.setGoodsNo(goodsNo);
            row.setEntityNo(merchantNo);
            row.setMarket(price.getKey());
        }
        if (tax != null) {
            row.setTaxClass(tax.name());
            row.setPromotionEligible(1);
            row.setVersion(1L); // 0 留给「没配过」：配好的规格版本是 0 会试算不了
        }
        List<String> values = sku.optionValues() == null ? List.of() : sku.optionValues();
        row.setOptionValues(json.writeValueAsString(values));
        row.setOptionValueNos(json.writeValueAsString(valueNos(values, valueNoByDim)));
        row.setSpec(String.join(" · ", values));
        row.setPrice(price.getValue());
        SkuFields.apply(row, sku, price.getValue());
        int changed = DataScopeContext.executeWithoutScope(() -> fresh ? skus.insert(row) : sql.updateCatalogMetadata(row));
        if (changed != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (!fresh) {
            row.setVersion(Math.addExact(row.getVersion(), 1));
        }
        return row;
    }

    private void retire(String merchantNo, String goodsNo, Map<String, PrdSku> byKey, Set<String> keptSkuNos) {
        List<String> replacedBy = List.copyOf(keptSkuNos);
        Set<String> retired = new HashSet<>();
        for (var e : byKey.entrySet()) {
            String skuNo = e.getKey().substring(0, e.getKey().indexOf('@'));
            if (keptSkuNos.contains(skuNo)) {
                continue;
            }
            PrdSku row = e.getValue();
            int n = DataScopeContext.executeWithoutScope(() -> sql.retireUnencumbered(row.getId(), merchantNo, goodsNo,
                    row.getVersion()));
            if (n != 1) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            if (retired.add(skuNo)) {
                events.publish(new SkuRetired(skuNo, merchantNo, goodsNo, replacedBy));
            }
        }
    }

    private Map<Integer, Map<String, String>> valueNosByGroup(String merchantNo, List<SpecGroup> groups) {
        Map<Integer, Map<String, String>> out = new LinkedHashMap<>();
        for (int i = 0; groups != null && i < groups.size(); i++) {
            SpecGroup g = groups.get(i);
            if (g != null && g.templateNo() != null && !g.templateNo().isBlank()) {
                out.put(i, library.resolveValueNos(merchantNo, g.templateNo(), g.options()));
            }
        }
        return out;
    }

    private static List<String> valueNos(List<String> values, Map<Integer, Map<String, String>> byDim) {
        List<String> out = new ArrayList<>(values.size());
        for (int i = 0; i < values.size(); i++) {
            Map<String, String> m = byDim.get(i);
            out.add(m == null ? null : m.get(values.get(i)));
        }
        return out;
    }

    /** 每次保存查一次不缓存：运营端随时增删市场 */
    private Set<String> marketCodes() {
        return markets.all().stream().map(MarketPort.MarketBrief::market).collect(Collectors.toSet());
    }
}
