package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdStoreCategory;
import ai.neargo.shop.store.entity.PrdStoreCatalog;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.entity.PrdStockLock;
import ai.neargo.shop.store.entity.PrdCatalogSchedule;
import ai.neargo.shop.store.entity.PrdCatalogItemSku;
import ai.neargo.shop.store.entity.PrdSalesQuota;
import ai.neargo.shop.store.entity.PrdSellableRule;

/**
 * 门店目录与可售：门店分类、目录、条目、时段、门店 SKU、锁量、限量估清、可售规则。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link ProductTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class CatalogMappers {

    private CatalogMappers() {
    }

    /** {@code prd_store_category} */
    public interface StoreCategoryMapper extends ProductTableMapper<PrdStoreCategory> {
    }

    /** {@code prd_store_catalog} */
    public interface StoreCatalogMapper extends ProductTableMapper<PrdStoreCatalog> {
    }

    /** {@code prd_catalog_item} */
    public interface CatalogItemMapper extends ProductTableMapper<PrdCatalogItem> {
    }

    /** {@code prd_store_sku} */
    public interface StoreSkuMapper extends ProductTableMapper<PrdStoreSku> {
    }

    /** {@code prd_stock_lock} */
    public interface StockLockMapper extends ProductTableMapper<PrdStockLock> {
    }

    /** {@code prd_catalog_schedule} */
    public interface CatalogScheduleMapper extends ProductTableMapper<PrdCatalogSchedule> {
    }

    /** {@code prd_catalog_item_sku} */
    public interface CatalogItemSkuMapper extends ProductTableMapper<PrdCatalogItemSku> {
    }

    /** {@code prd_sales_quota} */
    public interface SalesQuotaMapper extends ProductTableMapper<PrdSalesQuota> {
    }

    /** {@code prd_sellable_rule} */
    public interface SellableRuleMapper extends ProductTableMapper<PrdSellableRule> {
    }
}
