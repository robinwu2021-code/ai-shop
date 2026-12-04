package ai.neargo.shop.inventory.port;

import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.StockAtRow;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.inventory.InventoryAvailabilityPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 远程形态的可用量证据（TDD-进销存独立服务与多业态 §2.30）：服务 {@code GET /stock-at}，与内嵌
 * {@link InventoryAvailabilityPortImpl} 同一口径 —— 可用 = 实存 − 占用 − 安全库存，按门店实际出货库位。
 *
 * <p>服务不给内部物料号 / 库位号，证据里放宿主编号（商家号、SKU 号、门店号）；修订号由余额版本与三个数拼。
 * 服务上没有这件物料、服务不可用：一律 {@code UNKNOWN}（不是 0，也不是不限量）。
 */
@Component
@ConditionalOnInventoryService
public class RemoteInventoryAvailabilityPort implements InventoryAvailabilityPort {

    private static final Logger log = LoggerFactory.getLogger(RemoteInventoryAvailabilityPort.class);

    private final InventoryClient client;

    public RemoteInventoryAvailabilityPort(InventoryClient client) {
        this.client = client;
    }

    @Override
    public Facts capture(Query q) {
        if (q == null || blank(q.entityNo()) || blank(q.storeNo()) || blank(q.skuNo()))
            throw new IllegalArgumentException("INVENTORY_AVAILABILITY_SCOPE_REQUIRED");
        StockAtRow row;
        try {
            row = client.owner(q.entityNo(), null, "SYSTEM").stockAt(q.storeNo(), List.of(q.skuNo())).stream()
                    .filter(r -> q.skuNo().equals(r.itemRef())).findFirst().orElse(null);
        } catch (InventoryException e) {
            log.warn("可用量没取到 entity={} store={} sku={} 原因={}", q.entityNo(), q.storeNo(), q.skuNo(),
                    e.error().key());
            return new Facts(Status.UNKNOWN, null, null, null, null);
        }
        if (row == null) {
            return new Facts(Status.UNKNOWN, null, null, null, null);
        }
        String revision = PricingSnapshotHash.of(List.of(q.entityNo(), q.skuNo(), q.storeNo(), row.version(),
                row.onHand(), row.reserved(), row.safety()));
        Data data = new Data(q, q.entityNo(), q.skuNo(), q.storeNo(), null, Integer.toString(row.available()),
                revision);
        Instant now = Instant.now();
        return new Facts(Status.KNOWN, data, now, now.plusSeconds(30), "INVENTORY:" + PricingSnapshotHash.of(data));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
