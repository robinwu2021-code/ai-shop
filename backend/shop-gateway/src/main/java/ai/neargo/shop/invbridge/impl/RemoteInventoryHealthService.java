package ai.neargo.shop.invbridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.inventory.integration.InventoryErrors;
import ai.neargo.shop.invbridge.InventoryHealthService;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 远程形态的平台级库存健康度（TDD-进销存独立服务与多业态 §2.33 AC-33.7）：服务 {@code GET /system/health} 扫本系统全部账本，
 * 这里只补商家名。「零库存仍在架」用服务物料的来源在售标记（§2.28 投影同步），不再读商城 {@code prd_sku}。
 */
@Service
@ConditionalOnInventoryService
public class RemoteInventoryHealthService implements InventoryHealthService {

    private final ObjectProvider<InventoryClient> client;
    private final MchEntityMapper merchants;

    public RemoteInventoryHealthService(ObjectProvider<InventoryClient> client, MchEntityMapper merchants) {
        this.client = client;
        this.merchants = merchants;
    }

    @Override
    public List<HealthRow> scan(String kind, int limit) {
        List<InventoryHostApi.HealthRow> rows;
        try {
            rows = client.getObject().health(kind, limit);
        } catch (InventoryException e) {
            throw InventoryErrors.toShop(e);
        }
        Map<String, String> names = new HashMap<>();
        return rows.stream().map(r -> new HealthRow(r.kind(), r.ownerRef(),
                names.computeIfAbsent(r.ownerRef(), this::merchantNameOf), null, r.itemId(), r.name(), r.specText(),
                r.onHand(), r.reserved(), r.available(), r.idleDays())).toList();
    }

    private String merchantNameOf(String entityNo) {
        MchEntity e = DataScopeContext.executeWithoutScope(() -> merchants.selectOne(Wrappers.<MchEntity>lambdaQuery()
                .eq(MchEntity::getEntityNo, entityNo).last("LIMIT 1")));
        return e == null ? null : e.getName();
    }
}
