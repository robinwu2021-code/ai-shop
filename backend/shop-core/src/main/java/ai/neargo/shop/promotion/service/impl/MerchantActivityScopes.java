package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.entity.MerchantScopeRow;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityAudience;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.entity.PmtActivityRule;
import ai.neargo.shop.promotion.entity.PmtActivityScope;
import ai.neargo.shop.promotion.entity.PmtActivityVersion;
import ai.neargo.shop.promotion.mapper.PmtActivityScopeMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityVersionMapper;
import ai.neargo.shop.promotion.service.ActivityCommandDeduplicator;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 商家活动（{@code draft_snapshot} 为空的那一套）的规则集与范围：按发布版本冻结（TDD-会员营销库收敛 P6-R2）。
 *
 * <p>商家活动没有草稿，「保存」就是发布：本次的商品、人群、组合规则与当前版本完全相同就沿用当前版本，
 * 否则新出一版——规则集进 {@code pmt_activity_version.rule_snapshot}（{@link #SCHEMA_VERSION}），
 * 商品与人群进 {@code pmt_activity_scope}（{@code owner_type=ACTIVITY}、本版版本号）。旧版本行不改不删。
 * 时段、限量、预算、状态仍以活动主表为准，所以版本行的时段列对商家活动留空。
 *
 * <p>读一律按 {@code pmt_activity.current_version_no}。返回的 {@link PmtActivityGoods} /
 * {@link PmtActivityAudience} / {@link PmtActivityRule} 是值对象（原三张旧表已不在新库设计里），
 * 调用方的业务判断照旧。所有查询都显式钉主体或活动号，内部绕过数据域。
 */
@Component
public class MerchantActivityScopes {

    /** 商家活动规则集的结构版本；统一活动的发布快照是 1 */
    public static final int SCHEMA_VERSION = 0;
    static final String TARGET = "TARGET";
    static final String AUDIENCE = "AUDIENCE";

    private final PmtActivityScopeMapper scopes;
    private final PmtActivityVersionMapper versions;
    private final ObjectMapper json;

    public MerchantActivityScopes(PmtActivityScopeMapper scopes, PmtActivityVersionMapper versions,
                                  ObjectMapper json) {
        this.scopes = scopes;
        this.versions = versions;
        this.json = json;
    }

    /** 组合规则一行在快照里的形状 */
    public record RuleRow(String kind, Integer seq, String ruleType, String params) { }

    // ---- 写 ----

    /**
     * 发布本次保存的商品、人群与规则，返回应写入 {@code current_version_no} 的版本号。
     * 与 {@code head} 当前版本相同则原样返回当前版本号，不出新版。调用方负责把返回值写回主表。
     */
    public String publish(PmtActivity head, List<PmtActivityGoods> goods, List<PmtActivityAudience> audience,
                          List<PmtActivityRule> rules, String actor) {
        String tenant = tenantOf(head);
        String activityNo = head.getActivityNo();
        String snapshot = json.writeValueAsString(rules.stream()
                .map(r -> new RuleRow(r.getKind(), r.getSeq(), r.getRuleType(), r.getParams())).toList());
        List<PmtActivityScope> rows = new ArrayList<>();
        int sort = 0;
        for (PmtActivityGoods g : goods) {
            rows.add(scope(TARGET, g.getScopeType(), g.getRefNo(), null, sort++));
        }
        sort = 0;
        for (PmtActivityAudience a : audience) {
            rows.add(scope(AUDIENCE, a.getAudienceType(), a.getAudienceValue(),
                    PmtActivityAudience.SEGMENT.equals(a.getAudienceType()) ? encode(a.getRuleSnapshot()) : null,
                    sort++));
        }
        return DataScopeContext.executeWithoutScope(() -> {
            String current = head.getCurrentVersionNo();
            if (current != null && same(tenant, activityNo, current, snapshot, rows)) {
                return current;
            }
            var version = new PmtActivityVersion();
            audit(version, tenant, actor);
            version.setVersionNo(BizKey.next(BizKey.ACTIVITY_VERSION));
            version.setActivityNo(activityNo);
            version.setVersionIndex(versions.lastIndex(tenant, activityNo) + 1);
            version.setSchemaVersion(SCHEMA_VERSION);
            version.setRuleSnapshot(snapshot);
            version.setRuleHash(ActivityCommandDeduplicator.hash(snapshot));
            version.setPublishedBy(actor);
            version.setPublishedAt(now());
            changed(versions.insert(version));
            for (PmtActivityScope row : rows) {
                audit(row, tenant, actor);
                row.setOwnerType("ACTIVITY");
                row.setOwnerNo(activityNo);
                row.setVersionNo(version.getVersionNo());
                changed(scopes.insert(row));
            }
            return version.getVersionNo();
        });
    }

    private boolean same(String tenant, String activityNo, String versionNo, String snapshot,
                         List<PmtActivityScope> rows) {
        var version = versions.selectOne(Wrappers.<PmtActivityVersion>lambdaQuery()
                .eq(PmtActivityVersion::getTenantNo, tenant).eq(PmtActivityVersion::getActivityNo, activityNo)
                .eq(PmtActivityVersion::getVersionNo, versionNo));
        if (version == null || !Objects.equals(SCHEMA_VERSION, version.getSchemaVersion())
                || !json.readTree(snapshot).equals(json.readTree(version.getRuleSnapshot()))) {
            return false;
        }
        Set<String> stored = new HashSet<>();
        for (PmtActivityScope s : scopes.selectList(Wrappers.<PmtActivityScope>lambdaQuery()
                .eq(PmtActivityScope::getTenantNo, tenant).eq(PmtActivityScope::getOwnerType, "ACTIVITY")
                .eq(PmtActivityScope::getOwnerNo, activityNo).eq(PmtActivityScope::getVersionNo, versionNo))) {
            stored.add(key(s));
        }
        Set<String> wanted = new HashSet<>();
        rows.forEach(r -> wanted.add(key(r)));
        return stored.equals(wanted);
    }

    private String key(PmtActivityScope s) {
        String rule = s.getRuleSnapshot() == null ? "" : json.readTree(s.getRuleSnapshot()).toString();
        return s.getScopeDimension() + '|' + s.getScopeKind() + '|' + s.getRefNo() + '|' + s.getSortNo() + '|' + rule;
    }

    private static PmtActivityScope scope(String dimension, String kind, String ref, String rule, int sort) {
        var row = new PmtActivityScope();
        row.setScopeDimension(dimension);
        row.setScopeKind(kind);
        row.setRefNo(ref);
        row.setRuleSnapshot(rule);
        row.setIncluded(1);
        row.setSortNo(sort);
        return row;
    }

    // ---- 读 ----

    /** 这些活动当前版本的适用商品范围 */
    public List<PmtActivityGoods> goods(Collection<String> activityNos) {
        if (activityNos.isEmpty()) return List.of();
        return rows(TARGET, activityNos, null, null, null).stream().map(MerchantActivityScopes::goods).toList();
    }

    /** 按引用反查：哪些商家活动的当前版本圈了这些商品（或类目）。{@code entityNo}、{@code kind} 为 null 不过滤 */
    public List<PmtActivityGoods> goodsReferencing(String entityNo, String kind, Collection<String> refs) {
        if (refs.isEmpty()) return List.of();
        return rows(TARGET, null, kind, refs, entityNo).stream().map(MerchantActivityScopes::goods).toList();
    }

    /** 这些活动当前版本的适用人群；一行都没有 = 所有人 */
    public List<PmtActivityAudience> audience(Collection<String> activityNos) {
        if (activityNos.isEmpty()) return List.of();
        return rows(AUDIENCE, activityNos, null, null, null).stream().map(this::audience).toList();
    }

    /** 按人群值反查当前版本用到它的商家活动 */
    public List<PmtActivityAudience> audienceReferencing(String entityNo, String type, String value) {
        return rows(AUDIENCE, null, type, List.of(value), entityNo).stream().map(this::audience).toList();
    }

    /** 当前版本的组合规则，按 seq 排好；没有版本或没有组合规则为空 */
    public List<PmtActivityRule> rules(String activityNo) {
        String snapshot = DataScopeContext.executeWithoutScope(() -> versions.currentMerchantRules(activityNo));
        if (snapshot == null) return List.of();
        List<PmtActivityRule> out = new ArrayList<>();
        for (JsonNode node : json.readTree(snapshot)) {
            var row = new PmtActivityRule();
            row.setActivityNo(activityNo);
            row.setKind(text(node, "kind"));
            row.setSeq(node.path("seq").isNull() || node.path("seq").isMissingNode() ? null : node.path("seq").asInt());
            row.setRuleType(text(node, "ruleType"));
            row.setParams(text(node, "params"));
            out.add(row);
        }
        out.sort(java.util.Comparator.comparing(PmtActivityRule::getSeq,
                java.util.Comparator.nullsLast(Integer::compareTo)));
        return out;
    }

    private List<MerchantScopeRow> rows(String dimension, Collection<String> activityNos, String kind,
                                        Collection<String> refs, String entityNo) {
        return DataScopeContext.executeWithoutScope(
                () -> scopes.currentMerchantScopes(dimension, activityNos, kind, refs, entityNo));
    }

    private static PmtActivityGoods goods(MerchantScopeRow r) {
        var g = new PmtActivityGoods();
        g.setId(r.getId());
        g.setTenantNo(r.getTenantNo());
        g.setActivityNo(r.getOwnerNo());
        g.setEntityNo(r.getEntityNo());
        g.setScopeType(r.getScopeKind());
        g.setRefNo(r.getRefNo());
        return g;
    }

    private PmtActivityAudience audience(MerchantScopeRow r) {
        var a = new PmtActivityAudience();
        a.setId(r.getId());
        a.setTenantNo(r.getTenantNo());
        a.setActivityNo(r.getOwnerNo());
        a.setEntityNo(r.getEntityNo());
        a.setAudienceType(r.getScopeKind());
        a.setAudienceValue(r.getRefNo());
        a.setRuleSnapshot(decode(r.getRuleSnapshot()));
        return a;
    }

    /**
     * 人群快照写进 JSON 列：P3-a 之后是「人群号@版本号」这样的引用（不是合法 JSON，编码成 JSON 字符串），
     * 迁移前内嵌的条件 JSON 原样存。{@link #decode} 还原成调用方原来看到的那个字符串。
     */
    String encode(String snapshot) {
        if (snapshot == null) return null;
        String t = snapshot.trim();
        return t.startsWith("{") || t.startsWith("[") ? snapshot : json.writeValueAsString(snapshot);
    }

    String decode(String stored) {
        if (stored == null) return null;
        JsonNode node = json.readTree(stored);
        return node.isString() ? node.asString() : stored;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isNull() || v.isMissingNode() ? null : v.asString();
    }

    private static String tenantOf(PmtActivity head) {
        return head.getTenantNo() == null || head.getTenantNo().isBlank() ? "MAIN" : head.getTenantNo();
    }

    private static void audit(BaseEntity row, String tenant, String actor) {
        String by = actor == null || actor.isBlank() ? "system" : actor;
        row.setTenantNo(tenant);
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedAt(now());
        row.setUpdatedAt(now());
        row.setCreatedBy(by);
        row.setUpdatedBy(by);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static void changed(int rows) {
        if (rows != 1) throw BizException.of(ErrorCode.CONFLICT);
    }
}
