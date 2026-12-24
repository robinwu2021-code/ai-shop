package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.ActivityPresetViews.PresetView;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.policy.ActivityPreset;
import ai.neargo.shop.promotion.policy.ActivityPresetCatalog;
import ai.neargo.shop.promotion.service.ActivityPresetService;
import ai.neargo.shop.spi.promotion.ActivityCapability;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** Inspect every shipped recommendation against actual trusted owner evidence, never a client capability list. */
@SpringBootTest(properties={"shop.member-code.enabled=true","shop.core.entitlement.authorization.enabled=true",
        "shop.promotion.activity.enabled=true","shop.promotion.presets.enabled=true",
        "shop.pay.entitlement.catalog.enabled=true","shop.pay.entitlement.issue.enabled=true",
        "shop.pay.entitlement.use.enabled=true","shop.pay.paid-card.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:preset-acceptance;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class PresetCapabilityAcceptanceTest {
    @Autowired ActivityPresetService presets;
    @Autowired ActivityPresetCatalog rows;
    @Autowired PromotionFeatureProperties features;
    @Autowired JdbcTemplate jdbc;
    @Test void allFortyActivitiesAndSixPaidProductsHaveKnownRequirementsAndTruthfulAvailability() throws Exception {
        String entity=UUID.randomUUID().toString(),actor=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO mch_entity(entity_no,owner_user_no,name,status,industry,market,tenant_no,"
                + "created_at,updated_at) VALUES(?,?,'matrix','ACTIVE','LIFE_SERVICE','CN','MAIN',"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",entity,actor);
        var owner=new ActivityActor("MAIN",entity,actor,null);
        var all=new ArrayList<>(rows.list(ActivityPresetCatalog.ACTIVITY));
        all.addAll(rows.list(ActivityPresetCatalog.PAID_PRODUCT));
        assertThat(all).hasSize(46);
        var known=Arrays.stream(ActivityCapability.values()).map(Enum::name).toList();
        for(var row:all) {
            assertThat(known).as(row.templateCode()+" requirement").containsAll(row.requiredCapabilities());
        }
        assertThat(features.getPresets().getEnabledCodes()).as("随包发布的预置默认一条都不开放").isEmpty();
        assertThat(presets.list(owner,"ACTIVITY",null,null,null,1,100).records())
                .allSatisfy(p -> assertThat(p.available()).isFalse());
        assertThat(presets.list(owner,"PAID_PRODUCT",null,null,null,1,100).records())
                .allSatisfy(p -> assertThat(p.available()).isFalse());
        // This context only: reveal capability evidence without changing any shipped configuration.
        features.getPresets().setEnabledCodes(all.stream().map(ActivityPreset::templateCode).collect(Collectors.toSet()));
        var views=new ArrayList<>(presets.list(owner,"ACTIVITY",null,null,null,1,100).records());
        views.addAll(presets.list(owner,"PAID_PRODUCT",null,null,null,1,100).records());
        // 储值预置靠旧储值的能力证明开放，那套已随旧储值删掉；现在充值走储值方案，不经活动，所以如实报不可用
        var recharge=Set.of("AP008","AP024","AP030","AP034","AP037");
        var executable=Set.of("AP004","AP009","AP010","EP001","EP002","EP003","EP004","EP005","EP006");
        var report=new ArrayList<>(List.of("# 预置活动与付费卡能力矩阵", "",
                "状态：后端能力验收矩阵；正式预置默认关闭，生产部署另行验收。", "",
                "来源：PresetCapabilityAcceptanceTest。仅测试环境显式开启开关及预置；随包发布的46项仍默认关闭。",
                "可执行表示当前实现与运行门禁均满足，不表示每一业态已通过生产部署验收。", "",
                "| 编号 | 名称 | 分类 | 业态 | 场景/模型 | 测试配置可执行 | 缺口 |", "|---|---|---|---|---|---|---|"));
        for(PresetView p:views) {
            assertThat(p.available()).as(p.templateCode()+" "+p.missingCapabilities())
                    .isEqualTo(executable.contains(p.templateCode()));
            if(!p.available()) assertThat(p.missingCapabilities()).as(p.templateCode())
                    .contains(recharge.contains(p.templateCode())?"PAY_CREDIT":"PRESET_EXECUTOR");
            report.add("| "+p.templateCode()+" | "+p.name()+" | "+p.category()+" | "
                    +String.join("、",p.industryTags())+" | "+p.draftSchema().path("usageModel").asText(p.scene())
                    +" | "+(p.available()?"是":"否")+" | "+String.join(", ",p.missingCapabilities())+" |");
        }
        Files.write(Path.of("target/entitlement-preset-capabilities.md"),report);
    }
}
