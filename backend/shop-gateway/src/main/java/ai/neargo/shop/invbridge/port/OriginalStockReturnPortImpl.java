package ai.neargo.shop.invbridge.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ai.neargo.shop.product.port.StockPortImpl;
import ai.neargo.shop.spi.product.OriginalStockReturnPort;
import ai.neargo.shop.spi.product.StockDispositionPort.Original;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.product.StockPort.RestoreResult;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.trade.mapper.HistoricalManualReceiptMapper;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Persisted manual source selects the original owner even after a primary-authority configuration change. */
@Component
public final class OriginalStockReturnPortImpl implements OriginalStockReturnPort {
    private static final Logger log = LoggerFactory.getLogger(OriginalStockReturnPortImpl.class);
    private final HistoricalManualReceiptMapper admissions;
    private final StockPortImpl platform;
    private final ObjectProvider<RemoteInventoryStockPort> inventory;
    private final ObjectProvider<StockPort> legacy;
    private final ObjectMapper json;

    public OriginalStockReturnPortImpl(HistoricalManualReceiptMapper admissions, StockPortImpl platform,
            ObjectProvider<RemoteInventoryStockPort> inventory, ObjectProvider<StockPort> legacy, ObjectMapper json) {
        this.admissions = admissions;
        this.platform = platform;
        this.inventory = inventory;
        this.legacy = legacy;
        this.json = json;
    }

    /** 远程形态 + INVENTORY（§2.30）：冻结来源为 INVENTORY 的退货经服务按原单回补 */
    @Override
    public RestoreResult restore(String restoreNo, String originalOrderNo, List<StockPort.SkuQty> items) {
        if (originalOrderNo == null || originalOrderNo.isBlank() || restoreNo == null || restoreNo.isBlank()
                || items == null || items.isEmpty() || items.stream().anyMatch(item -> item.qty() <= 0)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var rows = DataScopeContext.executeWithoutScope(() -> admissions.stockReturnOriginal(originalOrderNo));
        if (rows.isEmpty()) {
            if (DataScopeContext.executeWithoutScope(() -> admissions.trackedStockReturnIntent(originalOrderNo)) > 0
                    || platform.hasTrackedOriginal(originalOrderNo)) throw unavailable();
            // Positively untracked historical retail keeps its preexisting current adapter behavior.
            legacy.getObject().restore(restoreNo, items);
            return RestoreResult.COMPLETED;
        }
        if (rows.size() != 1) throw BizException.of(ErrorCode.CONFLICT);
        var source = rows.getFirst();
        if (!Integer.valueOf(0).equals(source.getDeleted()) || !"MAIN".equals(source.getTenantNo())
                || !originalOrderNo.equals(source.getOrderNo()) || source.getEntityNo() == null
                || source.getStoreNo() == null || source.getStockManifestJson() == null
                || source.getStockAuthority() == null || source.getStockManifestHash() == null
                || source.getStockOperationNo() == null || source.getStockLifecycleVersion(
                    ) == null) throw unavailable();
        Original original = json.readValue(source.getStockManifestJson(), Original.class);
        if (!source.getTenantNo().equals(original.tenantNo()) || !source.getEntityNo().equals(original.entityNo())
                || !originalOrderNo.equals(original.orderNo()) || !source.getStockAuthority().equals(
                    original.authority())
                || !source.getStockManifestHash().equals(original.manifestHash())
                || !Integer.valueOf(original.lifecycleVersion()).equals(source.getStockLifecycleVersion())
                || original.needs().isEmpty() || original.needs().stream()
                        .anyMatch(need -> !source.getStoreNo().equals(need.sourceStoreNo()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        StockDispositionContract.requireOperation(original, source.getStockOperationNo());
        // No source-aware overload is called recursively. Each branch reaches the actual original claim owner.
        return switch (source.getStockAuthority()) {
            case "PLATFORM" -> platform.restoreOriginal(restoreNo, original, source.getStockOperationNo(), items);
            case "INVENTORY" -> {
                var service = inventory.getIfAvailable();
                if (service == null) throw unavailable();
                yield service.restoreAtService(source.getEntityNo(), restoreNo, originalOrderNo, items);
            }
            // 双写（DUAL）随内嵌形态退役（TDD-进销存独立服务与多业态 §2.36）：历史 DUAL 原单回补不可用，与其他未知权威同样处理
            default -> throw unavailable();
        };
    }

    private static BizException unavailable() {
        log.warn("FROZEN_RETURN_AUTHORITY_UNAVAILABLE");
        return BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
    }
}
