package ai.neargo.shop.spi.entitlement;

import ai.neargo.shop.spi.entitlement.EntitlementUsePort.AssetKind;
import java.time.Instant;

/** Shared shapes of payment-owned consumer projections; no principal/bonus pools, tokens or authorization references. */
public interface EntitlementQueryPort {
    enum AssetState { PENDING_ACTIVATION, ACTIVE, FROZEN, EXHAUSTED, EXPIRED, REVOKED }

    record UsageItem(String usageNo, AssetKind assetKind, String title, Long amountMinor, String currency,
                     Integer units, String storeNo, String storeName, Instant occurredAt, String status, String documentNo) {
        public UsageItem(String usageNo, AssetKind assetKind, String title, Long amountMinor, String currency,
                         Integer units, String storeNo, String storeName, Instant occurredAt, String status) {
            this(usageNo, assetKind, title, amountMinor, currency, units, storeNo, storeName, occurredAt, status, null);
        }
    }

    /** Opaque cursors are bounded independently of business IDs; implementations verify their signature/scope. */
    static void checkPage(String cursor, int size) {
        ContractChecks.require(size >= 1 && size <= 50);
        ContractChecks.require(cursor == null || (!cursor.isBlank() && cursor.length() <= 512));
    }
}
