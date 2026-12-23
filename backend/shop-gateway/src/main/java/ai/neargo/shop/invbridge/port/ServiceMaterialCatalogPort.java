package ai.neargo.shop.invbridge.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.inventory.MaterialCatalogInternalApi;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 远程形态的物料目录（§2.32）：服务 {@code POST /materials/batch | /materials/by-sku}。与内嵌同：本地先过同一组边界，
 * 服务回来的定义再核一遍摘要 —— 远程定义不能悄悄换身份。
 */
@Service
@ConditionalOnInventoryService
public class ServiceMaterialCatalogPort implements MaterialCatalogQueryPort {

    private final ServiceExactCalls calls;

    public ServiceMaterialCatalogPort(ServiceExactCalls calls) {
        this.calls = calls;
    }

    @Override
    public List<MaterialFact> getMaterials(String entityNo, List<String> itemIds) {
        MaterialCatalogQueryPort.validateLookup(entityNo, itemIds);
        var facts = List.of(calls.call(entityNo, MaterialFact[].class, s -> s.materials("batch",
                new MaterialCatalogInternalApi.BatchLookup(entityNo, itemIds))));
        facts.forEach(ServiceMaterialCatalogPort::verified);
        return facts;
    }

    @Override
    public List<SkuMaterialFact> getSkuMaterials(String entityNo, String storeNo, List<String> skuNos) {
        MaterialCatalogQueryPort.validateLookup(entityNo, skuNos);
        if (!MaterialCatalogFacts.validKey(storeNo, 32)) throw BizException.of(ErrorCode.FORBIDDEN);
        var facts = List.of(calls.callAt(entityNo, List.of(storeNo), SkuMaterialFact[].class,
                s -> s.materials("by-sku", Map.of("entityNo", entityNo, "storeNo", storeNo, "skuNos", skuNos))));
        facts.forEach(f -> verified(f.material()));
        return facts;
    }

    private static void verified(MaterialFact fact) {
        if (!MaterialCatalogFacts.validFact(fact)) throw BizException.of(ErrorCode.CONFLICT);
    }
}
