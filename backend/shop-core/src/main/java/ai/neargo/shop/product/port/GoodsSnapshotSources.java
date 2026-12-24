package ai.neargo.shop.product.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.mapper.StoreSnapshotSqlMapper;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.product.service.SkuListPrices;
import ai.neargo.shop.spi.store.StoreGoodsSnapshotPort;
import ai.neargo.shop.spi.store.StoreSnapshotSource;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

/**
 * 收银机离线快照 · 美业服务项目与店售商品（TDD-手持收银机离线同步-第一批）。
 * 两类共用一段 SQL，只按商品类型分：服务 = {@code SERVICE}，商品 = {@code NORMAL / FRESH}。
 * 同一段 SQL 也给餐饮插件取菜单商品行（{@link StoreGoodsSnapshotPort}）。
 *
 * <p>SKU 以本市场那一行为准（{@code shop.merchant.default-market}，与 {@code DishOfferQueryPortImpl} 同口径）。
 */
@Configuration
public class GoodsSnapshotSources {
    private final String market;
    private final SkuListPrices listPrices;

    public GoodsSnapshotSources(@Value("${shop.merchant.default-market:CN}") String market, SkuListPrices listPrices) {
        this.listPrices = listPrices;
        this.market = market.trim().toUpperCase(Locale.ROOT);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ServiceItem(String itemNo, String goodsNo, String name, long priceMinor, String updatedAt,
                              Integer durationMinutes, String categoryNo, String categoryName, boolean deleted) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProductItem(String skuNo, String goodsNo, String name, long priceMinor, String updatedAt,
                              String barcode, Integer stock, String categoryNo, String categoryName, boolean deleted) {}

    @Bean
    StoreSnapshotSource beautyServicesSnapshot(StoreSnapshotSqlMapper rows) {
        return source("beauty-services", rows, List.of(GoodsKinds.TYPE_SERVICE), (r, price) -> new ServiceItem(
                r.skuNo(), r.goodsNo(), r.title(), price, iso(r.changedAt()), r.durationMin(),
                r.categoryNo(), r.categoryName(), gone(r)));
    }

    @Bean
    StoreSnapshotSource beautyProductsSnapshot(StoreSnapshotSqlMapper rows) {
        return source("beauty-products", rows, List.of(GoodsKinds.TYPE_NORMAL, GoodsKinds.TYPE_FRESH), (r, price) -> new ProductItem(
                r.skuNo(), r.goodsNo(), r.title(), price, iso(r.changedAt()), r.barcode(), r.stock(),
                r.categoryNo(), r.categoryName(), gone(r)));
    }

    @Bean
    StoreGoodsSnapshotPort storeGoodsSnapshotPort(StoreSnapshotSqlMapper rows) {
        return (scope, goodsNos, includeGone, afterSkuNo, limit) -> goodsNos.isEmpty() ? List.of()
                : priced(scope.storeNo(), DataScopeContext.executeWithoutScope(() -> rows.page(scope.tenantNo(),
                        scope.entityNo(), scope.storeNo(), market, null, goodsNos, includeGone, true, null, null,
                        afterSkuNo, limit)), (r, price) -> new StoreGoodsSnapshotPort.GoodsRow(r.skuNo(), r.goodsNo(),
                        r.title(), price, r.categoryNo(), r.categoryName(), gone(r), r.changedAt()));
    }

    private StoreSnapshotSource source(String kind, StoreSnapshotSqlMapper rows, List<String> types,
                                       BiFunction<StoreSnapshotSqlMapper.Row, Long, Object> item) {
        return new StoreSnapshotSource() {
            @Override
            public String kind() {
                return kind;
            }

            @Override
            public List<Row> page(Scope scope, Window window, int limit) {
                return priced(scope.storeNo(), DataScopeContext.executeWithoutScope(() -> rows.page(scope.tenantNo(),
                                scope.entityNo(), scope.storeNo(), market, types, null, window.incremental(), false,
                                window.since(), window.afterChangedAt(), window.afterKey(), limit)),
                        (r, price) -> new Row(r.changedAt(), r.skuNo(), item.apply(r, price)));
            }
        };
    }

    /** 一页商品行配上标价，没标价按 0 */
    private <T> List<T> priced(String storeNo, List<StoreSnapshotSqlMapper.Row> page,
                               BiFunction<StoreSnapshotSqlMapper.Row, Long, T> item) {
        var catalogPrices = listPrices.catalogPrices(storeNo, page.stream().map(StoreSnapshotSqlMapper.Row::skuNo).toList());
        return page.stream().map(r -> item.apply(r,
                SkuListPrices.pick(catalogPrices.get(r.skuNo()), r.storePrice(), r.skuPrice()).orZero())).toList();
    }

    private static boolean gone(StoreSnapshotSqlMapper.Row r) {
        return !Integer.valueOf(0).equals(r.gone());
    }

    static String iso(LocalDateTime t) {
        return t.atZone(ZoneId.systemDefault()).toInstant().toString();
    }
}
