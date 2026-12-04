package ai.neargo.shop.invbridge.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.inventory.integration.InventoryErrors;
import ai.neargo.shop.invbridge.MerchantStockDigestService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** 远程形态的单商家进销存概况（TDD-进销存独立服务与多业态 §2.33 AC-33.6）：服务 {@code GET /digest}；服务上还没开账回 null。 */
@Service
@ConditionalOnInventoryService
public class RemoteMerchantStockDigestService implements MerchantStockDigestService {

    private final ObjectProvider<InventoryClient> client;

    public RemoteMerchantStockDigestService(ObjectProvider<InventoryClient> client) {
        this.client = client;
    }

    @Override
    public Digest of(String entityNo) {
        InventoryHostApi.Digest d;
        try {
            d = client.getObject().owner(entityNo, null, "SYSTEM").digest();
        } catch (InventoryException e) {
            if (e.error() == InventoryError.NOT_FOUND) {
                return null;
            }
            throw InventoryErrors.toShop(e);
        }
        return new Digest(entityNo, d.ownerId(), d.itemCount(), d.shortageCount(), d.staleCount(), d.ledgerCount(),
                d.lastLedgerAt(), d.openCountNo());
    }
}
