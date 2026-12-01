package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdCategory;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdFulfillmentRequirement;
import ai.neargo.shop.store.entity.PrdServiceDefinition;
import ai.neargo.shop.store.entity.PrdBundleGroup;
import ai.neargo.shop.store.entity.PrdBundleChoice;
import ai.neargo.shop.store.entity.PrdStandardGoods;
import ai.neargo.shop.store.entity.PrdSkuBarcode;

/**
 * 商品：类目、标准品、商品与修订、SKU 与条码、套餐、服务定义、交付要求。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link ProductTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class GoodsMappers {

    private GoodsMappers() {
    }

    /** {@code prd_category} */
    public interface CategoryMapper extends ProductTableMapper<PrdCategory> {
    }

    /** {@code prd_goods} */
    public interface GoodsMapper extends ProductTableMapper<PrdGoods> {
    }

    /** {@code prd_goods_revision} */
    public interface GoodsRevisionMapper extends ProductTableMapper<PrdGoodsRevision> {
    }

    /** {@code prd_sku} */
    public interface SkuMapper extends ProductTableMapper<PrdSku> {
    }

    /** {@code prd_fulfillment_requirement} */
    public interface FulfillmentRequirementMapper extends ProductTableMapper<PrdFulfillmentRequirement> {
    }

    /** {@code prd_service_definition} */
    public interface ServiceDefinitionMapper extends ProductTableMapper<PrdServiceDefinition> {
    }

    /** {@code prd_bundle_group} */
    public interface BundleGroupMapper extends ProductTableMapper<PrdBundleGroup> {
    }

    /** {@code prd_bundle_choice} */
    public interface BundleChoiceMapper extends ProductTableMapper<PrdBundleChoice> {
    }

    /** {@code prd_standard_goods} */
    public interface StandardGoodsMapper extends ProductTableMapper<PrdStandardGoods> {
    }

    /** {@code prd_sku_barcode} */
    public interface SkuBarcodeMapper extends ProductTableMapper<PrdSkuBarcode> {
    }
}
