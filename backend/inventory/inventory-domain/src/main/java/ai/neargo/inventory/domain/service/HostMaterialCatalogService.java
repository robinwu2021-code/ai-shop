package ai.neargo.inventory.domain.service;

import java.math.BigDecimal;
import java.util.List;

/**
 * 物料目录只读（TDD-进销存独立服务与多业态 §2.32）：餐饮 / 生产场景按物料号取定义、按 SKU 取挂着的物料与门店在库。
 * 与商城内嵌 {@code MaterialCatalogQueryPortImpl} 同一份语义：不建物料、不建库位，查不到 / 停用的不在结果里。
 */
public interface HostMaterialCatalogService {

    /** 物料号是本服务的物料号（宿主从本接口或 {@link #skuMaterials} 拿到的）；最多 256 个、不许重复 */
    List<MaterialFact> materials(String ownerId, String entityNo, List<String> itemIds);

    /** 按宿主 SKU 号取挂着的物料与该门店在库；门店没有库位 → FORBIDDEN */
    List<SkuMaterialFact> skuMaterials(String ownerId, String entityNo, String storeRef, List<String> skuRefs);

    /** 字段与商城 {@code MaterialCatalogQueryPort.MaterialFact} 一一对应 */
    record MaterialFact(String itemId, String entityNo, String name, String baseUom, Integer weighed,
                        String dataSource, String unitSupport, String postingSupport, String definitionHash) {
    }

    record StockQuantity(BigDecimal onHand, BigDecimal reserved, BigDecimal available, long version,
                         String status) {
    }

    record SkuMaterialFact(String skuNo, MaterialFact material, StockQuantity stock) {
    }
}
