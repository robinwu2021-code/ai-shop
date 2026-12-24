package ai.neargo.shop.product.service;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.mapper.CatalogPriceSqlMapper;
import ai.neargo.shop.spi.product.SkuPriceSource;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 某店某 SKU 标多少钱：取价顺序只写在 {@link #pick} 这一处（TDD-取价顺序统一）。
 *
 * <p>目录内售价 → 门店价 → SKU 默认价，前一层没有才看后一层。「没有」指没填；填 0 是有价，卖 0 元。
 * 这里只管标价，限时特价、券、税、费都在它之后。{@code ListPriceOrderSingleSourceTest} 守着别处不再自己判先后。
 */
@Component
public class SkuListPrices {

    private final StoreSkuMapper storeSkus;
    private final CatalogPriceSqlMapper catalogs;
    private final Clock clock;

    @Autowired
    public SkuListPrices(StoreSkuMapper storeSkus, CatalogPriceSqlMapper catalogs) {
        this(storeSkus, catalogs, Clock.systemUTC());
    }

    public SkuListPrices(StoreSkuMapper storeSkus, CatalogPriceSqlMapper catalogs, Clock clock) {
        this.storeSkus = storeSkus;
        this.catalogs = catalogs;
        this.clock = clock;
    }

    /** 标价与它取自哪一层；三层都没填时 amount 为空 */
    public record ListPrice(Long amount, SkuPriceSource source) {

        public boolean known() {
            return amount != null;
        }

        /** 给只能装数字的读方：没标价按 0 */
        public long orZero() {
            return amount == null ? 0L : amount;
        }
    }

    /** 取价顺序。三个入参依次是目录内售价、门店价、SKU 默认价，没填传 null */
    public static ListPrice pick(Long catalogPrice, Long storePrice, Long skuPrice) {
        if (catalogPrice != null) {
            return new ListPrice(catalogPrice, SkuPriceSource.CATALOG_PRICE);
        }
        if (storePrice != null) {
            return new ListPrice(storePrice, SkuPriceSource.STORE_PRICE);
        }
        return new ListPrice(skuPrice, SkuPriceSource.ENTITY_SKU);
    }

    /**
     * 一批 SKU 的标价，每个 SKU 按它自己那家店取。
     *
     * @param skus       同一市场的 SKU 行，每个 SKU 一行
     * @param storeOfSku SKU 号 → 门店号；不在里面的只看默认价
     */
    public Map<String, ListPrice> of(String market, Collection<PrdSku> skus, Map<String, String> storeOfSku) {
        Layers set = layers(market, new HashSet<>(storeOfSku.values()), storeOfSku.keySet(),
                (place, skuNo) -> place.storeNo().equals(storeOfSku.get(skuNo)));
        Map<String, ListPrice> out = new HashMap<>();
        for (PrdSku sku : skus) {
            String no = sku.getSkuNo();
            out.put(no, pick(set.catalog().get(no), set.store().get(no), sku.getPrice()));
        }
        return out;
    }

    /**
     * 门店自己定过价的 SKU（目录内售价或门店价）；只有默认价的不出现。
     *
     * @param storeByEntity 主体号 → 门店号，别的主体、别的店的价不会串进来
     */
    public Map<String, Long> setByStore(String market, Map<String, String> storeByEntity, Collection<String> skuNos) {
        Set<String> stores = new HashSet<>(storeByEntity.values());
        stores.removeIf(no -> no == null || no.isBlank());
        Layers set = layers(market, stores, skuNos,
                (place, skuNo) -> place.storeNo().equals(storeByEntity.get(place.entityNo())));
        Set<String> priced = new HashSet<>(set.catalog().keySet());
        priced.addAll(set.store().keySet());
        Map<String, Long> out = new HashMap<>();
        priced.forEach(no -> out.put(no, pick(set.catalog().get(no), set.store().get(no), null).amount()));
        return out;
    }

    /** 一家店此刻的目录内售价：给已经自己取到门店价与默认价、只差这一层的读方，取到后仍交给 {@link #pick} */
    public Map<String, Long> catalogPrices(String storeNo, Collection<String> skuNos) {
        return catalogLayer(Set.of(storeNo), skuNos, (place, skuNo) -> true);
    }

    private record Place(String entityNo, String storeNo) {
    }

    private record Layers(Map<String, Long> catalog, Map<String, Long> store) {
    }

    private Layers layers(String market, Collection<String> storeNos, Collection<String> skuNos,
            BiPredicate<Place, String> mine) {
        if (storeNos.isEmpty() || skuNos.isEmpty()) {
            return new Layers(Map.of(), Map.of());
        }
        List<PrdStoreSku> rows = DataScopeContext.executeWithoutScope(() -> storeSkus.selectList(
                Wrappers.<PrdStoreSku>lambdaQuery().in(PrdStoreSku::getSkuNo, skuNos)
                        .in(PrdStoreSku::getStoreNo, storeNos).eq(PrdStoreSku::getMarket, market)));
        Map<String, Long> store = new HashMap<>();
        for (PrdStoreSku r : rows) {
            if (r.getPrice() != null && mine.test(new Place(r.getEntityNo(), r.getStoreNo()), r.getSkuNo())) {
                store.put(r.getSkuNo(), r.getPrice());
            }
        }
        return new Layers(catalogLayer(storeNos, skuNos, mine), store);
    }

    /** 同一个 SKU 在几份生效的目录里都标了价时取优先级高的，再同就按目录号定，保证每次取到同一个 */
    private Map<String, Long> catalogLayer(Collection<String> storeNos, Collection<String> skuNos,
            BiPredicate<Place, String> mine) {
        if (skuNos.isEmpty()) {
            return Map.of();
        }
        Instant at = clock.instant();
        Map<String, Long> out = new HashMap<>();
        DataScopeContext.executeWithoutScope(
                        () -> catalogs.effective(storeNos, skuNos, LocalDateTime.ofInstant(at, ZoneOffset.UTC)))
                .stream().filter(r -> inValidDates(r, at))
                .filter(r -> mine.test(new Place(r.entityNo(), r.storeNo()), r.skuNo()))
                .sorted(Comparator.comparingInt((CatalogPriceSqlMapper.Row r) -> r.priority() == null ? 0 : r.priority())
                        .reversed().thenComparing(CatalogPriceSqlMapper.Row::catalogNo))
                .forEach(r -> out.putIfAbsent(r.skuNo(), r.price()));
        return out;
    }

    /** 起止日都含当天，按目录自己的时区算；没写时区按服务器时区 */
    private static boolean inValidDates(CatalogPriceSqlMapper.Row r, Instant at) {
        LocalDate today = LocalDate.ofInstant(at, r.timezone() == null ? ZoneId.systemDefault() : ZoneId.of(r.timezone()));
        return (r.validFrom() == null || !today.isBefore(r.validFrom()))
                && (r.validTo() == null || !today.isAfter(r.validTo()));
    }
}
