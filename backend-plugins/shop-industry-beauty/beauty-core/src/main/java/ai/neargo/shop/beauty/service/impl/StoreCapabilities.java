package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.entity.BtyStorePolicy;
import ai.neargo.shop.beauty.mapper.BeautyMappers;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 门店开了哪些能力（{@code ind_store_policy.capabilities}）。没有政策、或没开，都是没启用。 */
public final class StoreCapabilities {
    private final AppointmentPersistence db;
    private final BeautyMappers.StorePolicyMapper policies;

    public StoreCapabilities(AppointmentPersistence db, BeautyMappers.StorePolicyMapper policies) {
        this.db = db;
        this.policies = policies;
    }

    boolean enabled(String entity, String store, String capability) {
        var head = db.read(() -> policies.selectOne(BtyStorePolicy.beautyQuery()
                .eq(BtyStorePolicy::getTenantNo, BeautyTenant.NO).eq(BtyStorePolicy::getEntityNo, entity)
                .eq(BtyStorePolicy::getStoreNo, store).eq(BtyStorePolicy::getStatus, BtyStorePolicy.ACTIVE)));
        return head != null && head.capabilitySet(db.json).contains(capability);
    }

    /** 这些门店里开了的，一次查完；元素是（主体，门店）。 */
    Set<List<String>> enabledAmong(Collection<List<String>> scopes, String capability) {
        if (scopes.isEmpty()) return Set.of();
        var wanted = Set.copyOf(scopes);
        return db.read(() -> policies.selectList(BtyStorePolicy.beautyQuery()
                        .eq(BtyStorePolicy::getTenantNo, BeautyTenant.NO)
                        .in(BtyStorePolicy::getEntityNo, wanted.stream().map(List::getFirst).distinct().toList())
                        .in(BtyStorePolicy::getStoreNo, wanted.stream().map(List::getLast).distinct().toList())
                        .eq(BtyStorePolicy::getStatus, BtyStorePolicy.ACTIVE))).stream()
                .filter(head -> head.capabilitySet(db.json).contains(capability))
                .map(head -> List.of(head.getEntityNo(), head.getStoreNo())).filter(wanted::contains)
                .collect(Collectors.toSet());
    }
}
