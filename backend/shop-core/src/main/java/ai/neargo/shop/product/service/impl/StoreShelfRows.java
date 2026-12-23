package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.policy.CatalogItems;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * 门店上下架行（{@code prd_catalog_item} 里 catalog_version_no 为空串那一层；餐饮菜单条目不在这一层），
 * 也是商品在不在售的唯一写入口：每个操作先写门店行，再由 {@link #settle} 算出商品上的汇总值。
 *
 * <p>别处直接写商品值，它就和「哪家店在卖」对不上，而且不报错（TDD-上下架以门店层为准）。
 * 这里只改内存里的商品，调用方负责先锁商品行、随后带版本号写回。
 *
 * <p>单店商家不写门店行，读侧按「各店跟随商品值」理解；多门店的上下架落在门店行上，A 店下架不带走 B 店的货。
 */
@Component
public class StoreShelfRows {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(StoreShelfRows.class);

    private static final String STORE_LEVEL = "";
    private static final String TENANT = "MAIN";

    private final CatalogItemMapper items;
    private final MerchantQueryPort merchants;
    private final ListingGate gate;

    public StoreShelfRows(CatalogItemMapper items, MerchantQueryPort merchants, ListingGate gate) {
        this.items = items;
        this.merchants = merchants;
        this.gate = gate;
    }

    public List<PrdCatalogItem> rows(String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> items.selectList(Wrappers.<PrdCatalogItem>lambdaQuery()
                .eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL).eq(PrdCatalogItem::getGoodsNo, goodsNo)));
    }

    /** 一批商品的门店行（整页用，一次查完） */
    public List<PrdCatalogItem> rowsOf(Collection<String> goodsNos) {
        return goodsNos.isEmpty() ? List.of() : DataScopeContext.executeWithoutScope(() -> items.selectList(
                Wrappers.<PrdCatalogItem>lambdaQuery().eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL)
                        .in(PrdCatalogItem::getGoodsNo, goodsNos)));
    }

    /** 某主体在某门店被平台压下的商品 */
    public List<String> suspendedGoodsNos(String entityNo, String storeNo) {
        return DataScopeContext.executeWithoutScope(() -> items.selectList(Wrappers.<PrdCatalogItem>lambdaQuery()
                        .eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL).eq(PrdCatalogItem::getStoreNo, storeNo)
                        .eq(PrdCatalogItem::getEntityNo, entityNo).eq(PrdCatalogItem::getPlatformSuspended, 1)))
                .stream().map(PrdCatalogItem::getGoodsNo).toList();
    }

    /** 这件货此刻在这家店卖不卖；没有门店行就跟随商品 */
    public boolean sellsAt(PrdGoods g, String storeNo) {
        List<PrdCatalogItem> rows = rows(g.getGoodsNo());
        return rows.isEmpty() ? on(g.getOnSale())
                : rows.stream().anyMatch(r -> storeNo.equals(r.getStoreNo()) && CatalogItems.on(r));
    }

    /**
     * 商家在这家店上架或下架。下架清掉门店行上的平台标记：门店下线期间他自己下架的，恢复时不能替他上架。
     * 上架解除商品的平台标记：能走到这里说明审核仍是通过的，平台允许他改完自己重新上架。
     */
    public void toggle(PrdGoods g, String storeNo, boolean onSale) {
        String here = storeOf(g, storeNo);
        if (here != null && (merchants.storeNos(g.getEntityNo()).size() > 1 || !rows(g.getGoodsNo()).isEmpty())) {
            write(g, here, onSale, onSale ? null : 0);
        }
        if (onSale) {
            g.setPlatformSuspended(0);
        }
        settle(g, onSale, null);
    }

    /**
     * 过审兑现上架意向，或免审提交。已有门店行时也要把上架的那家店打开：
     * 草稿期点过下架会留下全部停售的行，只播缺的行就成了「商品在售、没有一家店卖」。
     */
    public void openForSale(PrdGoods g, String storeNo) {
        String here = storeOf(g, storeNo);
        seedIfMissing(g);
        if (here != null && !rows(g.getGoodsNo()).isEmpty()) {
            write(g, here, true, null);
        }
        g.setPlatformSuspended(0);
        settle(g, true, here);
    }

    /** 驳回，或改后重审：全部停售。门店下线打的标记留着，重新过审后门店恢复时它还能回来 */
    public void takeDown(PrdGoods g) {
        for (PrdCatalogItem row : rows(g.getGoodsNo())) {
            if (CatalogItems.on(row)) {
                row.setEnabled(0);
                update(row);
            }
        }
        settle(g, false, null);
    }

    /** 平台压下整件商品。门店行上的标记一并清掉，否则恢复门店会把这件货带回来，绕过商品级的处置 */
    public void suspendGoods(PrdGoods g) {
        for (PrdCatalogItem row : rows(g.getGoodsNo())) {
            row.setEnabled(0);
            row.setPlatformSuspended(0);
            update(row);
        }
        g.setPlatformSuspended(1);
        settle(g, false, null);
    }

    /** 平台下线门店：这家店停售并打标记，恢复时只认带标记的 */
    public void suspendStore(PrdGoods g, String storeNo) {
        write(g, storeNo, false, 1);
        settle(g, false, null);
    }

    /** 平台恢复门店：标记总要清掉，但只有仍是过审状态的商品才回到在售 */
    public void restoreStore(PrdGoods g, String storeNo) {
        boolean approved = GoodsKinds.APPROVED.equals(g.getAuditStatus());
        for (PrdCatalogItem row : rows(g.getGoodsNo())) {
            if (storeNo.equals(row.getStoreNo())) {
                row.setEnabled(approved ? 1 : 0);
                row.setPlatformSuspended(0);
                update(row);
            }
        }
        settle(g, approved, approved ? storeNo : null);
    }

    /** 多门店主体的货还没有门店行时播齐（按各店经营类目）。已经在售的商品换版时也调，它不改商品值 */
    public void seedIfMissing(PrdGoods g) {
        List<String> stores = merchants.storeNos(g.getEntityNo());
        if (stores.size() <= 1 || !rows(g.getGoodsNo()).isEmpty()) {
            return;
        }
        for (String storeNo : stores) {
            insertQuietly(g, storeNo, gate.sellsHere(storeNo, g.getCategoryNo()));
        }
    }

    /**
     * 按门店行重算商品上的在售值。只数能接单的门店：停业门店的行不能把货顶回买家列表。
     *
     * @param onWithoutRows 没有门店行时取什么：各店跟随商品值，这次操作的结果就是商品值
     * @param justOpened    刚过审上架或刚恢复的门店，算作能接单；它可能还没开业，或恢复它的事务还没提交，
     *                      不算进来的话开业之后没有人会替商家再上架一次。没有就传 null
     */
    private void settle(PrdGoods g, boolean onWithoutRows, String justOpened) {
        List<PrdCatalogItem> rows = rows(g.getGoodsNo());
        boolean onSale = onWithoutRows;
        if (!rows.isEmpty()) {
            Set<String> accepting = new HashSet<>(merchants.activeStoreNos(g.getEntityNo()));
            if (justOpened != null) {
                accepting.add(justOpened);
            }
            onSale = rows.stream().anyMatch(r -> CatalogItems.on(r) && accepting.contains(r.getStoreNo()));
        }
        g.setOnSale(onSale ? 1 : 0);
    }

    /**
     * 写这家店的行；suspended 为 null 表示平台标记不变。
     * 第一次按店操作时先把其余门店的行按「改之前的商品状态」播齐：
     * 不播的话没有行的店会被当成未上架，A 店的一次操作把 B 店的货也变没了。
     */
    private void write(PrdGoods g, String storeNo, boolean onSale, Integer suspended) {
        Map<String, PrdCatalogItem> rows = rows(g.getGoodsNo()).stream()
                .collect(Collectors.toMap(PrdCatalogItem::getStoreNo, Function.identity(), (a, b) -> a));
        for (String other : merchants.storeNos(g.getEntityNo())) {
            if (!other.equals(storeNo) && !rows.containsKey(other)) {
                insertQuietly(g, other, on(g.getOnSale()) && gate.sellsHere(other, g.getCategoryNo()));
            }
        }
        PrdCatalogItem row = rows.get(storeNo);
        if (row == null) {
            row = newRow(g, storeNo, onSale);
        }
        row.setEnabled(onSale ? 1 : 0);
        if (suspended != null) {
            row.setPlatformSuspended(suspended);
        }
        PrdCatalogItem toWrite = row;
        DataScopeContext.executeWithoutScope(() ->
                toWrite.getId() == null ? items.insert(toWrite) : items.updateById(toWrite));
    }

    private void update(PrdCatalogItem row) {
        DataScopeContext.executeWithoutScope(() -> items.updateById(row));
    }

    /** 并发下别人刚播过，值一样，不是错误 */
    private void insertQuietly(PrdGoods g, String storeNo, boolean onSale) {
        try {
            DataScopeContext.executeWithoutScope(() -> items.insert(newRow(g, storeNo, onSale)));
        } catch (DuplicateKeyException e) {
            log.debug("[goods] 门店行已被并发播种，跳过：store={} goods={}", storeNo, g.getGoodsNo());
        }
    }

    private static PrdCatalogItem newRow(PrdGoods g, String storeNo, boolean onSale) {
        PrdCatalogItem row = new PrdCatalogItem();
        row.setTenantNo(TENANT);
        row.setCatalogVersionNo(STORE_LEVEL);
        row.setStoreNo(storeNo);
        row.setGoodsNo(g.getGoodsNo());
        row.setEntityNo(g.getEntityNo());
        row.setEnabled(onSale ? 1 : 0);
        return row;
    }

    /** 当前门店优先，没有就用商品的归属门店；两个都没有（只有演示与测试种子）返回 null */
    private static String storeOf(PrdGoods g, String storeNo) {
        String here = storeNo != null && !storeNo.isBlank() ? storeNo : g.getStoreNo();
        return here == null || here.isBlank() ? null : here;
    }

    private static boolean on(Integer flag) {
        return Integer.valueOf(1).equals(flag);
    }
}
