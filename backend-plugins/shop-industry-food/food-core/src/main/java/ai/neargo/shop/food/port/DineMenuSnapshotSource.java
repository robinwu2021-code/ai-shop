package ai.neargo.shop.food.port;

import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import ai.neargo.shop.spi.store.StoreGoodsSnapshotPort;
import ai.neargo.shop.spi.store.StoreSnapshotSource;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 收银机离线快照 · 餐饮菜单（TDD-手持收银机离线同步-第一批 AC9）。
 *
 * <p>一行 = 一个菜品 SKU，叠上本店当前有效的 SOLD_OUT 限制。带出 {@code soldOutRestrictionNo / soldOutVersion}：
 * 端上撤销售罄走现有 {@code POST /biz/x/food/stores/{storeNo}/sales-restrictions}（mode=CLEAR）要这两个值。
 *
 * <p><b>增量回的是全部菜品行（含已下架 / 已删除）</b>，不按时间过滤：售罄状态与商品变更时间对不齐，
 * 回超集最稳，端上 upsert 结果一样；一家店的菜单通常几百行。
 */
public class DineMenuSnapshotSource implements StoreSnapshotSource {
    private final DishProfiles dishes;
    private final SalesQuotaPort restrictions;
    private final StoreGoodsSnapshotPort goods;
    private final Clock clock;

    public DineMenuSnapshotSource(DishProfiles dishes, SalesQuotaPort restrictions, StoreGoodsSnapshotPort goods,
                                  Clock clock) {
        this.dishes = dishes;
        this.restrictions = restrictions;
        this.goods = goods;
        this.clock = clock;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Item(String dishNo, String skuNo, String name, long priceMinor, String updatedAt, String categoryNo,
                       String categoryName, boolean soldOut, String soldOutRestrictionNo, Long soldOutVersion,
                       boolean deleted) {}

    @Override
    public String kind() {
        return "dine-menu";
    }

    @Override
    public List<Row> page(Scope scope, Window window, int limit) {
        boolean incremental = window.incremental();
        var goodsNos = dishes.goodsNos(scope.entityNo(), incremental);
        var rows = goods.rows(scope, goodsNos, incremental, window.afterKey(), limit);
        if (rows.isEmpty()) return List.of();
        var soldOut = soldOut(scope, rows.stream().map(StoreGoodsSnapshotPort.GoodsRow::skuNo).toList());
        return rows.stream().map(r -> {
            var restriction = r.gone() ? null : soldOut.get(r.skuNo());
            var item = new Item(r.goodsNo(), r.skuNo(), r.name(), r.priceMinor(),
                    r.changedAt().atZone(ZoneId.systemDefault()).toInstant().toString(), r.categoryNo(),
                    r.categoryName(), restriction != null, restriction == null ? null : restriction.restrictionNo(),
                    restriction == null ? null : restriction.version(), r.gone());
            // 只按 SKU 号翻页：changedAt 统一给一个固定值，网关游标照常编码
            return new Row(LocalDateTime.of(2000, 1, 1, 0, 0), r.skuNo(), item);
        }).toList();
    }

    /** 本店当前生效的 SOLD_OUT（同一 SKU 有多条时取最新那条）。限制表的时间是 UTC。 */
    private Map<String, SalesQuotaPort.Restriction> soldOut(Scope scope, List<String> skuNos) {
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        return restrictions.uncleared(scope.entityNo(), scope.storeNo(), skuNos, false).stream()
                .filter(r -> SalesQuotaPort.SOLD_OUT.equals(r.mode()) && !r.startsAt().isAfter(now)
                        && (r.expiresAt() == null || r.expiresAt().isAfter(now)))
                .collect(Collectors.toMap(SalesQuotaPort.Restriction::skuNo, Function.identity(),
                        (a, b) -> b.startsAt().isAfter(a.startsAt()) ? b : a));
    }
}
