package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Benefit;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Rule;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Schedule;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Tier;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Trigger;
import ai.neargo.shop.promotion.dto.UnifiedActivityViews.SaveDraft;
import ai.neargo.shop.promotion.service.ActivityCapabilityEvidence;
import ai.neargo.shop.promotion.service.ActivityGovernanceService;
import ai.neargo.shop.promotion.service.ActivityVersionService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.promotion.service.EntitlementScopeValidationService;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.promotion.ActivityCapability;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Persistent management flow; only external owner admission is a fixture. No command or mapper mocks. */
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true", "shop.promotion.presets.enabled=true", "shop.promotion.presets.enabled-codes=AP009,AP008",
        "spring.datasource.url=jdbc:h2:mem:activity-management;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
@Import(UnifiedActivityManagementFlowTest.Readiness.class)
class UnifiedActivityManagementFlowTest {
    @Autowired ActivityVersionService service;
    @Autowired ActivityGovernanceService operations;
    @Autowired CouponTemplateService coupons;
    @Autowired JdbcTemplate jdbc;
    /** 会员营销表走会员营销句柄（单库时它就是主库） */
    private JdbcTemplate mm;

    @Autowired void memberMarketingData(@org.springframework.beans.factory.annotation.Qualifier(
            ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) javax.sql.DataSource data) {
        mm = new JdbcTemplate(data);
    }
    @MockitoBean EntitlementScopeValidationService scope;
    private final ActivityActor actor = new ActivityActor("MAIN", "M-MGMT-" + UUID.randomUUID(), "U-MGMT", null);
    private String key() { return "K" + UUID.randomUUID().toString().replace("-", ""); }
    private UnifiedActivityDefinition definition(boolean permanent) {
        return new UnifiedActivityDefinition("满额优惠", "ORDER", "AP009", 1,
                new RedemptionScope("STORES", List.of("ST-MGMT")), null,
                new Schedule(permanent ? "ALWAYS_ON" : "ONE_OFF", Instant.now().minusSeconds(30),
                        permanent ? null : Instant.now().plusSeconds(3600), "UTC", List.of(), null, null),
                new Rule(1, new Trigger("AMOUNT", 1000L, null),
                        List.of(new Benefit("CUT", 100L, null, null, null)), List.of()), 10L, 1000L, 1, "TWD");
    }
    @Test void draftNullClearPublishPauseResumeAndEndPersistAndReplay() {
        var draft = service.saveDraft(actor, new SaveDraft(null, null, definition(false)), key());
        var edited = service.saveDraft(actor, new SaveDraft(draft.activityNo(), draft.revision(), definition(true)), key());
        assertThat(edited.revision()).isGreaterThan(draft.revision());
        assertThat(mm.queryForObject("SELECT end_at FROM pmt_activity WHERE activity_no=?", LocalDateTime.class,
                draft.activityNo())).isNull();
        String publishKey = key();
        var version = service.publish(actor, draft.activityNo(), edited.revision(), publishKey);
        var running = service.get(actor, draft.activityNo());
        assertThat(running.status()).isEqualTo("RUNNING");
        assertThat(running.currentVersionNo()).isEqualTo(version.versionNo());
        var paused = service.changeStatus(actor, draft.activityNo(), running.revision(), "PAUSED", "暂停检查", key());
        assertThat(service.get(actor, draft.activityNo()).status()).isEqualTo("PAUSED");
        assertThatThrownBy(() -> service.saveDraft(actor,
                new SaveDraft(draft.activityNo(), paused.revision(), definition(true)), key())).isInstanceOf(BizException.class);
        var resumed = service.changeStatus(actor, draft.activityNo(), paused.revision(), "RUNNING", "检查完成", key());
        var ended = service.changeStatus(actor, draft.activityNo(), resumed.revision(), "ENDED", "活动结束", key());
        assertThat(service.get(actor, draft.activityNo()).status()).isEqualTo("ENDED");
        assertThat(service.publish(actor, draft.activityNo(), edited.revision(), publishKey)).isEqualTo(version);
        assertThatThrownBy(() -> service.changeStatus(actor, draft.activityNo(), ended.revision(), "RUNNING", "不能恢复", key()))
                .isInstanceOf(BizException.class);
        assertThat(mm.queryForObject("SELECT COUNT(*) FROM pmt_activity_version WHERE activity_no=?", Integer.class,
                draft.activityNo())).isEqualTo(1);
        assertThat(mm.queryForObject("SELECT COUNT(*) FROM pmt_quota WHERE quota_dimension='TOTAL' AND activity_no=?", Integer.class,
                draft.activityNo())).isEqualTo(1);
    }
    @Test void publishedScopeFreezesStoreAndSegmentForItsOwnerAndVersion() {
        String segment = key();
        mm.update("""
                INSERT INTO mbr_segment(segment_no,entity_no,name,rule_json,created_at,updated_at)
                VALUES(?,?,?,'{"level":"VIP","page":1,"size":20}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, segment, actor.entityNo(), segment);
        var d = definition(false);
        var targeted = new UnifiedActivityDefinition(d.name(), d.scene(), d.templateCode(), d.templateVersion(),
                d.storeParticipationScope(), segment, d.schedule(), d.rule(), d.quotaLimit(), d.budgetLimitMinor(),
                d.perUserLimit(), d.currency());
        var draft = service.saveDraft(actor, new SaveDraft(null, null, targeted), key());
        var version = service.publish(actor, draft.activityNo(), draft.revision(), key());
        String query = """
                SELECT ref_no FROM pmt_activity_scope
                WHERE tenant_no=? AND owner_type='ACTIVITY' AND owner_no=? AND version_no=?
                  AND scope_dimension=? AND scope_kind=?
                """;
        assertThat(mm.queryForList(query, String.class, actor.tenantNo(), draft.activityNo(), version.versionNo(),
                "TARGET", "STORE")).containsExactly("ST-MGMT");
        assertThat(mm.queryForList(query, String.class, actor.tenantNo(), draft.activityNo(), version.versionNo(),
                "AUDIENCE", "SEGMENT")).containsExactly(segment);
        assertThat(mm.queryForObject("SELECT rule_snapshot FROM pmt_activity_scope WHERE owner_no=? AND version_no=? AND scope_kind='SEGMENT'",
                String.class, draft.activityNo(), version.versionNo()))
                // P3-a 起人群规则按版本只追加，活动冻结的是「人群号@版本号」引用，规则本体在人群版本行里
                .isEqualTo(segment + "@1");
        assertThat(mm.queryForObject("SELECT rule_json FROM mbr_segment WHERE segment_no=? AND version_no=1",
                String.class, segment)).contains("VIP");
    }

    @Test void publishedRechargeTiersBecomeStoredValueTemplatesHiddenFromCoupons() {
        var d = definition(false);
        var recharge = new UnifiedActivityDefinition("充值有礼", "RECHARGE", "AP008", 1, d.storeParticipationScope(), null,
                d.schedule(), new Rule(1, new Trigger("NONE", null, null), List.of(), List.of(
                        new Tier("T1", 10000, 1000, new RedemptionScope("ALL", List.of())),
                        new Tier("T2", 50000, 8000, new RedemptionScope("CATEGORIES", List.of("C1", "C2"))))),
                10L, 100000L, 1, "TWD");
        var draft = service.saveDraft(actor, new SaveDraft(null, null, recharge), key());
        var version = service.publish(actor, draft.activityNo(), draft.revision(), key());
        var rows = mm.queryForList("SELECT * FROM ent_template WHERE activity_no=? ORDER BY paid_amount", draft.activityNo());
        assertThat(rows).hasSize(2).allSatisfy(row -> assertThat(row)
                .containsEntry("kind", "STORED_VALUE").containsEntry("entity_no", actor.entityNo())
                .containsEntry("currency", "TWD").containsEntry("status", "ACTIVE"));
        assertThat(rows).extracting(row -> row.get("paid_amount") + "/" + row.get("bonus_amount"))
                .containsExactly("10000/1000", "50000/8000");
        assertThat(String.valueOf(rows.getLast().get("policy_snapshot"))).contains("T2", version.versionNo());
        String scopes = """
                SELECT CONCAT(scope_kind, ':', ref_no) FROM pmt_activity_scope
                WHERE owner_type='ENT_TEMPLATE' AND owner_no=? AND version_no=? ORDER BY sort_no
                """;
        assertThat(mm.queryForList(scopes, String.class, rows.getFirst().get("template_no"), rows.getFirst().get("version_no")))
                .containsExactly("ALL:*");
        assertThat(mm.queryForList(scopes, String.class, rows.getLast().get("template_no"), rows.getLast().get("version_no")))
                .containsExactly("CATEGORY:C1", "CATEGORY:C2");
        assertThat(coupons.ofMerchants(actor.entityNo())).as("储值档位不是券").isEmpty();
    }

    @Test void statusPublicationAndOperationsStopSharePersistentVersionAndRevision() {
        var draft = service.saveDraft(actor, new SaveDraft(null, null, definition(false)), key());
        var running = service.changeStatus(actor, draft.activityNo(), draft.revision(), "RUNNING", "发布活动", key());
        assertThat(running.currentVersionNo()).isNotBlank();
        var stopped = operations.stop("MAIN", "OP-MGMT", draft.activityNo(), running.revision(), "运营停止检查", key());
        assertThat(stopped.activity().status()).isEqualTo("ENDED");
        assertThat(service.get(actor, draft.activityNo()).status()).isEqualTo("ENDED");
        var foreign = new ActivityActor("MAIN", "M-FOREIGN", "U-MGMT", null);
        assertThatThrownBy(() -> service.get(foreign, draft.activityNo())).isInstanceOf(BizException.class);
        var restricted = new ActivityActor("MAIN", actor.entityNo(), "U-MGMT", Set.of("ST-OTHER"));
        assertThatThrownBy(() -> service.get(restricted, draft.activityNo())).isInstanceOf(BizException.class);
    }
    @TestConfiguration static class Readiness {
        @Bean ActivityCapabilityEvidence managementFixtureEvidence() {
            return actor -> EnumSet.allOf(ActivityCapability.class);
        }
    }
}
