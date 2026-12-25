package ai.neargo.shop.trade.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.store.entity.OrdPricingDefinition;
import ai.neargo.shop.store.mapper.QuoteMappers.PricingDefinitionMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 计价定义表 {@code ord_pricing_definition} 里行业模板、门店配置与费用规则的唯一读写处。
 *
 * <p>一版一行：草稿也是一行，没有改动就没有草稿行；发布是旧版停用、草稿转生效。
 * 费用规则没有草稿：存一次就是新的一版，停用也是一版，现在是什么状态看版本号最大的那一行。
 * 内容列是 JSON，库会重排键，所以读出来一律整理成固定写法；发布时的摘要与内容存在一起，读的人拿它核对。
 */
@Component
public class PricingDefinitions {
    private static final String TEMPLATE = "TEMPLATE";
    private static final String STORE_CONFIG = "STORE_CONFIG";
    private static final String FEE_RULE = "FEE_RULE";
    private static final String DRAFT = "DRAFT";
    private static final String ACTIVE = "ACTIVE";
    private static final String DISABLED = "DISABLED";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PricingDefinitionMapper rows;

    public PricingDefinitions(PricingDefinitionMapper rows) {
        this.rows = rows;
    }

    /** 一份定义归谁：模板归平台，主体与门店为空串；门店配置、费用规则归一家店 */
    public record Owner(String tenantNo, String entityNo, String storeNo, String kind) {
        public static Owner platform(String tenantNo) {
            return new Owner(tenantNo, "", "", TEMPLATE);
        }

        public static Owner store(String tenantNo, String entityNo, String storeNo) {
            return new Owner(tenantNo, entityNo, storeNo, STORE_CONFIG);
        }

        public static Owner feeRules(String tenantNo, String entityNo, String storeNo) {
            return new Owner(tenantNo, entityNo, storeNo, FEE_RULE);
        }
    }

    /** 模板已发布的一版 */
    public record TemplateRevision(String templateNo, String revisionNo, long revision, String industryCode,
            Integer schemaVersion, String definition, String definitionHash, String engineSpecVersion,
            String ruleCatalogVersion, Long previousVersionNo) { }

    /** 门店配置已发布的一版；{@code template} 是它所基于的那一版模板 */
    public record StoreRevision(String configNo, String revisionNo, long revision, String industryCode,
            Integer schemaVersion, String override, String effective, String effectiveHash, String engineSpecVersion,
            String ruleCatalogVersion, Long previousVersionNo, Long rollbackFromVersionNo,
            TemplateRevision template) { }

    /** 正在编辑的状态：有草稿行取草稿，没有就是生效的那一版 */
    public record Head(OrdPricingDefinition active, OrdPricingDefinition draft) {
        public OrdPricingDefinition working() {
            return draft == null ? active : draft;
        }

        public String activeRevisionNo() {
            return active == null ? null : active.getRevisionNo();
        }
    }

    /** 种子出处，写在模板第 1 版的内容里；快照按字符串存，原样读回 */
    public record Seed(String version, String hash, String snapshot) { }

    /** 要写进一版里的内容；{@code template} 只有门店配置才有 */
    public record Draft(String content, Integer schemaVersion, TemplateRevision template) { }

    /** 发布信息：生效结果与它的摘要；{@code rollbackFromVersionNo} 是回滚自哪一版 */
    public record Publication(String effective, String hash, Integer schemaVersion, String engineSpecVersion,
            String ruleCatalogVersion, String reason, Long rollbackFromVersionNo) { }

    /** 费用规则要存的一版 */
    public record FeeVersion(String definition, String currency, boolean active, String reason) { }

    // ---- 读 ----

    public Head head(Owner owner, String no, boolean lock) {
        var found = rows.selectList(of(owner, no).in(OrdPricingDefinition::getStatus, DRAFT, ACTIVE)
                .orderByAsc(OrdPricingDefinition::getVersionNo).last(lock, "FOR UPDATE"));
        if (found.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        return new Head(found.stream().filter(row -> ACTIVE.equals(row.getStatus())).findFirst().orElse(null),
                found.stream().filter(row -> DRAFT.equals(row.getStatus())).findFirst().orElse(null));
    }

    /** 草稿行或生效行里可以编辑的那部分：模板是规则，门店配置是覆盖项 */
    public String editable(OrdPricingDefinition row) {
        return part(row, STORE_CONFIG.equals(row.getDefinitionKind()) ? "override" : "definition");
    }

    /** 一条费用规则最新的一版，停用的也算；没有返回空 */
    public OrdPricingDefinition feeRule(Owner owner, String ruleNo, boolean lock) {
        return rows.selectOne(kind(owner).eq(OrdPricingDefinition::getTemplateCode, ruleNo)
                .orderByDesc(OrdPricingDefinition::getVersionNo).last("LIMIT 1" + (lock ? " FOR UPDATE" : "")));
    }

    /** 按版本编号取已发布的模板；草稿不算。没有返回空 */
    public TemplateRevision template(String tenantNo, String revisionNo) {
        return template(rows.selectOne(kind(Owner.platform(tenantNo))
                .eq(OrdPricingDefinition::getRevisionNo, revisionNo).ne(OrdPricingDefinition::getStatus, DRAFT)));
    }

    /** 平台给一个行业发布、正在用的模板；只问「是不是正好一份」，所以至多取两份 */
    public List<TemplateRevision> activeTemplates(String tenantNo, String industryCode) {
        return rows.selectList(kind(Owner.platform(tenantNo)).eq(OrdPricingDefinition::getIndustryCode, industryCode)
                .eq(OrdPricingDefinition::getStatus, ACTIVE).last("LIMIT 2"))
                .stream().map(PricingDefinitions::template).toList();
    }

    /** 这家店在这个行业建过配置没有，不管现在哪种状态 */
    public boolean hasStoreConfig(Owner owner, String industryCode) {
        return rows.exists(kind(owner).eq(OrdPricingDefinition::getIndustryCode, industryCode));
    }

    /** 门店配置这一行所基于的模板版本 */
    public TemplateRevision baseTemplate(OrdPricingDefinition row) {
        return template(version(Owner.platform(row.getTenantNo()), row.getBaseDefinitionNo(), row.getBaseVersionNo()));
    }

    /** 按版本编号取门店已发布的一版；草稿不算。没有返回空 */
    public StoreRevision store(Owner owner, String configNo, String revisionNo) {
        return store(rows.selectOne(of(owner, configNo)
                .eq(OrdPricingDefinition::getRevisionNo, revisionNo).ne(OrdPricingDefinition::getStatus, DRAFT)));
    }

    /** 一家店一个行业至多一版生效，有唯一键保证。没有返回空 */
    public StoreRevision activeStore(Owner owner, String industryCode) {
        return store(activeRow(owner, industryCode));
    }

    /** 只问启用的是哪一版，不取模板；没启用返回空 */
    public String activeRevisionNo(Owner owner, String industryCode) {
        var row = activeRow(owner, industryCode);
        return row == null ? null : row.getRevisionNo();
    }

    /** 同一份定义里，第几版对应的编号 */
    public String revisionNo(Owner owner, String no, Long versionNo) {
        return versionNo == null ? null : version(owner, no, versionNo).getRevisionNo();
    }

    /** 按配置编号取生效的那一版。没有返回空 */
    public StoreRevision activeStoreByNo(Owner owner, String configNo) {
        return store(rows.selectOne(of(owner, configNo).eq(OrdPricingDefinition::getStatus, ACTIVE)));
    }

    /** 存报价时锁住所用的那一版：它已经不是生效版就返回空 */
    public StoreRevision lockActiveStore(Owner owner, String revisionNo) {
        return store(rows.selectOne(kind(owner).eq(OrdPricingDefinition::getRevisionNo, revisionNo)
                .eq(OrdPricingDefinition::getStatus, ACTIVE).last("FOR UPDATE")));
    }

    /** 某个种子版本导进来的模板，看的是第 1 版：以后改了草稿、发了新版都不影响 */
    public List<OrdPricingDefinition> seeded(String tenantNo, String seedVersion) {
        return rows.selectList(kind(Owner.platform(tenantNo)).eq(OrdPricingDefinition::getSeedVersion, seedVersion)
                .eq(OrdPricingDefinition::getVersionNo, 1L));
    }

    public Seed seed(OrdPricingDefinition row) {
        var seed = JSON.readTree(row.getContent()).path("seed");
        return new Seed(row.getSeedVersion(), seed.path("hash").asString(null), seed.path("snapshot").asString(null));
    }

    // ---- 写 ----

    /** 新建模板：第 1 版草稿。编码重复由唯一键拦 */
    public String createTemplate(String tenantNo, String actor, String industryCode, String templateCode, String name,
            Draft draft, Seed seed) {
        var row = first(Owner.platform(tenantNo), actor, industryCode, "PT");
        row.setStatus(DRAFT);
        row.setTemplateCode(templateCode);
        row.setName(name);
        fill(row, draft);
        if (seed != null) {
            row.setSeedVersion(seed.version());
            var content = (ObjectNode) JSON.readTree(row.getContent());
            content.putObject("seed").put("hash", seed.hash()).put("snapshot", seed.snapshot());
            row.setContent(content.toString());
        }
        rows.insert(row);
        return row.getTemplateNo();
    }

    /** 新建门店配置，第 1 版直接生效。同店同行业已有配置由唯一键拦 */
    public StoreRevision createStore(Owner owner, String actor, Draft draft, Publication publication) {
        var row = first(owner, actor, draft.template().industryCode(), "PC");
        row.setTemplateCode("");
        fill(row, draft);
        activate(row, actor, publication, null);
        rows.insert(row);
        return store(owner, row.getTemplateNo(), row.getRevisionNo());
    }

    /** 存草稿。{@code head} 必须是同一事务里锁着读出来的 */
    public void saveDraft(Head head, String actor, Draft draft) {
        var row = head.draft() == null ? next(head.active(), actor) : head.draft();
        fill(row, draft);
        write(row, head.draft() == null, actor);
    }

    /** 发布：先停旧版，再让草稿生效（没有草稿就接着生效版另起一版）。返回新一版的编号 */
    public String publish(Head head, String actor, Draft draft, Publication publication) {
        var row = head.draft() == null ? next(head.active(), actor) : head.draft();
        fill(row, draft);
        if (head.active() != null) {
            head.active().setStatus(DISABLED);
            write(head.active(), false, actor);
        }
        activate(row, actor, publication, head.active());
        write(row, head.draft() == null, actor);
        return row.getRevisionNo();
    }

    /** 费用规则存新一版，旧的生效版先停掉。{@code old} 是同一事务里锁着读出来的最新一版；空 = 新建，规则号重复由唯一键拦 */
    public OrdPricingDefinition saveFeeRule(Owner owner, OrdPricingDefinition old, String actor, String ruleNo,
            FeeVersion version) {
        var row = old == null ? first(owner, actor, "", "PF") : next(old, actor);
        row.setTemplateCode(ruleNo);
        row.setStatus(version.active() ? ACTIVE : DISABLED);
        var content = JSON.createObjectNode();
        content.set("definition", JSON.readTree(version.definition()));
        row.setContent(content.toString());
        row.setCurrency(version.currency());
        row.setPreviousVersionNo(old == null ? null : old.getVersionNo());
        row.setPublishedAt(LocalDateTime.now());
        row.setPublishedBy(actor);
        row.setPublishReason(version.reason());
        if (old != null && ACTIVE.equals(old.getStatus())) {
            old.setStatus(DISABLED);
            write(old, false, actor);
        }
        write(row, true, actor);
        return row;
    }

    private void write(OrdPricingDefinition row, boolean insert, String actor) {
        row.setUpdatedAt(LocalDateTime.now());
        row.setUpdatedBy(actor);
        // 乐观锁由框架插件加一并核对
        if ((insert ? rows.insert(row) : rows.updateById(row)) != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    private static void activate(OrdPricingDefinition row, String actor, Publication publication,
            OrdPricingDefinition old) {
        row.setStatus(ACTIVE);
        var content = (ObjectNode) JSON.readTree(row.getContent());
        content.set(TEMPLATE.equals(row.getDefinitionKind()) ? "definition" : "effective",
                JSON.readTree(publication.effective()));
        content.put("hash", publication.hash());
        row.setContent(content.toString());
        row.setSchemaVersion(publication.schemaVersion());
        row.setEngineSpecVersion(publication.engineSpecVersion());
        row.setRuleCatalogVersion(publication.ruleCatalogVersion());
        row.setPreviousVersionNo(old == null ? null : old.getVersionNo());
        row.setRollbackFromVersionNo(publication.rollbackFromVersionNo());
        row.setPublishedAt(LocalDateTime.now());
        row.setPublishedBy(actor);
        row.setPublishReason(publication.reason());
    }

    /** 只换可编辑的部分，种子出处留着 */
    private static void fill(OrdPricingDefinition row, Draft draft) {
        boolean template = TEMPLATE.equals(row.getDefinitionKind());
        var content = row.getContent() == null ? JSON.createObjectNode()
                : (ObjectNode) JSON.readTree(row.getContent());
        content.set(template ? "definition" : "override", JSON.readTree(draft.content()));
        row.setContent(content.toString());
        row.setSchemaVersion(draft.schemaVersion());
        if (!template) {
            row.setBaseDefinitionNo(draft.template().templateNo());
            row.setBaseVersionNo(draft.template().revision());
        }
    }

    private static OrdPricingDefinition first(Owner owner, String actor, String industryCode, String prefix) {
        var row = new OrdPricingDefinition();
        row.setTemplateNo(BizKey.next(prefix));
        row.setVersionNo(1L);
        row.setDefinitionKind(owner.kind());
        row.setScopeType(TEMPLATE.equals(owner.kind()) ? "INDUSTRY" : "STORE");
        row.setIndustryCode(industryCode);
        row.setEntityNo(owner.entityNo());
        row.setStoreNo(owner.storeNo());
        audit(row, owner.tenantNo(), actor);
        row.setVersion(0L);
        return row;
    }

    /** 乐观锁从上一版接着数：很早以前打开的页面拿着旧号，不会刚好对上 */
    private static OrdPricingDefinition next(OrdPricingDefinition active, String actor) {
        var row = new OrdPricingDefinition();
        row.setTemplateNo(active.getTemplateNo());
        row.setVersionNo(Math.addExact(active.getVersionNo(), 1));
        row.setStatus(DRAFT);
        row.setDefinitionKind(active.getDefinitionKind());
        row.setScopeType(active.getScopeType());
        row.setIndustryCode(active.getIndustryCode());
        row.setEntityNo(active.getEntityNo());
        row.setStoreNo(active.getStoreNo());
        row.setTemplateCode(active.getTemplateCode());
        row.setName(active.getName());
        audit(row, active.getTenantNo(), actor);
        row.setVersion(Math.addExact(active.getVersion(), 1));
        return row;
    }

    private static void audit(OrdPricingDefinition row, String tenantNo, String actor) {
        row.setRevisionNo(BizKey.next("PR"));
        row.setTenantNo(tenantNo);
        row.setCreatedAt(LocalDateTime.now());
        row.setCreatedBy(actor);
        row.setUpdatedAt(LocalDateTime.now());
        row.setUpdatedBy(actor);
        row.setDeleted(0);
    }

    // ---- 查询条件与转换 ----

    private static LambdaQueryWrapper<OrdPricingDefinition> kind(Owner owner) {
        return Wrappers.<OrdPricingDefinition>lambdaQuery().eq(OrdPricingDefinition::getTenantNo, owner.tenantNo())
                .eq(OrdPricingDefinition::getDefinitionKind, owner.kind())
                .eq(OrdPricingDefinition::getEntityNo, owner.entityNo())
                .eq(OrdPricingDefinition::getStoreNo, owner.storeNo()).eq(OrdPricingDefinition::getDeleted, 0);
    }

    private static LambdaQueryWrapper<OrdPricingDefinition> of(Owner owner, String no) {
        return kind(owner).eq(OrdPricingDefinition::getTemplateNo, no);
    }

    private OrdPricingDefinition activeRow(Owner owner, String industryCode) {
        return rows.selectOne(kind(owner).eq(OrdPricingDefinition::getIndustryCode, industryCode)
                .eq(OrdPricingDefinition::getStatus, ACTIVE));
    }

    private OrdPricingDefinition version(Owner owner, String no, Long versionNo) {
        return rows.selectOne(of(owner, no).eq(OrdPricingDefinition::getVersionNo, versionNo));
    }

    private static TemplateRevision template(OrdPricingDefinition row) {
        if (row == null) return null;
        return new TemplateRevision(row.getTemplateNo(), row.getRevisionNo(), row.getVersionNo(),
                row.getIndustryCode(), row.getSchemaVersion(), part(row, "definition"), hash(row),
                row.getEngineSpecVersion(), row.getRuleCatalogVersion(), row.getPreviousVersionNo());
    }

    private StoreRevision store(OrdPricingDefinition row) {
        if (row == null) return null;
        return new StoreRevision(row.getTemplateNo(), row.getRevisionNo(), row.getVersionNo(), row.getIndustryCode(),
                row.getSchemaVersion(), part(row, "override"), part(row, "effective"), hash(row),
                row.getEngineSpecVersion(), row.getRuleCatalogVersion(), row.getPreviousVersionNo(),
                row.getRollbackFromVersionNo(), baseTemplate(row));
    }

    private static String hash(OrdPricingDefinition row) {
        return JSON.readTree(row.getContent()).path("hash").asString(null);
    }

    private static String part(OrdPricingDefinition row, String name) {
        return PricingRuntimeConfigPolicy.canonical(JSON.readTree(row.getContent()).path(name));
    }
}
