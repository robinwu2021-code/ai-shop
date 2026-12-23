package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 厨显队列里给人看的几项：菜名、规格、桌号。一次查一整屏，不逐条查。
 * 商品目录不通时名称留空，队列照出：厨房少个名字还能按单号做，队列打不开就停了。
 */
public class KitchenTaskLabels {
    private static final Logger LOG = LoggerFactory.getLogger(KitchenTaskLabels.class);

    /** 商品号 → 菜名、规格号 → 规格、批次号 → 桌号；查不到的不在里面。 */
    public record Labels(Map<String, String> titles, Map<String, String> specs, Map<String, String> tables) {
        public static final Labels NONE = new Labels(Map.of(), Map.of(), Map.of());
    }

    private final TableOccupancyMapper occupancies;
    private final TableMapper tables;
    private final Supplier<GoodsCatalogQueryPort> goods;

    public KitchenTaskLabels(TableOccupancyMapper occupancies, TableMapper tables,
            Supplier<GoodsCatalogQueryPort> goods) {
        this.occupancies = occupancies;
        this.tables = tables;
        this.goods = goods;
    }

    public Labels of(String entity, String store, Collection<FnbOrderBatch> batches, Collection<FnbOrderLine> lines) {
        var titles = new HashMap<String, String>();
        var specs = new HashMap<String, String>();
        dishes(entity, store, lines.stream().map(FnbOrderLine::getGoodsNo).filter(Objects::nonNull).distinct()
                .toList(), titles, specs);
        return new Labels(titles, specs, tableLabels(entity, batches));
    }

    private void dishes(String entity, String store, List<String> goodsNos, Map<String, String> titles,
            Map<String, String> specs) {
        var catalog = goods.get();
        if (catalog == null || goodsNos.isEmpty()) return;
        try {
            catalog.getGoodsBatch(entity, store, goodsNos).forEach(g -> titles.put(g.goodsNo(), g.title()));
            for (String goodsNo : titles.keySet()) specs(catalog, entity, store, goodsNo, specs);
        } catch (RuntimeException unavailable) {
            LOG.warn("[food] 厨显队列取不到菜名或规格：{}", unavailable.toString());
        }
    }

    private static void specs(GoodsCatalogQueryPort catalog, String entity, String store, String goodsNo,
            Map<String, String> specs) {
        try {
            catalog.getGoods(entity, store, goodsNo).skus().stream()
                    .filter(sku -> sku.spec() != null && !sku.spec().isBlank())
                    .forEach(sku -> specs.put(sku.skuNo(), sku.spec()));
        } catch (BizException gone) {
            // 这个商品已经下架或删掉：只少它的规格，别的菜照查
        }
    }

    /** 有预点单的按现在坐的桌（并台用 + 连起来），先付的按批次记的桌；自取外送没有。 */
    private Map<String, String> tableLabels(String entity, Collection<FnbOrderBatch> batches) {
        var checkNos = batches.stream().map(FnbOrderBatch::getCheckNo).filter(Objects::nonNull).distinct().toList();
        var seated = new HashMap<String, LinkedHashSet<String>>();
        if (!checkNos.isEmpty()) occupancies.selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                        .eq(FnbTableOccupancy::getEntityNo, entity)
                        .in(FnbTableOccupancy::getCheckNo, checkNos)
                        .isNull(FnbTableOccupancy::getEndedAt)
                        .orderByAsc(FnbTableOccupancy::getId))
                .forEach(o -> seated.computeIfAbsent(o.getCheckNo(), ignored -> new LinkedHashSet<>())
                        .add(o.getTableNo()));
        var tablesOf = new HashMap<String, Collection<String>>();
        for (var batch : batches) {
            String prepaid = batch.getCheckNo() == null ? PrepayDiningBatches.tableOf(batch) : null;
            tablesOf.put(batch.getBatchNo(), prepaid != null ? List.of(prepaid)
                    : seated.getOrDefault(batch.getCheckNo(), new LinkedHashSet<>()));
        }
        var tableNos = tablesOf.values().stream().flatMap(Collection::stream).distinct().toList();
        if (tableNos.isEmpty()) return Map.of();
        var codes = new HashMap<String, String>();
        tables.selectList(Wrappers.<FnbTable>lambdaQuery()
                        .eq(FnbTable::getEntityNo, entity)
                        .in(FnbTable::getTableNo, tableNos))
                .forEach(t -> codes.put(t.getTableNo(), t.getCode() != null ? t.getCode()
                        : Objects.requireNonNullElse(t.getName(), t.getTableNo())));
        var result = new HashMap<String, String>();
        tablesOf.forEach((batchNo, nos) -> {
            if (!nos.isEmpty()) result.put(batchNo,
                    nos.stream().map(no -> codes.getOrDefault(no, no)).collect(Collectors.joining("+")));
        });
        return result;
    }
}
