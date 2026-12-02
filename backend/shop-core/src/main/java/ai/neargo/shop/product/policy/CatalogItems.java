package ai.neargo.shop.product.policy;

import ai.neargo.shop.store.entity.PrdCatalogItem;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

/**
 * {@code prd_catalog_item} 的门店层（catalog_version_no 为空串）= 门店上下架行；餐饮菜单条目不在这一层。
 * 查询与按条件更新一律从这里起手：漏了条件就会把菜单条目当成门店上下架读进来，而那不报错。
 */
public final class CatalogItems {

    public static final String STORE_LEVEL = "";

    private CatalogItems() {
    }

    public static LambdaQueryWrapper<PrdCatalogItem> storeLevel() {
        return Wrappers.<PrdCatalogItem>lambdaQuery().eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL);
    }

    public static LambdaUpdateWrapper<PrdCatalogItem> storeLevelUpdate() {
        return Wrappers.<PrdCatalogItem>lambdaUpdate().eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL);
    }

    public static boolean on(PrdCatalogItem r) {
        return Integer.valueOf(1).equals(r.getEnabled());
    }
}
