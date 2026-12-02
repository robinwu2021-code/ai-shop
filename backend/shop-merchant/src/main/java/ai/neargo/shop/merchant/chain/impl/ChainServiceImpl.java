package ai.neargo.shop.merchant.chain.impl;

import static ai.neargo.shop.merchant.brand.ManagementModels.text;
import static ai.neargo.shop.merchant.brand.ManagementRepository.hash;
import static ai.neargo.shop.merchant.brand.ManagementRepository.num;
import static ai.neargo.shop.merchant.brand.ManagementRepository.str;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainChangeCheck;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainChangeSubmit;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainCreate;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainEdit;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainStatusChange;
import ai.neargo.shop.merchant.brand.ManagementModels.DesignationCreate;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchant.brand.ManagementTokenCodec;
import ai.neargo.shop.merchant.brand.impl.ChainAdmissionPolicy;
import ai.neargo.shop.merchant.chain.ChainService;
import ai.neargo.shop.numbering.DocumentSource;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.org.StoreChainPort;
import ai.neargo.shop.spi.storedvalue.BrandChangeImpactPort;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntSupplier;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * 连锁（n_base 四域 WP2）。
 *
 * <p>持久层沿用 {@link ManagementRepository}（平台库 JdbcTemplate）而不是 MyBatis-Plus：连锁的每条命令要与集团行锁、
 * 统一防重重放、统一审计、品牌 / 主体 / 成员行在同一个平台事务里，整套管理命令都建在这个仓储上；另起一套 Mapper
 * 会让一条命令跨两种访问方式（项目约定允许的「有理由的特殊情况」）。
 */
@Service("chainService")
public class ChainServiceImpl implements ChainService {

    static final Set<String> ACTIONS = Set.of("chain.manage", "chain.goods.release", "settlement.designate", "settlement.accept");
    private static final String CHANGE_TOKEN = "CHAIN_CHANGE";

    private final ManagementRepository db;
    private final ManagementScopeService scopes;
    private final ManagementTokenCodec tokens;
    private final BrandChangeImpactPort impacts;
    private final DocumentNumberCoordinator numbers;
    private final ChainAdmissionPolicy admission;

    public ChainServiceImpl(ManagementRepository db, ManagementScopeService scopes, ManagementTokenCodec tokens,
            BrandChangeImpactPort impacts, @Qualifier("coreDocumentNumberCoordinator") DocumentNumberCoordinator numbers) {
        this.db = db;
        this.scopes = scopes;
        this.tokens = tokens;
        this.impacts = impacts;
        this.numbers = numbers;
        this.admission = new ChainAdmissionPolicy(db);
    }

    // ---------------------------------------------------------------- 连锁本身

    Map<String, Object> raw(Actor a, String chain) {
        text(chain, 64);
        var row = db.one("SELECT * FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0", a.tenantNo(), chain);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    /** 进得了集团、且有这个连锁的该项权限（集团所有人天然有） */
    private void require(Actor a, String m, String chain, String permission) {
        scopes.resolve(a, m);
        if (!scopes.can(a, m, "CHAIN", chain, permission)) throw BizException.of(ErrorCode.CHAIN_PERMISSION_DENIED);
    }

    public Map<String, Object> create(Actor a, ChainCreate c, String key) {
        var name = Normalizer.normalize(text(c.name(), 100), Normalizer.Form.NFC);
        String m = text(c.managementNo(), 64), brandNo = text(c.brandNo(), 64), entityNo = text(c.entityNo(), 64);
        text(key, 64);
        var digest = hash(db.encode(c));
        return db.write(() -> {
            scopes.lock(a, m);
            scopes.resolve(a, m);
            if (!scopes.can(a, m, "SPACE", m, "chain.manage")) throw BizException.of(ErrorCode.CHAIN_PERMISSION_DENIED);
            String command = db.commandId(a, m, "CHAIN_CREATE", key);
            var prior = db.replay(command, digest);
            if (prior != null) return prior;
            requireBrand(a, m, brandNo);
            requireEligible(a, m, entityNo);
            var row = db.base(a);
            String no = BizKey.next(BizKey.CHAIN);
            row.put("chain_no", no);
            row.put("management_no", m);
            row.put("brand_no", brandNo);
            row.put("entity_no", entityNo);
            row.put("name", name);
            row.put("name_key", name);
            row.put("status", "ACTIVE");
            row.put("stored_value_status", "NONE");
            row.put("scope_revision", 0);
            db.insert("mch_chain", row);
            // 第一版结算指定：建连锁的人选了这个主体，就是被指定主体当场确认（05 §3「建连锁」）
            var at = Timestamp.from(Instant.now());
            var designation = db.base(a);
            designation.put("designation_no", BizKey.next(BizKey.SETTLEMENT_DESIGNATION));
            designation.put("subject_type", "CHAIN");
            designation.put("subject_no", no);
            designation.put("entity_no", entityNo);
            designation.put("version_index", 1);
            designation.put("status", "ACTIVE");
            designation.put("acceptance", db.encode(Map.of("acceptedBy", a.actorKey(), "acceptedAt", at.toInstant().toString(), "source", "CHAIN_CREATE")));
            designation.put("effective_at", at);
            db.insert("mch_settlement_designation", designation);
            scopes.seedChainCreator(a, m, no);
            var result = db.view(row);
            db.emit(a, command, no, "CHAIN_CREATE", digest, result);
            return result;
        });
    }

    public Map<String, Object> detail(Actor a, String chainNo) {
        var row = raw(a, chainNo);
        String m = str(row, "management_no");
        require(a, m, chainNo, "chain.manage");
        var result = db.view(row);
        var brand = db.one("SELECT name,logo FROM mch_brand WHERE tenant_no=? AND brand_no=? AND deleted=0", a.tenantNo(), str(row, "brand_no"));
        var entity = db.one("SELECT name FROM mch_entity WHERE tenant_no=? AND entity_no=? AND deleted=0", a.tenantNo(), str(row, "entity_no"));
        result.put("brandName", str(brand, "name"));
        result.put("brandLogo", str(brand, "logo"));
        result.put("entityName", str(entity, "name"));
        result.put("storeCount", num(db.one("SELECT COUNT(*) AS total FROM mch_chain_store WHERE tenant_no=? AND chain_no=? AND status='ACTIVE' AND deleted=0", a.tenantNo(), chainNo), "total"));
        result.put("actions", ACTIONS.stream().sorted().filter(p -> scopes.can(a, m, "CHAIN", chainNo, p)).toList());
        return result;
    }

    public Map<String, Object> edit(Actor a, String chainNo, ChainEdit c, String key) {
        String name = c.name() == null ? null : Normalizer.normalize(text(c.name(), 100), Normalizer.Form.NFC);
        if (name == null && c.brandNo() == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return mutate(a, chainNo, "CHAIN_EDIT", "chain.manage", key, db.encode(c), c.expectedRevision(), row -> {
            String m = str(row, "management_no");
            String brand = c.brandNo() == null ? str(row, "brand_no") : c.brandNo();
            if (c.brandNo() != null) requireBrand(a, m, brand);
            String next = name == null ? str(row, "name") : name;
            return db.update("UPDATE mch_chain SET name=?,name_key=?,brand_no=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND chain_no=? AND version=?",
                    next, next, brand, Timestamp.from(Instant.now()), a.actorKey(), a.tenantNo(), chainNo, c.expectedRevision());
        });
    }

    public Map<String, Object> status(Actor a, String chainNo, ChainStatusChange c, String key) {
        if (c.status() == null || !Set.of("ACTIVE", "INACTIVE").contains(c.status())) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (c.reason() != null) text(c.reason(), 255);
        long revision = c.expectedRevision() == null ? num(raw(a, chainNo), "version") : c.expectedRevision();
        return mutate(a, chainNo, "CHAIN_STATUS", "chain.manage", key, db.encode(c), revision, row -> {
            if ("INACTIVE".equals(c.status())) {
                // 储值开通了的连锁、或还有成员门店的连锁不能停
                if (!"NONE".equals(str(row, "stored_value_status"))) throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
                if (db.one("SELECT binding_no FROM mch_chain_store WHERE tenant_no=? AND chain_no=? AND status IN ('ACTIVE','PREPARING') AND deleted=0 LIMIT 1", a.tenantNo(), chainNo) != null)
                    throw BizException.of(ErrorCode.CONFLICT);
            }
            return db.update("UPDATE mch_chain SET status=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND chain_no=? AND version=?",
                    c.status(), Timestamp.from(Instant.now()), a.actorKey(), a.tenantNo(), chainNo, revision);
        });
    }

    private Map<String, Object> mutate(Actor a, String chainNo, String action, String permission, String key, String body, long revision,
            java.util.function.Function<Map<String, Object>, Integer> update) {
        text(key, 64);
        String m = str(raw(a, chainNo), "management_no");
        return db.write(() -> {
            scopes.lock(a, m);
            require(a, m, chainNo, permission);
            var id = db.commandId(a, chainNo, action, key);
            var digest = hash(body);
            var replay = db.replay(id, digest);
            if (replay != null) return replay;
            var row = db.one("SELECT * FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), chainNo);
            if (row == null || !m.equals(str(row, "management_no"))) throw BizException.of(ErrorCode.CONFLICT);
            if (num(row, "version") != revision || update.apply(row) != 1) throw BizException.of(ErrorCode.CONFLICT);
            var result = db.view(raw(a, chainNo));
            db.emit(a, id, chainNo, action, digest, result);
            return result;
        });
    }

    public List<Map<String, Object>> stores(Actor a, String chainNo) {
        var chain = raw(a, chainNo);
        String m = str(chain, "management_no");
        require(a, m, chainNo, "chain.manage");
        var result = new ArrayList<Map<String, Object>>();
        for (var row : db.rows("SELECT s.store_no,s.name,s.status,s.entity_no,e.name AS entity_name,e.management_no AS entity_management_no"
                + " FROM mch_chain_store b JOIN mch_store s ON s.tenant_no=b.tenant_no AND s.store_no=b.store_no AND s.deleted=0"
                + " LEFT JOIN mch_entity e ON e.tenant_no=s.tenant_no AND e.entity_no=s.entity_no AND e.deleted=0"
                + " WHERE b.tenant_no=? AND b.chain_no=? AND b.status='ACTIVE' AND b.deleted=0 ORDER BY s.store_no LIMIT 1000", a.tenantNo(), chainNo)) {
            var fact = new StoreChainPort.Chain(chainNo, str(chain, "brand_no"), m, str(chain, "entity_no"), str(row, "entity_no"),
                    str(row, "entity_management_no"), num(chain, "scope_revision"));
            var item = new LinkedHashMap<String, Object>();
            item.put("storeNo", str(row, "store_no"));
            item.put("name", str(row, "name"));
            item.put("status", str(row, "status"));
            item.put("entityNo", str(row, "entity_no"));
            item.put("entityName", str(row, "entity_name"));
            item.put("ownership", fact.ownership().name());
            item.put("clearingRequired", fact.clearingRequired());
            result.add(item);
        }
        return result;
    }

    // ---------------------------------------------------------------- 连锁主体与结算指定

    /**
     * 能做连锁主体的主体：同集团（{@code mch_entity.management_no}）、ACTIVE、进件就绪（不在过户中，与原品牌签约主体候选同一口径）。
     * 还没回填集团的主体，按原候选口径认操作人自己是老板、或被授了主体出资授权的。
     */
    private boolean eligible(Actor a, String m, String entityNo) {
        var entity = db.one("SELECT entity_no,management_no FROM mch_entity WHERE tenant_no=? AND entity_no=? AND status='ACTIVE' AND ownership_change_no IS NULL AND deleted=0",
                a.tenantNo(), entityNo);
        if (entity == null) return false;
        String group = str(entity, "management_no");
        if (group != null) return group.equals(m);
        return legacyCandidates(a, m).contains(entityNo);
    }

    private void requireEligible(Actor a, String m, String entityNo) {
        if (!eligible(a, m, entityNo)) throw BizException.of(ErrorCode.CHAIN_ENTITY_NOT_ELIGIBLE);
    }

    private Set<String> legacyCandidates(Actor a, String m) {
        var candidates = new TreeSet<String>();
        scopes.ownerAccounts(a).forEach(r -> candidates.add(str(r, "entity_no")));
        for (var g : db.rows("SELECT * FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND management_no=? AND actor_no=? AND resource_type='ENTITY' AND permission_code='promotion.sponsor.authorize' AND deleted=0",
                a.tenantNo(), m, a.actorKey()))
            if (scopes.valid(a, g, new HashSet<>())) candidates.add(str(g, "resource_no"));
        return candidates;
    }

    /** 品牌须同集团且在用 */
    private void requireBrand(Actor a, String m, String brandNo) {
        var brand = db.one("SELECT management_no,status FROM mch_brand WHERE tenant_no=? AND brand_no=? AND deleted=0", a.tenantNo(), brandNo);
        if (brand == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!m.equals(str(brand, "management_no"))) throw BizException.of(ErrorCode.CHAIN_ENTITY_NOT_ELIGIBLE);
        if ("INACTIVE".equals(str(brand, "status"))) throw BizException.of(ErrorCode.CONFLICT);
    }

    public List<Map<String, Object>> entityCandidates(Actor a, String chainNo) {
        String m = str(raw(a, chainNo), "management_no");
        require(a, m, chainNo, "settlement.designate");
        var ids = new TreeSet<String>(legacyCandidates(a, m));
        db.rows("SELECT entity_no FROM mch_entity WHERE tenant_no=? AND management_no=? AND deleted=0 LIMIT 1000", a.tenantNo(), m)
                .forEach(r -> ids.add(str(r, "entity_no")));
        var result = new ArrayList<Map<String, Object>>();
        for (String id : ids) {
            if (!eligible(a, m, id)) continue;
            var row = db.one("SELECT name FROM mch_entity WHERE tenant_no=? AND entity_no=? AND deleted=0", a.tenantNo(), id);
            result.add(Map.of("entityNo", id, "name", Objects.toString(str(row, "name"), "")));
        }
        return List.copyOf(result);
    }

    public List<Map<String, Object>> designations(Actor a, String chainNo) {
        String m = str(raw(a, chainNo), "management_no");
        require(a, m, chainNo, "settlement.designate");
        return db.rows("SELECT * FROM mch_settlement_designation WHERE tenant_no=? AND subject_type='CHAIN' AND subject_no=? AND deleted=0 ORDER BY version_index DESC",
                a.tenantNo(), chainNo).stream().map(db::view).toList();
    }

    public Map<String, Object> designate(Actor a, String chainNo, DesignationCreate c, String key) {
        String entityNo = text(c.entityNo(), 64);
        if (c.reason() != null) text(c.reason(), 255);
        text(key, 64);
        String m = str(raw(a, chainNo), "management_no");
        var digest = hash(db.encode(c));
        return db.write(() -> {
            scopes.lock(a, m);
            require(a, m, chainNo, "settlement.designate");
            String command = db.commandId(a, chainNo, "CHAIN_DESIGNATE", key);
            var prior = db.replay(command, digest);
            if (prior != null) return prior;
            var chain = db.one("SELECT * FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), chainNo);
            if (entityNo.equals(str(chain, "entity_no"))) throw BizException.of(ErrorCode.CONFLICT);
            requireEligible(a, m, entityNo);
            // 同一连锁同时只留一份待确认的草稿
            if (db.one("SELECT designation_no FROM mch_settlement_designation WHERE tenant_no=? AND subject_type='CHAIN' AND subject_no=? AND status='DRAFT' AND deleted=0 LIMIT 1", a.tenantNo(), chainNo) != null)
                throw BizException.of(ErrorCode.CONFLICT);
            long next = num(db.one("SELECT COALESCE(MAX(version_index),0) AS max_index FROM mch_settlement_designation WHERE tenant_no=? AND subject_type='CHAIN' AND subject_no=?", a.tenantNo(), chainNo), "max_index") + 1;
            var row = db.base(a);
            row.put("designation_no", BizKey.next(BizKey.SETTLEMENT_DESIGNATION));
            row.put("subject_type", "CHAIN");
            row.put("subject_no", chainNo);
            row.put("entity_no", entityNo);
            row.put("version_index", next);
            row.put("status", "DRAFT");
            row.put("override_reason", c.reason());
            row.put("effective_at", c.effectiveAt() == null ? null : Timestamp.from(c.effectiveAt()));
            db.insert("mch_settlement_designation", row);
            var result = db.view(row);
            db.emit(a, command, chainNo, "CHAIN_DESIGNATE", digest, result);
            return result;
        });
    }

    public Map<String, Object> accept(Actor a, String designationNo, String key) {
        text(designationNo, 64);
        text(key, 64);
        var draft = db.one("SELECT * FROM mch_settlement_designation WHERE tenant_no=? AND designation_no=? AND subject_type='CHAIN' AND deleted=0", a.tenantNo(), designationNo);
        if (draft == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String chainNo = str(draft, "subject_no"), entityNo = str(draft, "entity_no");
        String m = str(raw(a, chainNo), "management_no");
        var digest = hash(designationNo);
        return db.write(() -> {
            scopes.lock(a, m);
            // 被指定主体确认：该主体的老板（不必是集团成员），或持有这个连锁 settlement.accept 的人
            boolean owner = scopes.ownerAccounts(a).stream().anyMatch(r -> entityNo.equals(str(r, "entity_no")));
            if (!owner) require(a, m, chainNo, "settlement.accept");
            String command = db.commandId(a, designationNo, "CHAIN_DESIGNATION_ACCEPT", key);
            var prior = db.replay(command, digest);
            if (prior != null) return prior;
            db.one("SELECT chain_no FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), chainNo);
            var row = db.one("SELECT * FROM mch_settlement_designation WHERE tenant_no=? AND designation_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), designationNo);
            if (!"DRAFT".equals(str(row, "status"))) throw BizException.of(ErrorCode.CONFLICT);
            requireEligible(a, m, entityNo);
            var at = Timestamp.from(Instant.now());
            db.update("UPDATE mch_settlement_designation SET status='SUPERSEDED',version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND subject_type='CHAIN' AND subject_no=? AND status='ACTIVE'",
                    at, a.actorKey(), a.tenantNo(), chainNo);
            var acceptance = db.encode(Map.of("acceptedBy", a.actorKey(), "acceptedAt", at.toInstant().toString(), "source", owner ? "ENTITY_OWNER" : "CHAIN_GRANT"));
            if (db.update("UPDATE mch_settlement_designation SET status='ACTIVE',acceptance=?,effective_at=COALESCE(effective_at,?),version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND designation_no=? AND status='DRAFT'",
                    acceptance, at, at, a.actorKey(), a.tenantNo(), designationNo) != 1) throw BizException.of(ErrorCode.CONFLICT);
            db.update("UPDATE mch_chain SET entity_no=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND chain_no=?",
                    entityNo, at, a.actorKey(), a.tenantNo(), chainNo);
            var result = db.view(db.one("SELECT * FROM mch_settlement_designation WHERE tenant_no=? AND designation_no=?", a.tenantNo(), designationNo));
            db.emit(a, command, chainNo, "CHAIN_DESIGNATION_ACCEPT", digest, result);
            return result;
        });
    }

    // ---------------------------------------------------------------- 门店入 / 退 / 换连锁

    private record Target(String action, String to) {}

    private Target target(ChainChangeCheck c) {
        String action = c.action() == null ? "" : c.action();
        return switch (action) {
            case "JOIN", "SWITCH" -> new Target(action, text(c.chainNo(), 64));
            case "LEAVE" -> {
                if (c.chainNo() != null) throw BizException.of(ErrorCode.BAD_REQUEST);
                yield new Target(action, null);
            }
            default -> throw BizException.of(ErrorCode.BAD_REQUEST);
        };
    }

    private Map<String, Object> binding(Actor a, String store) {
        return db.one("SELECT * FROM mch_chain_store WHERE tenant_no=? AND store_no=? AND status='ACTIVE' AND deleted=0", a.tenantNo(), store);
    }

    private Map<String, Object> facts(Actor a, String store, ChainChangeCheck c) {
        text(store, 64);
        var t = target(c);
        var st = db.one("SELECT * FROM mch_store WHERE tenant_no=? AND store_no=? AND deleted=0", a.tenantNo(), store);
        if (st == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var old = binding(a, store);
        String from = str(old, "chain_no"), to = t.to();
        if ("JOIN".equals(t.action()) && from != null) throw BizException.of(ErrorCode.CONFLICT);
        if (!"JOIN".equals(t.action()) && from == null) throw BizException.of(ErrorCode.CHAIN_NOT_FOUND_FOR_STORE);
        if (Objects.equals(from, to)) throw BizException.of(ErrorCode.BAD_REQUEST);
        String m = null;
        Long fromRevision = null, toRevision = null;
        for (String no : new String[] {from, to}) {
            if (no == null) continue;
            var chain = raw(a, no);
            String group = str(chain, "management_no");
            if (m != null && !m.equals(group)) throw BizException.of(ErrorCode.FORBIDDEN);
            m = group;
            if (!"NONE".equals(str(chain, "stored_value_status"))) throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
            require(a, m, no, "chain.manage");
            if (no.equals(to) && !"ACTIVE".equals(str(chain, "status"))) throw BizException.of(ErrorCode.CONFLICT);
            if (no.equals(from)) fromRevision = num(chain, "scope_revision");
            else toRevision = num(chain, "scope_revision");
        }
        scopes.require(a, m, "STORE", store, "store.read");
        scopes.require(a, m, "STORE", store, "store.brand.change");
        if (!"ACTIVE".equals(str(st, "status"))) throw BizException.of(ErrorCode.CONFLICT);
        var result = new LinkedHashMap<String, Object>();
        result.put("tenantNo", a.tenantNo());
        result.put("actorKey", a.actorKey());
        result.put("managementNo", m);
        result.put("storeNo", store);
        result.put("entityNo", str(st, "entity_no"));
        result.put("action", t.action());
        result.put("fromChainNo", from);
        result.put("toChainNo", to);
        result.put("storeVersion", num(st, "version"));
        result.put("bindingRevision", num(old, "scope_revision"));
        result.put("fromRevision", fromRevision);
        result.put("toRevision", toRevision);
        return result;
    }

    public Map<String, Object> check(Actor a, String store, ChainChangeCheck c) {
        var result = facts(a, store, c);
        var impact = impacts.inspect(a.tenantNo(), (String) result.get("entityNo"), store);
        var admitted = result.get("toChainNo") == null ? null : admission.admit(a.tenantNo(), store);
        var blockers = blockers(impact, admitted);
        result.put("allowed", blockers.isEmpty());
        result.put("blockers", blockers);
        result.put("checkedAt", Instant.now().toString());
        result.put("impact", impact);
        result.put("clearing", clearing(a, store, (String) result.get("entityNo"), (String) result.get("fromChainNo"), (String) result.get("toChainNo")));
        result.put("admission", admissionView(admitted));
        result.put("nextAction", blockers.contains(ChainAdmissionPolicy.BLOCKER) ? "BUY" : null);
        result.put("checkToken", tokens.encode(CHANGE_TOKEN, result, 60));
        return result;
    }

    /** 清分变化：门店主体与前后连锁主体是否相同 */
    private Map<String, Object> clearing(Actor a, String store, String storeEntity, String from, String to) {
        var view = new LinkedHashMap<String, Object>();
        view.put("before", from == null ? null : !Objects.equals(storeEntity, str(raw(a, from), "entity_no")));
        view.put("after", to == null ? null : !Objects.equals(storeEntity, str(raw(a, to), "entity_no")));
        return view;
    }

    public Map<String, Object> submit(Actor a, String store, ChainChangeSubmit c, String key) {
        text(key, 64);
        var request = new ChainChangeCheck(c.action(), c.chainNo());
        String commandId = db.commandId(a, store, "CHAIN_CHANGE", key);
        String digest = hash(db.encode(c));
        // 已生效的原命令先重放：成员已变，按当前事实重算会对不上
        var original = db.replay(commandId, digest);
        if (original != null) return original;
        var facts = facts(a, store, request);
        String m = (String) facts.get("managementNo");
        var signed = tokens.decode(CHANGE_TOKEN, c.checkToken());
        verifyFacts(signed, facts);
        if (c.expectedStoreRevision() != ((Number) facts.get("storeVersion")).longValue()
                || c.expectedScopeRevision() != ((Number) facts.get("bindingRevision")).longValue()
                || !Objects.equals(c.expectedFromChainRevision(), asLong(facts.get("fromRevision")))
                || !Objects.equals(c.expectedToChainRevision(), asLong(facts.get("toRevision"))))
            throw BizException.of(ErrorCode.CONFLICT);
        if (c.reason() != null) text(c.reason(), 255);
        String to = (String) facts.get("toChainNo");
        var impact = impacts.inspect(a.tenantNo(), (String) facts.get("entityNo"), store);
        var admitted = to == null ? null : admission.admit(a.tenantNo(), store);
        var blockers = blockers(impact, admitted);
        if (!blockers.isEmpty()) {
            var rejected = outcome(store, facts, null, null, admitted);
            rejected.put("applied", false);
            rejected.put("blockers", blockers);
            return rejected;
        }
        return numbers.withReservation(Map.of(DocumentType.BRAND_CHANGE, 1), () -> db.write(() -> {
            scopes.lock(a, m);
            var replay = db.replay(commandId, digest);
            if (replay != null) return replay;
            lockChainsAndStore(a, facts);
            verifyFacts(facts, facts(a, store, request));
            // 储值期间入退在途的门店不能再走普通入退
            if (db.one("SELECT change_no FROM mch_brand_financial_change WHERE tenant_no=? AND in_flight_store_no=? AND deleted=0", a.tenantNo(), store) != null)
                throw BizException.of(ErrorCode.CONFLICT);
            String from = (String) facts.get("fromChainNo");
            var basis = to == null ? null : admission.admit(a.tenantNo(), store);
            if (basis != null && !basis.allowed()) throw BizException.of(ErrorCode.CONFLICT);
            String no = numbers.bind(DocumentType.BRAND_CHANGE, new DocumentSource(a.tenantNo(), "MERCHANT", "CHAIN_CHANGE", commandId));
            var at = Timestamp.from(Instant.now());
            db.update("UPDATE mch_chain_store SET status='ENDED',active_store_no=NULL,effective_to=?,updated_at=?,updated_by=?,version=version+1 WHERE tenant_no=? AND store_no=? AND status='ACTIVE'",
                    at, at, a.actorKey(), a.tenantNo(), store);
            for (String chain : new String[] {from, to})
                if (chain != null)
                    db.update("UPDATE mch_chain SET scope_revision=scope_revision+1,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND chain_no=?",
                            at, a.actorKey(), a.tenantNo(), chain);
            String bindingNo = null;
            if (to != null) {
                var binding = db.base(a);
                bindingNo = BizKey.next(BizKey.BRAND_BINDING);
                binding.put("binding_no", bindingNo);
                binding.put("chain_no", to);
                binding.put("store_no", store);
                binding.put("status", "ACTIVE");
                binding.put("active_store_no", store);
                binding.put("effective_from", at);
                binding.put("effective_to", null);
                binding.put("scope_revision", num(raw(a, to), "scope_revision"));
                binding.put("change_no", no);
                binding.put("admission_basis", basis.basis());
                db.insert("mch_chain_store", binding);
            }
            if (db.update("UPDATE mch_store SET version=version+1 WHERE tenant_no=? AND store_no=? AND version=?", a.tenantNo(), store, c.expectedStoreRevision()) != 1)
                throw BizException.of(ErrorCode.CONFLICT);
            var result = outcome(store, facts, no, bindingNo, basis);
            result.put("applied", true);
            result.put("blockers", List.of());
            db.emit(a, commandId, store, "CHAIN_CHANGE_APPLIED", digest, result);
            for (String chain : new String[] {from, to})
                if (chain != null) db.emit(a, hash(commandId + "|" + chain), chain, "CHAIN_STORE_CHANGED", digest, result);
            return result;
        }));
    }

    private static List<String> blockers(BrandChangeImpactPort.Impact impact, ChainAdmissionPolicy.Admission admitted) {
        var out = new ArrayList<String>();
        if (impact.blocker() != null) out.add(impact.blocker());
        if (admitted != null && !admitted.allowed()) out.add(ChainAdmissionPolicy.BLOCKER);
        return out;
    }

    private static Map<String, Object> admissionView(ChainAdmissionPolicy.Admission admitted) {
        var view = new LinkedHashMap<String, Object>();
        view.put("required", ChainAdmissionPolicy.ENTITLEMENT);
        view.put("basis", admitted == null ? null : admitted.basis());
        view.put("entitledUntil", admitted == null ? null : admitted.entitledUntil());
        return view;
    }

    private static LinkedHashMap<String, Object> outcome(String store, Map<String, Object> facts, String changeNo, String bindingNo,
            ChainAdmissionPolicy.Admission admitted) {
        var result = new LinkedHashMap<String, Object>();
        result.put("changeNo", changeNo);
        result.put("managementNo", facts.get("managementNo"));
        result.put("storeNo", store);
        result.put("action", facts.get("action"));
        result.put("fromChainNo", facts.get("fromChainNo"));
        result.put("toChainNo", facts.get("toChainNo"));
        result.put("bindingNo", bindingNo);
        result.put("admissionBasis", admitted == null ? null : admitted.basis());
        return result;
    }

    private static Long asLong(Object o) {
        return o == null ? null : ((Number) o).longValue();
    }

    private static void verifyFacts(Map<String, Object> expected, Map<String, Object> actual) {
        for (String k : List.of("tenantNo", "actorKey", "managementNo", "storeNo", "entityNo", "action", "fromChainNo", "toChainNo",
                "storeVersion", "bindingRevision", "fromRevision", "toRevision"))
            if (!Objects.equals(String.valueOf(expected.get(k)), String.valueOf(actual.get(k)))) throw BizException.of(ErrorCode.CONFLICT);
    }

    private void lockChainsAndStore(Actor a, Map<String, Object> facts) {
        Stream.of(facts.get("fromChainNo"), facts.get("toChainNo")).filter(Objects::nonNull).map(Object::toString).sorted()
                .forEach(c -> db.one("SELECT chain_no FROM mch_chain WHERE tenant_no=? AND chain_no=? FOR UPDATE", a.tenantNo(), c));
        db.one("SELECT store_no FROM mch_store WHERE tenant_no=? AND store_no=? FOR UPDATE", a.tenantNo(), facts.get("storeNo"));
    }
}
