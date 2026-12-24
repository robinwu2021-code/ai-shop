package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityVersion;
import ai.neargo.shop.promotion.mapper.PmtActivityVersionMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.service.BrandActivityOwnershipService;
import ai.neargo.shop.spi.marketing.BrandPromotionScopePort;
import ai.neargo.shop.spi.org.ScopeCodes;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * 连锁活动归谁、哪些门店能用。归属记在活动行的集团号与品牌号上，参加的门店以发布的那一版为准，都在会员营销库；
 * 门店现在还在不在这个品牌里，问组织端口。
 */
@Service("brandActivityOwnershipService")
public class BrandActivityOwnershipServiceImpl implements BrandActivityOwnershipService {
    private final ActivityMapper activities;
    private final PmtActivityVersionMapper versions;
    private final ObjectProvider<BrandPromotionScopePort> organization;
    private final ObjectMapper json;

    public BrandActivityOwnershipServiceImpl(ActivityMapper activities, PmtActivityVersionMapper versions,
            ObjectProvider<BrandPromotionScopePort> organization, ObjectMapper json) {
        this.activities = activities;
        this.versions = versions;
        this.organization = organization;
        this.json = json;
    }

    @Override
    public boolean visible(ActivityActor actor, PmtActivity row) {
        if (!branded(row)) {
            return actor.brandNo() == null;
        }
        return actor.brandNo() != null
                && actor.tenantNo().equals(row.getTenantNo())
                && actor.managementNo().equals(row.getManagementNo())
                && actor.brandNo().equals(row.getBrandNo())
                && actor.entityNo().equals(row.getEntityNo());
    }

    @Override
    public boolean ordinaryScope(ActivityActor actor, UnifiedActivityDefinition definition) {
        var brands = organization.getIfAvailable();
        var chosen = definition.storeParticipationScope();
        if (brands == null || actor.brandNo() == null || !"ORDER".equals(definition.scene())
                || !"STORES".equals(chosen.mode()) || actor.allowedStores() == null
                || !actor.allowedStores().containsAll(chosen.refs())) {
            return false;
        }
        var scope = brands.find(actor.tenantNo(), actor.managementNo(), actor.brandNo(), actor.entityNo());
        return scope != null && scope.stores().stream().map(BrandPromotionScopePort.Store::storeNo).toList()
                .containsAll(chosen.refs());
    }

    @Override
    public boolean participates(PmtActivity activity, String entity, String store) {
        var brands = organization.getIfAvailable();
        if (brands == null || store == null || !branded(activity) || activity.getBrandNo() == null) {
            return false;
        }
        var scope = brands.find(activity.getTenantNo(), activity.getManagementNo(), activity.getBrandNo(),
                activity.getEntityNo());
        return scope != null
                && scope.stores().stream().anyMatch(s -> s.storeNo().equals(store) && s.entityNo().equals(entity))
                && publishedStores(activity).contains(store);
    }

    @Override
    public List<String> ordinaryActivities(String tenant, String entity, String store) {
        var brands = organization.getIfAvailable();
        var joined = brands == null ? List.<String>of() : brands.activeBrands(tenant, store, entity);
        if (joined.isEmpty()) {
            return List.of();
        }
        return activities.selectList(Wrappers.<PmtActivity>lambdaQuery()
                .select(PmtActivity::getActivityNo)
                .eq(PmtActivity::getTenantNo, tenant)
                .eq(PmtActivity::getOwner, ScopeCodes.BRAND)
                .in(PmtActivity::getBrandNo, joined)
                .eq(PmtActivity::getScene, "ORDER")
                .eq(PmtActivity::getStatus, PmtActivity.RUNNING)
                .isNull(PmtActivity::getArchivedAt)).stream().map(PmtActivity::getActivityNo).toList();
    }

    private List<String> publishedStores(PmtActivity activity) {
        var version = versions.selectOne(Wrappers.<PmtActivityVersion>lambdaQuery()
                .eq(PmtActivityVersion::getTenantNo, activity.getTenantNo())
                .eq(PmtActivityVersion::getActivityNo, activity.getActivityNo())
                .eq(PmtActivityVersion::getVersionNo, activity.getCurrentVersionNo()));
        return version == null ? List.of()
                : json.readValue(version.getRuleSnapshot(), ActivityVersionServiceImpl.PublishedSnapshot.class)
                        .definition().storeParticipationScope().refs();
    }

    private static boolean branded(PmtActivity row) {
        return Objects.equals(ScopeCodes.BRAND, row.getOwner());
    }
}
