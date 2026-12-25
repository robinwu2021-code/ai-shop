package ai.neargo.shop.trade.entitlement;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.entity.OrdItem;
import java.util.List;
import tools.jackson.databind.ObjectMapper;

/** Authorization and source-owner preflight hash the exact same sorted order snapshot. */
public final class EntitlementOrderSnapshotPolicy {
    private EntitlementOrderSnapshotPolicy() { }
    public static String hash(ObjectMapper json, OrdOrder order, List<OrdSubOrder> subs, List<OrdItem> items) {
        return Digests.sha256Hex(json.writeValueAsString(List.of(order, subs, items)));
    }
}
