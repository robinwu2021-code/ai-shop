package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Benefit;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Rule;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Schedule;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Trigger;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityVersion;
import ai.neargo.shop.promotion.mapper.PmtActivityVersionMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.marketing.BrandPromotionScopePort;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;

/** 连锁活动的归属读活动行，参加的门店读发布的那一版 */
class BrandActivityOwnershipServiceTest {
    private final ActivityMapper activities = mock(ActivityMapper.class);
    private final PmtActivityVersionMapper versions = mock(PmtActivityVersionMapper.class);
    private final BrandPromotionScopePort brands = mock(BrandPromotionScopePort.class);
    private final ObjectMapper json = new ObjectMapper();
    private final BrandActivityOwnershipServiceImpl service = service(brands);

    @BeforeAll
    static void tableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), PmtActivity.class);
    }

    @Test
    void onlyTheOwningBrandSeesItsActivity() {
        assertThat(service.visible(actor("M1", "B1"), activity())).isTrue();
        assertThat(service.visible(actor("M1", "B2"), activity())).isFalse();
        assertThat(service.visible(actor("M2", "B1"), activity())).isFalse();
        assertThat(service.visible(new ActivityActor("MAIN", "HQ", "U1", null), activity())).isFalse();
    }

    @Test
    void storeMustBePublishedAndStillInTheBrand() {
        published("S1", "S2");
        when(brands.find("MAIN", "M1", "B1", "HQ")).thenReturn(brand("S2", "S3"));
        assertThat(service.participates(activity(), "E1", "S2")).isTrue();
        assertThat(service.participates(activity(), "E9", "S2")).as("门店换了主体").isFalse();
        assertThat(service.participates(activity(), "E1", "S1")).as("已退出品牌").isFalse();
        assertThat(service.participates(activity(), "E1", "S3")).as("发布时没选").isFalse();
    }

    @Test
    void storeOutsideAnyBrandNeverTouchesTheDatabase() {
        when(brands.activeBrands("MAIN", "S9", "E9")).thenReturn(List.of());
        assertThat(service.ordinaryActivities("MAIN", "E9", "S9")).isEmpty();
        assertThat(service(null).ordinaryActivities("MAIN", "E9", "S9")).isEmpty();
        verifyNoInteractions(activities, versions);
    }

    @Test
    void brandStoreFindsRunningBrandActivities() {
        when(brands.activeBrands("MAIN", "S2", "E1")).thenReturn(List.of("B1"));
        when(activities.selectList(any())).thenReturn(List.of(activity()));
        assertThat(service.ordinaryActivities("MAIN", "E1", "S2")).containsExactly("A1");
    }

    private BrandActivityOwnershipServiceImpl service(BrandPromotionScopePort port) {
        var beans = new StaticListableBeanFactory();
        if (port != null) {
            beans.addBean("brands", port);
        }
        return new BrandActivityOwnershipServiceImpl(activities, versions,
                beans.getBeanProvider(BrandPromotionScopePort.class), json);
    }

    private void published(String... stores) {
        var definition = new UnifiedActivityDefinition("cut", "ORDER", "AP009", 1,
                new RedemptionScope("STORES", List.of(stores)), null,
                new Schedule("ONE_OFF", Instant.now(), Instant.now().plusSeconds(600), "UTC", List.of(), null, null),
                new Rule(1, new Trigger("AMOUNT", 1000L, null),
                        List.of(new Benefit("CUT", 100L, null, null, null)), List.of()),
                10L, 1000L, 1, "CNY");
        var version = new PmtActivityVersion();
        version.setRuleSnapshot(json.writeValueAsString(
                new ActivityVersionServiceImpl.PublishedSnapshot(definition, null)));
        when(versions.selectOne(any())).thenReturn(version);
    }

    private static BrandPromotionScopePort.Brand brand(String... stores) {
        return new BrandPromotionScopePort.Brand("M1", "B1", "HQ", 1, 1, List.of(stores).stream()
                .map(s -> new BrandPromotionScopePort.Store(s, "E1", 1, "BIND", 1, "CN")).toList());
    }

    private static ActivityActor actor(String management, String brand) {
        return new ActivityActor("MAIN", "HQ", "U1", Set.of("S1"), management, brand);
    }

    private static PmtActivity activity() {
        var row = new PmtActivity();
        row.setTenantNo("MAIN");
        row.setActivityNo("A1");
        row.setEntityNo("HQ");
        row.setOwner("BRAND");
        row.setManagementNo("M1");
        row.setBrandNo("B1");
        row.setCurrentVersionNo("AV1");
        return row;
    }
}
