package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.gateway.core.function.FunctionRegistry;
import ai.neargo.shop.merchant.service.RoleCatalog;
import ai.neargo.shop.platform.perm.PermConfigService;
import ai.neargo.shop.portal.biz.feature.StoreFeature;
import ai.neargo.shop.portal.biz.feature.StoreFeatureMatrix;
import java.util.HashSet;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Read the same store snapshot as the feature page. Shared points need one eligible feature. */
@Component
@Profile("api")
public class RoleTemplatePolicy implements RoleCatalog.StorePolicy {
    private final PermConfigService config;
    private final FunctionRegistry registry;
    private final ObjectProvider<BizStoreFeatureController> stores;

    public RoleTemplatePolicy(PermConfigService config, FunctionRegistry registry,
                              ObjectProvider<BizStoreFeatureController> stores) {
        this.config = config;
        this.registry = registry;
        this.stores = stores;
    }

    public RoleCatalog.Policy current() {
        return forStore(BizContext.requireStoreNo());
    }

    @Override
    public RoleCatalog.Policy forStore(String storeNo) {
        if (!BizContext.requireStoreNo().equals(storeNo)) {
            return new RoleCatalog.Policy(null, null, Set.of());
        }
        Set<String> points = new HashSet<>();
        config.functions("BIZ").stream().flatMap(f -> f.points().stream())
                .filter(p -> "DONE".equals(p.backendStatus()) || "IMPLEMENTED".equals(p.backendStatus()))
                .map(p -> p.permCode()).filter(p -> p != null && BizPerms.assignableCodes().contains(p)
                        && registry.registered(Realm.MERCHANT, p)).forEach(points::add);
        var provider = stores.getIfAvailable();
        if (provider == null) return new RoleCatalog.Policy(null, null, points);
        var store = provider.features(storeNo);
        var allowed = store.features().stream().filter(StoreFeatureMatrix.FeatureState::canUse)
                .map(StoreFeatureMatrix.FeatureState::featureCode).toList();
        Set<String> mapped = new HashSet<>();
        Set<String> eligible = new HashSet<>();
        for (StoreFeature feature : StoreFeature.values()) {
            mapped.addAll(feature.usePerms());
            mapped.addAll(feature.managePerms());
            if (allowed.contains(feature.code())) {
                eligible.addAll(feature.usePerms());
                eligible.addAll(feature.managePerms());
            }
        }
        mapped.removeAll(eligible);
        points.removeAll(mapped);
        return new RoleCatalog.Policy(store.businessTypeCode(), store.currentTier(), points);
    }
}
