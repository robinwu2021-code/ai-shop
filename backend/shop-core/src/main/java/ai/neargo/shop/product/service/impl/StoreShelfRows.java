package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * 门店上下架行（{@code prd_catalog_item} 里 catalog_version_no 为空串那一层；餐饮菜单条目不在这一层）。
 * 多门店商家的上下架落在门店行上，A 店下架不带走 B 店的货；单店仍走主体级 on_sale。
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
    public List<PrdCatalogItem> rowsOf(java.util.Collection<String> goodsNos) {
        return goodsNos.isEmpty() ? List.of() : DataScopeContext.executeWithoutScope(() -> items.selectList(
                Wrappers.<PrdCatalogItem>lambdaQuery().eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL)
                        .in(PrdCatalogItem::getGoodsNo, goodsNos)));
    }

    /** 按店上下架：有当前门店，且主体多店或这件货已有门店行 */
    public boolean perStore(String merchantNo, String storeNo, String goodsNo) {
        return storeNo != null && !storeNo.isBlank()
                && (merchants.storeNos(merchantNo).size() > 1 || !rows(goodsNo).isEmpty());
    }

    /**
     * 写本店那一行。第一次按店操作时先把其余门店的行按「改之前的主体状态」播齐：
     * 不播的话没有行的店会被当成未上架，A 店的一次操作把 B 店的货也变没了。
     */
    public void setOnSale(PrdGoods g, String storeNo, boolean onSale) {
        Set<String> seeded = rows(g.getGoodsNo()).stream().map(PrdCatalogItem::getStoreNo).collect(Collectors.toSet());
        boolean current = Integer.valueOf(1).equals(g.getOnSale());
        for (String other : merchants.storeNos(g.getEntityNo())) {
            if (!other.equals(storeNo) && !seeded.contains(other)) {
                insertQuietly(g, other, current && gate.sellsHere(other, g.getCategoryNo()));
            }
        }
        write(g, storeNo, onSale);
    }

    /** 多门店主体的货第一次上架时把店级行播齐（按各店经营类目） */
    public void seedIfMissing(PrdGoods g) {
        List<String> stores = merchants.storeNos(g.getEntityNo());
        if (stores.size() <= 1 || !rows(g.getGoodsNo()).isEmpty()) {
            return;
        }
        for (String storeNo : stores) {
            insertQuietly(g, storeNo, gate.sellsHere(storeNo, g.getCategoryNo()));
        }
    }

    /** 平台处置：这件货在售的门店行全下（不打平台暂停标记的那种：要重新过审才能回来） */
    public void offEverywhere(String goodsNo) {
        for (PrdCatalogItem row : rows(goodsNo)) {
            if (Integer.valueOf(1).equals(row.getEnabled())) {
                row.setEnabled(0);
                DataScopeContext.executeWithoutScope(() -> items.updateById(row));
            }
        }
    }

    /** 平台下线门店时打的标记：解除时只恢复带标记的行，商家自己下架的不替他上架 */
    public void markSuspended(String goodsNo, String storeNo, boolean flag) {
        PrdCatalogItem row = find(storeNo, goodsNo);
        if (row != null) {
            row.setPlatformSuspended(flag ? 1 : 0);
            DataScopeContext.executeWithoutScope(() -> items.updateById(row));
        }
    }

    /** 某主体在某门店被平台压下的行 */
    public List<PrdCatalogItem> suspended(String entityNo, String storeNo) {
        return DataScopeContext.executeWithoutScope(() -> items.selectList(Wrappers.<PrdCatalogItem>lambdaQuery()
                .eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL).eq(PrdCatalogItem::getStoreNo, storeNo)
                .eq(PrdCatalogItem::getEntityNo, entityNo).eq(PrdCatalogItem::getPlatformSuspended, 1)));
    }

    public void update(PrdCatalogItem row) {
        DataScopeContext.executeWithoutScope(() -> items.updateById(row));
    }

    private void write(PrdGoods g, String storeNo, boolean onSale) {
        PrdCatalogItem row = find(storeNo, g.getGoodsNo());
        if (row == null) {
            try {
                DataScopeContext.executeWithoutScope(() -> items.insert(newRow(g, storeNo, onSale)));
                return;
            } catch (DuplicateKeyException e) {
                row = find(storeNo, g.getGoodsNo()); // 并发下别人刚建；撞了键却查不到就如实抛
                if (row == null) {
                    throw e;
                }
            }
        }
        row.setEnabled(onSale ? 1 : 0);
        PrdCatalogItem toUpdate = row;
        DataScopeContext.executeWithoutScope(() -> items.updateById(toUpdate));
    }

    private PrdCatalogItem find(String storeNo, String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> items.selectOne(Wrappers.<PrdCatalogItem>lambdaQuery()
                .eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL).eq(PrdCatalogItem::getStoreNo, storeNo)
                .eq(PrdCatalogItem::getGoodsNo, goodsNo).last("limit 1")));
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
}
