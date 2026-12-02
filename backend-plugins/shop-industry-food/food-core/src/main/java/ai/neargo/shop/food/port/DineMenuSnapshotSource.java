package ai.neargo.shop.food.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbSalesRestriction;
import ai.neargo.shop.food.mapper.FoodMappers.DishMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SalesRestrictionMapper;
import ai.neargo.shop.spi.store.StoreGoodsSnapshotPort;
import ai.neargo.shop.spi.store.StoreSnapshotSource;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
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
    private final DishMapper dishes;
    private final SalesRestrictionMapper restrictions;
    private final StoreGoodsSnapshotPort goods;
    private final Clock clock;

    public DineMenuSnapshotSource(DishMapper dishes, SalesRestrictionMapper restrictions, StoreGoodsSnapshotPort goods,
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
        var goodsNos = DataScopeContext.executeWithoutScope(() ->
                dishes.snapshotGoodsNos(scope.tenantNo(), scope.entityNo(), incremental));
        var rows = goods.rows(scope, goodsNos, incremental, window.afterKey(), limit);
        if (rows.isEmpty()) return List.of();
        var soldOut = soldOut(scope, rows.stream().map(StoreGoodsSnapshotPort.GoodsRow::skuNo).toList());
        return rows.stream().map(r -> {
            var restriction = r.gone() ? null : soldOut.get(r.skuNo());
            var item = new Item(r.goodsNo(), r.skuNo(), r.name(), r.priceMinor(),
                    r.changedAt().atZone(ZoneId.systemDefault()).toInstant().toString(), r.categoryNo(),
                    r.categoryName(), restriction != null, restriction == null ? null : restriction.getRestrictionNo(),
                    restriction == null ? null : restriction.getVersion(), r.gone());
            // 只按 SKU 号翻页：changedAt 统一给一个固定值，网关游标照常编码
            return new Row(LocalDateTime.of(2000, 1, 1, 0, 0), r.skuNo(), item);
        }).toList();
    }

    /** 本店当前生效的 SOLD_OUT（同一 SKU 有多条时取最新那条）。限制表的时间是 UTC。 */
    private Map<String, FnbSalesRestriction> soldOut(Scope scope, List<String> skuNos) {
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        return DataScopeContext.executeWithoutScope(() -> restrictions.selectList(
                        Wrappers.<FnbSalesRestriction>lambdaQuery()
                                .eq(FnbSalesRestriction::getEntityNo, scope.entityNo())
                                .eq(FnbSalesRestriction::getStoreNo, scope.storeNo())
                                .eq(FnbSalesRestriction::getMode, "SOLD_OUT")
                                .eq(FnbSalesRestriction::getStatus, "ACTIVE")
                                .in(FnbSalesRestriction::getSkuNo, skuNos)))
                .stream()
                .filter(r -> (r.getStartsAt() == null || !r.getStartsAt().isAfter(now))
                        && (r.getExpiresAt() == null || r.getExpiresAt().isAfter(now)))
                .collect(Collectors.toMap(FnbSalesRestriction::getSkuNo, Function.identity(),
                        (a, b) -> a.getStartsAt() != null && b.getStartsAt() != null
                                && b.getStartsAt().isAfter(a.getStartsAt()) ? b : a));
    }
}
