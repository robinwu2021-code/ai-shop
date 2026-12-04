package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvItem;
import ai.neargo.inventory.domain.mapper.InventoryExactSupportMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ItemMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OwnerMapper;
import ai.neargo.inventory.domain.service.HostMaterialCatalogService;
import ai.neargo.inventory.domain.service.HostReferenceService;
import ai.neargo.inventory.domain.support.ExactFacts;
import ai.neargo.inventory.domain.support.InvEnums;
import ai.neargo.inventory.domain.support.MaterialRules;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@ConditionalOnInventory
@Service
public class HostMaterialCatalogServiceImpl implements HostMaterialCatalogService {

    private final OwnerMapper owners;
    private final ItemMapper items;
    private final HostReferenceService refs;
    private final InventoryExactSupportMapper exact;

    public HostMaterialCatalogServiceImpl(OwnerMapper owners, ItemMapper items, HostReferenceService refs,
                                          InventoryExactSupportMapper exact) {
        this.owners = owners;
        this.items = items;
        this.refs = refs;
        this.exact = exact;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public List<MaterialFact> materials(String ownerId, String entityNo, List<String> itemIds) {
        MaterialRules.validateLookup(entityNo, itemIds);
        ExactOwner.require(owners, ownerId, entityNo);
        return items.selectList(Wrappers.<InvItem>lambdaQuery()
                        .eq(InvItem::getOwnerId, ownerId)
                        .in(InvItem::getItemId, itemIds)
                        .eq(InvItem::getStatus, InvEnums.MasterStatus.ACTIVE)
                        .isNull(InvItem::getRetiredAt)
                        .orderByAsc(InvItem::getItemId))
                .stream()
                .filter(i -> MaterialRules.validDefinition(i.getItemId(), entityNo, i.getName(), i.getBaseUom(),
                        i.getWeighed(), i.getDataSource()))
                .map(i -> new MaterialFact(i.getItemId(), entityNo, i.getName(), i.getBaseUom(), i.getWeighed(),
                        i.getDataSource(), "BASE_ONLY", "INTEGER_ONLY",
                        ExactFacts.definitionHash(i.getItemId(), entityNo, i.getName(), i.getBaseUom(),
                                i.getWeighed(), i.getDataSource())))
                .toList();
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public List<SkuMaterialFact> skuMaterials(String ownerId, String entityNo, String storeRef,
                                              List<String> skuRefs) {
        MaterialRules.validateLookup(entityNo, skuRefs);
        ExactOwner.require(owners, ownerId, entityNo);
        // 与内嵌同：门店必须已有库位（共用货源落到货源库位），这里不建
        String location = MaterialRules.validKey(storeRef, 32) ? refs.stockLocationOf(ownerId, storeRef) : null;
        if (location == null) {
            throw InventoryException.of(InventoryError.FORBIDDEN, "storeRef");
        }
        var found = new ArrayList<SkuMaterialFact>();
        for (String sku : skuRefs) {
            String item = refs.itemIdOf(ownerId, sku);
            // 一个物料挂多个 SKU 时反查不唯一：不认，与内嵌 skuOfItem 同一条
            if (item == null || !sku.equals(refs.itemRefOf(ownerId, item))) {
                continue;
            }
            var facts = materials(ownerId, entityNo, List.of(item));
            if (facts.size() != 1) {
                continue;
            }
            var balances = exact.stock(ownerId, item, location);
            StockQuantity quantity = balances.isEmpty()
                    ? new StockQuantity(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0L, "KNOWN")
                    : new StockQuantity(balances.getFirst().onHand(), balances.getFirst().reserved(),
                            balances.getFirst().onHand().subtract(balances.getFirst().reserved()),
                            balances.getFirst().version(), "KNOWN");
            found.add(new SkuMaterialFact(sku, facts.getFirst(), quantity));
        }
        return List.copyOf(found);
    }
}
