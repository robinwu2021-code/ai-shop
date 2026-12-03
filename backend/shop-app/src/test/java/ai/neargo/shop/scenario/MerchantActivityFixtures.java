package ai.neargo.shop.scenario;

import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityAudience;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.entity.PmtActivityRule;
import ai.neargo.shop.promotion.service.impl.MerchantActivityScopes;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 测试里直接插 {@code pmt_activity} 之后，给它发布一版范围与规则（TDD-会员营销库收敛 P6-R2）。
 * 原来这些测试直接插 pmt_activity_goods / _audience / _rule，那三张表已不在新库设计里。
 */
final class MerchantActivityFixtures {

    private MerchantActivityFixtures() {
    }

    static void publish(MerchantActivityScopes scopes, JdbcTemplate jdbc, String activityNo,
                        List<PmtActivityGoods> goods, List<PmtActivityAudience> audience,
                        List<PmtActivityRule> rules) {
        var head = new PmtActivity();
        head.setActivityNo(activityNo);
        head.setTenantNo(jdbc.queryForObject("select tenant_no from pmt_activity where activity_no=?",
                String.class, activityNo));
        head.setCurrentVersionNo(jdbc.queryForObject(
                "select current_version_no from pmt_activity where activity_no=?", String.class, activityNo));
        String version = scopes.publish(head, goods, audience, rules, "TEST");
        jdbc.update("update pmt_activity set current_version_no=? where activity_no=?", version, activityNo);
    }

    static PmtActivityGoods goods(String type, String ref) {
        var g = new PmtActivityGoods();
        g.setScopeType(type);
        g.setRefNo(ref);
        return g;
    }

    static PmtActivityAudience audience(String type, String value) {
        var a = new PmtActivityAudience();
        a.setAudienceType(type);
        a.setAudienceValue(value);
        return a;
    }

    static PmtActivityRule rule(String kind, int seq, String type, String params) {
        var r = new PmtActivityRule();
        r.setKind(kind);
        r.setSeq(seq);
        r.setRuleType(type);
        r.setParams(params);
        return r;
    }

    /** 清掉一个活动的全部版本与范围行（各测试的 @AfterEach 用） */
    static void drop(JdbcTemplate jdbc, String activityNo) {
        jdbc.update("delete from pmt_activity_scope where owner_type='ACTIVITY' and owner_no=?", activityNo);
        jdbc.update("delete from pmt_activity_version where activity_no=?", activityNo);
    }
}
