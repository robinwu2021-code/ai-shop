package ai.neargo.shop.product.policy;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.dto.GoodsPricingPolicyCommands.Context;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort.Scope;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Tax classification edits require the merchant owner, just like merchant tax settings.
 * Store ownership is checked against the store→entity mapping, not the customer-facing store directory:
 * an entity still waiting for its licence (PENDING_LICENSE) manages its own goods too (user decision 2026-12-03).
 */
@Component
public class GoodsPricingPolicyAccessPolicy {
    private final MerchantQueryPort stores;
    public GoodsPricingPolicyAccessPolicy(MerchantQueryPort stores) { this.stores = stores; }
    public Context context(boolean write) {
        var user = SecurityUtils.requireUser();
        if (!"MAIN".equals(user.tenantNo()) || user.realm() != Realm.MERCHANT
                || (write && !BizContext.current().owner())) throw forbidden();
        String entity = BizContext.requireMerchantNo(); String store = BizContext.requireStoreNo();
        if (!BizContext.current().storeNos().contains(store)) throw forbidden();
        if (!entity.equals(stores.entityOfStores(List.of(store)).get(store))) throw forbidden();
        return new Context(new Scope(user.tenantNo(), entity, store), user.userNo());
    }
    private static BizException forbidden() { return BizException.of(ErrorCode.FORBIDDEN); }
}
