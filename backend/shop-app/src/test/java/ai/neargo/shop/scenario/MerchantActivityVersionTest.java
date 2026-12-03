package ai.neargo.shop.scenario;

import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityDraft;
import ai.neargo.shop.promotion.dto.ActivityVOs.ActivityVO;
import ai.neargo.shop.promotion.dto.ActivityVOs.RuleItem;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityAudience;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.service.ActivityService;
import ai.neargo.shop.promotion.service.impl.MerchantActivityScopes;
import ai.neargo.shop.spi.marketing.AudienceRefPort;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 商家活动的商品、人群、组合规则按发布版本冻结（TDD-会员营销库收敛 P6-R2）。
 *
 * <p>新库没有 pmt_activity_goods / pmt_activity_audience / pmt_activity_rule：
 * 范围进 pmt_activity_scope（owner_type=ACTIVITY + 版本号），规则集进 pmt_activity_version.rule_snapshot，
 * 一律按 pmt_activity.current_version_no 读。
 */
@SpringBootTest
@ActiveProfiles("test")
class MerchantActivityVersionTest {

    private static final String ENTITY = "M0001";

    @Autowired private ActivityService activityService;
    @Autowired private MerchantActivityScopes scopes;
    @Autowired private AudienceRefPort audienceRefs;
    /** 这些表都在会员营销库：走会员营销句柄（单库时它就是主库） */
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired void memberMarketingData(@org.springframework.beans.factory.annotation.Qualifier(
            ai.neargo.shop.common.config.ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) javax.sql.DataSource data) {
        jdbc = new org.springframework.jdbc.core.JdbcTemplate(data);
    }

    private final List<String> made = new ArrayList<>();

    @AfterEach
    void drop() {
        for (String no : made) {
            jdbc.update("delete from pmt_activity_scope where owner_type='ACTIVITY' and owner_no=?", no);
            jdbc.update("delete from pmt_activity_version where activity_no=?", no);
            jdbc.update("delete from pmt_activity where activity_no=?", no);
        }
        made.clear();
    }

    @Test
    @DisplayName("★★★ 保存即发布：首存出第 1 版并写当前版本号，范围与规则从该版读回")
    void firstSavePublishesVersionOne() {
        ActivityVO a = save(combo(null, List.of("G0001")));

        String current = currentVersion(a.activityNo());
        assertThat(current).as("主表必须指向一个已发布版本").isNotNull();
        assertThat(jdbc.queryForObject("select schema_version from pmt_activity_version where version_no=?",
                Integer.class, current)).isEqualTo(MerchantActivityScopes.SCHEMA_VERSION);
        assertThat(jdbc.queryForList("select ref_no from pmt_activity_scope where owner_type='ACTIVITY'"
                + " and owner_no=? and version_no=? and scope_dimension='TARGET'", String.class,
                a.activityNo(), current)).containsExactly("G0001");
        ActivityVO back = activityService.detail(ENTITY, a.activityNo());
        assertThat(back.goodsNos()).containsExactly("G0001");
        assertThat(back.rules()).hasSize(2);
        assertThat(back.rules().get(0).goodsNos()).containsExactly("G0001");
    }

    @Test
    @DisplayName("★★ 商品、人群、规则都没变的再次保存不出新版")
    void unchangedSaveKeepsTheVersion() {
        ActivityVO a = save(combo(null, List.of("G0001")));
        String first = currentVersion(a.activityNo());

        save(combo(a.activityNo(), List.of("G0001")));

        assertThat(currentVersion(a.activityNo())).isEqualTo(first);
        assertThat(versionCount(a.activityNo())).isEqualTo(1);
    }

    @Test
    @DisplayName("★★★ 改商品出第 2 版；旧版本行不变；按商品反查只认当前版")
    void changedGoodsPublishesANewVersion() {
        ActivityVO a = save(combo(null, List.of("G0001")));
        String first = currentVersion(a.activityNo());

        save(combo(a.activityNo(), List.of("G0002")));

        String second = currentVersion(a.activityNo());
        assertThat(second).isNotEqualTo(first);
        assertThat(versionCount(a.activityNo())).isEqualTo(2);
        assertThat(jdbc.queryForList("select ref_no from pmt_activity_scope where owner_no=? and version_no=?"
                + " and scope_dimension='TARGET'", String.class, a.activityNo(), first))
                .as("旧版本是对账依据，不改不删").containsExactly("G0001");
        assertThat(scopes.goodsReferencing(ENTITY, PmtActivityGoods.GOODS, List.of("G0001")))
                .extracting(PmtActivityGoods::getActivityNo).doesNotContain(a.activityNo());
        assertThat(scopes.goodsReferencing(ENTITY, PmtActivityGoods.GOODS, List.of("G0002")))
                .extracting(PmtActivityGoods::getActivityNo).contains(a.activityNo());
        assertThat(activityService.conflicts(ENTITY, List.of("G0002")))
                .extracting(c -> c.activityNo()).contains(a.activityNo());
    }

    @Test
    @DisplayName("★★ 合并标签：当前版人群改指目标标签并出新版，源标签不再被引用")
    void retargetingATagPublishesANewVersion() {
        ActivityVO a = save(combo(null, List.of("G0001")));
        var head = jdbc.queryForObject("select current_version_no from pmt_activity where activity_no=?",
                String.class, a.activityNo());
        var activity = new PmtActivity();
        activity.setActivityNo(a.activityNo());
        activity.setTenantNo("MAIN");
        activity.setCurrentVersionNo(head);
        var tag = new PmtActivityAudience();
        tag.setAudienceType(PmtActivityAudience.TAG);
        tag.setAudienceValue("TAG-MAV-FROM");
        String tagged = scopes.publish(activity, scopes.goods(List.of(a.activityNo())), List.of(tag),
                scopes.rules(a.activityNo()), "TEST");
        jdbc.update("update pmt_activity set current_version_no=? where activity_no=?", tagged, a.activityNo());
        assertThat(audienceRefs.activitiesUsing(ENTITY, PmtActivityAudience.TAG, "TAG-MAV-FROM"))
                .extracting(r -> r.refNo()).contains(a.activityNo());

        assertThat(audienceRefs.retargetTag(ENTITY, "TAG-MAV-FROM", "TAG-MAV-TO")).isEqualTo(1);

        assertThat(currentVersion(a.activityNo())).isNotEqualTo(tagged);
        assertThat(audienceRefs.activitiesUsing(ENTITY, PmtActivityAudience.TAG, "TAG-MAV-FROM")).isEmpty();
        assertThat(audienceRefs.activitiesUsing(ENTITY, PmtActivityAudience.TAG, "TAG-MAV-TO"))
                .extracting(r -> r.refNo()).contains(a.activityNo());
        assertThat(activityService.detail(ENTITY, a.activityNo()).goodsNos())
                .as("只改人群，商品随新版原样带上").containsExactly("G0001");
    }

    private String currentVersion(String activityNo) {
        return jdbc.queryForObject("select current_version_no from pmt_activity where activity_no=?",
                String.class, activityNo);
    }

    private int versionCount(String activityNo) {
        return jdbc.queryForObject("select count(*) from pmt_activity_version where activity_no=?",
                Integer.class, activityNo);
    }

    private ActivityVO save(ActivityDraft d) {
        ActivityVO v = activityService.save(ENTITY, d, "TEST");
        if (!made.contains(v.activityNo())) {
            made.add(v.activityNo());
        }
        return v;
    }

    /** 还没开始的自己组合活动：买指定商品满 100 减 5 */
    private static ActivityDraft combo(String no, List<String> goods) {
        long now = System.currentTimeMillis();
        return new ActivityDraft(no, "版本测试", null, null,
                PmtActivity.TRIGGER_COMBO, null, null,
                PmtActivity.BENEFIT_COMBO, null, null, null,
                PmtActivity.ONE_OFF, now + 3_600_000L, now + 86_400_000L, null, 100, null,
                List.of(), goods,
                null, null, null, null, null, null, null,
                List.of(new RuleItem("CONDITION", "GOODS", null, null, null, null, goods),
                        new RuleItem("BENEFIT", "CUT", 500L, null, null, null, null)));
    }
}
