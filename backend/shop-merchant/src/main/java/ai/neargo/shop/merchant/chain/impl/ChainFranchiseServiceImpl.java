package ai.neargo.shop.merchant.chain.impl;

import static ai.neargo.shop.merchant.brand.ManagementRepository.hash;
import static ai.neargo.shop.merchant.brand.ManagementRepository.str;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchant.brand.impl.ChainAdmissionPolicy;
import ai.neargo.shop.merchant.chain.ChainFranchiseService;
import ai.neargo.shop.merchant.chain.ChainOperationModels.FranchiseInvite;
import ai.neargo.shop.merchant.chain.ChainOperationModels.FranchisePatch;
import ai.neargo.shop.merchant.service.impl.StoreRoleGrants;
import ai.neargo.shop.numbering.DocumentSource;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.storedvalue.BrandChangeImpactPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * 加盟合约与跨集团入连锁（n_base 四域 WP6，AC9；05 §4.3 / §4.5）。
 *
 * <p>接受邀请时三件事同一个平台事务：跨集团授权（{@code mch_grant}：被授权人 = 连锁所在集团的所有人，资源 = 该门店，
 * 能力 = 连锁成员能力码 {@value #MEMBER_PERMISSION}，来源 = 加盟主体的老板账号）、连锁成员（{@link ChainMembership}，
 * 与 {@code /biz/store/chain-changes} 同一处写入、同一阻断口径与准入）、合约 {@code ACTIVE}。
 * 总部因此能读这家店，但碰不到它的收款、员工、结算（那些不在成员能力码里）。
 *
 * <p>持久层沿用 {@link ManagementRepository}：要与连锁成员、授权行、集团锁同在一个平台事务（见 {@code ChainServiceImpl} 类注释）。
 */
@Service
public class ChainFranchiseServiceImpl implements ChainFranchiseService {

    /** 跨集团授权给连锁所在集团的能力码：连锁成员能力（读门店） */
    static final String MEMBER_PERMISSION = "store.read";

    private final ManagementRepository db;
    private final ManagementScopeService scopes;
    private final StoreRoleGrants groups;
    private final BrandChangeImpactPort impacts;
    private final DocumentNumberCoordinator numbers;
    private final ChainAccess access;
    private final ChainMembership membership;
    private final ChainAdmissionPolicy admission;

    public ChainFranchiseServiceImpl(ManagementRepository db, ManagementScopeService scopes, StoreRoleGrants groups,
            BrandChangeImpactPort impacts, @Qualifier("coreDocumentNumberCoordinator") DocumentNumberCoordinator numbers) {
        this.db = db;
        this.scopes = scopes;
        this.groups = groups;
        this.impacts = impacts;
        this.numbers = numbers;
        this.access = new ChainAccess(db, scopes);
        this.membership = new ChainMembership(db);
        this.admission = new ChainAdmissionPolicy(db);
    }

    // ---------------------------------------------------------------- 总部侧

    @Override
    public Map<String, Object> detail(Actor a, String chainNo, String storeNo) {
        access.require(a, access.group(a, chainNo), chainNo, "chain.manage");
        var row = db.one("SELECT * FROM mch_chain_franchise WHERE tenant_no=? AND chain_no=? AND store_no=? AND deleted=0 ORDER BY id DESC LIMIT 1",
                a.tenantNo(), chainNo, storeNo);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return view(row);
    }

    @Override
    public Map<String, Object> patch(Actor a, String chainNo, FranchisePatch c) {
        if (c.feeRule() == null && c.billDay() == null && c.perm() == null || (c.perm() == null) != (c.on() == null))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        String m = access.group(a, chainNo);
        return db.write(() -> {
            scopes.lock(a, m);
            access.require(a, m, chainNo, "chain.manage");
            var row = db.one("SELECT * FROM mch_chain_franchise WHERE tenant_no=? AND chain_no=? AND store_no=? AND deleted=0 ORDER BY id DESC LIMIT 1 FOR UPDATE",
                    a.tenantNo(), chainNo, c.storeNo());
            if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
            if (!"INVITED".equals(str(row, "status")) && !"ACTIVE".equals(str(row, "status")))
                throw BizException.of(ErrorCode.CHAIN_FRANCHISE_STATE_INVALID);
            String feeRule = c.feeRule() == null ? str(row, "fee_rule") : db.encode(c.feeRule());
            Object billDay = c.billDay() == null ? row.get("bill_day") : c.billDay();
            var permissions = new LinkedHashMap<String, Object>(json(row.get("permissions")));
            if (c.perm() != null) permissions.put(c.perm(), c.on());
            db.update("UPDATE mch_chain_franchise SET fee_rule=?,bill_day=?,permissions=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND franchise_no=?",
                    feeRule, billDay, db.encode(permissions), Timestamp.from(Instant.now()), a.actorKey(), a.tenantNo(), str(row, "franchise_no"));
            return view(franchise(a, str(row, "franchise_no")));
        });
    }

    @Override
    public Map<String, Object> invite(Actor a, String chainNo, FranchiseInvite c, String key) {
        String m = access.group(a, chainNo);
        var digest = hash(db.encode(c));
        return db.write(() -> {
            scopes.lock(a, m);
            access.require(a, m, chainNo, "chain.manage");
            String command = db.commandId(a, chainNo, "CHAIN_FRANCHISE_INVITE", key);
            var prior = db.replay(command, digest);
            if (prior != null) return prior;
            if (!"ACTIVE".equals(str(access.lockChain(a, chainNo), "status"))) throw BizException.of(ErrorCode.CONFLICT);
            var store = db.one("SELECT store_no,entity_no FROM mch_store WHERE tenant_no=? AND store_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), c.storeNo());
            if (store == null) throw BizException.of(ErrorCode.NOT_FOUND);
            if (!c.franchiseeEntityNo().equals(str(store, "entity_no"))) throw BizException.of(ErrorCode.CHAIN_FRANCHISE_NOT_CROSS_GROUP);
            // 加盟主自成集团（05 §4.5）：主体还没归集团的，按老板归进他的默认集团（与授角色、建主体同一条规则）
            String franchiseeGroup = groups.ensureGroupOfEntity(c.franchiseeEntityNo());
            if (m.equals(franchiseeGroup)) throw BizException.of(ErrorCode.CHAIN_FRANCHISE_NOT_CROSS_GROUP);
            if (membership.current(a, c.storeNo()) != null) throw BizException.of(ErrorCode.CHAIN_STORE_ALREADY_IN_CHAIN);
            var row = db.base(a);
            row.put("franchise_no", BizKey.next(BizKey.CHAIN_FRANCHISE));
            row.put("chain_no", chainNo);
            row.put("store_no", c.storeNo());
            row.put("franchisee_entity_no", c.franchiseeEntityNo());
            row.put("franchisee_management_no", franchiseeGroup);
            row.put("status", "INVITED");
            row.put("fee_rule", c.feeRule() == null ? null : db.encode(c.feeRule()));
            row.put("bill_day", c.billDay());
            row.put("permissions", db.encode(c.permissions() == null ? Map.of() : c.permissions()));
            // 每店至多一条邀请中或生效（生成列 active_store_no 的唯一键兜底，撞了 → 冲突）
            db.insert("mch_chain_franchise", row);
            var result = view(franchise(a, (String) row.get("franchise_no")));
            db.emit(a, command, chainNo, "CHAIN_FRANCHISE_INVITE", digest, result);
            return result;
        });
    }

    // ---------------------------------------------------------------- 门店侧（加盟主）

    @Override
    public Map<String, Object> accept(Actor a, String storeNo, String franchiseNo, String key) {
        var invited = invitation(a, storeNo, franchiseNo);
        String chainNo = str(invited, "chain_no"), entityNo = str(invited, "franchisee_entity_no");
        String m = access.group(a, chainNo);
        String digest = hash(franchiseNo), command = db.commandId(a, franchiseNo, "CHAIN_INVITATION_ACCEPT", key);
        var original = db.replay(command, digest);
        if (original != null) return original;
        if (!"INVITED".equals(str(invited, "status"))) throw BizException.of(ErrorCode.CHAIN_FRANCHISE_STATE_INVALID);
        // 与入连锁预检同一口径：储值影响 + 连锁权益准入；事务里按当时事实再判一次准入
        var admitted = admission.admit(a.tenantNo(), storeNo);
        if (!admitted.allowed()) throw BizException.of(ErrorCode.CHAIN_ENTITLEMENT_REQUIRED);
        if (!ChainMembership.blockers(impacts.inspect(a.tenantNo(), entityNo, storeNo), admitted).isEmpty())
            throw BizException.of(ErrorCode.CHAIN_JOIN_BLOCKED);
        return numbers.withReservation(Map.of(DocumentType.BRAND_CHANGE, 1), () -> db.write(() -> {
            scopes.lock(a, m);
            var replay = db.replay(command, digest);
            if (replay != null) return replay;
            var chain = access.lockChain(a, chainNo);
            if (!"ACTIVE".equals(str(chain, "status"))) throw BizException.of(ErrorCode.CONFLICT);
            if (!"NONE".equals(str(chain, "stored_value_status"))) throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
            var store = db.one("SELECT store_no,entity_no,status FROM mch_store WHERE tenant_no=? AND store_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), storeNo);
            if (store == null || !entityNo.equals(str(store, "entity_no"))) throw BizException.of(ErrorCode.CHAIN_FRANCHISE_NOT_CROSS_GROUP);
            if (!"ACTIVE".equals(str(store, "status"))) throw BizException.of(ErrorCode.CHAIN_JOIN_BLOCKED);
            var row = db.one("SELECT * FROM mch_chain_franchise WHERE tenant_no=? AND franchise_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), franchiseNo);
            if (!"INVITED".equals(str(row, "status"))) throw BizException.of(ErrorCode.CHAIN_FRANCHISE_STATE_INVALID);
            requireGroupOwner(a, str(row, "franchisee_management_no"));
            if (membership.current(a, storeNo) != null) throw BizException.of(ErrorCode.CHAIN_STORE_ALREADY_IN_CHAIN);
            membership.requireNoFinancialChange(a, storeNo);
            var basis = admission.admit(a.tenantNo(), storeNo);
            if (!basis.allowed()) throw BizException.of(ErrorCode.CHAIN_ENTITLEMENT_REQUIRED);
            String changeNo = numbers.bind(DocumentType.BRAND_CHANGE, new DocumentSource(a.tenantNo(), "MERCHANT", "CHAIN_INVITATION", command));
            String bindingNo = membership.move(a, storeNo, null, chainNo, changeNo, basis.basis());
            String grantNo = grantChainGroup(a, m, storeNo, entityNo, franchiseNo);
            var at = Timestamp.from(Instant.now());
            db.update("UPDATE mch_chain_franchise SET status='ACTIVE',effective_from=?,grant_no=?,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND franchise_no=? AND status='INVITED'",
                    at, grantNo, at, a.actorKey(), a.tenantNo(), franchiseNo);
            // 门店版本加一：在途的入退连锁检查令牌随之失效
            db.update("UPDATE mch_store SET version=version+1 WHERE tenant_no=? AND store_no=?", a.tenantNo(), storeNo);
            var result = view(franchise(a, franchiseNo));
            result.put("bindingNo", bindingNo);
            result.put("changeNo", changeNo);
            db.emit(a, command, storeNo, "CHAIN_INVITATION_ACCEPT", digest, result);
            db.emit(a, hash(command + "|" + chainNo), chainNo, "CHAIN_STORE_CHANGED", digest, result);
            return result;
        }));
    }

    @Override
    public Map<String, Object> decline(Actor a, String storeNo, String franchiseNo, String key) {
        var invited = invitation(a, storeNo, franchiseNo);
        String m = access.group(a, str(invited, "chain_no"));
        String digest = hash(franchiseNo), command = db.commandId(a, franchiseNo, "CHAIN_INVITATION_DECLINE", key);
        return db.write(() -> {
            scopes.lock(a, m);
            var replay = db.replay(command, digest);
            if (replay != null) return replay;
            var row = db.one("SELECT * FROM mch_chain_franchise WHERE tenant_no=? AND franchise_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), franchiseNo);
            if (!"INVITED".equals(str(row, "status"))) throw BizException.of(ErrorCode.CHAIN_FRANCHISE_STATE_INVALID);
            requireGroupOwner(a, str(row, "franchisee_management_no"));
            db.update("UPDATE mch_chain_franchise SET status='DECLINED',version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND franchise_no=? AND status='INVITED'",
                    Timestamp.from(Instant.now()), a.actorKey(), a.tenantNo(), franchiseNo);
            var result = view(franchise(a, franchiseNo));
            db.emit(a, command, storeNo, "CHAIN_INVITATION_DECLINE", digest, result);
            return result;
        });
    }

    /** 这家店（{@code X-Store-No}）收到的这份邀请，且操作人是门店所在集团的所有人 */
    private Map<String, Object> invitation(Actor a, String storeNo, String franchiseNo) {
        var row = franchise(a, franchiseNo);
        if (!storeNo.equals(str(row, "store_no"))) throw BizException.of(ErrorCode.NOT_FOUND);
        requireGroupOwner(a, str(row, "franchisee_management_no"));
        return row;
    }

    private void requireGroupOwner(Actor a, String management) {
        var group = db.one("SELECT owner_actor_no FROM mch_group WHERE tenant_no=? AND management_no=? AND status='ACTIVE' AND deleted=0",
                a.tenantNo(), management);
        if (group == null || !a.actorKey().equals(str(group, "owner_actor_no"))) throw BizException.of(ErrorCode.CHAIN_INVITATION_OWNER_REQUIRED);
    }

    /**
     * 跨集团授权：连锁所在集团的所有人在这家店上得到连锁成员能力码。授权挂在连锁所在集团下（{@code mch_grant.management_no}
     * 列注：跨集团加盟时为连锁所在集团），来源是加盟主体的老板账号，所以加盟主体换老板、退出连锁时都按原规则失效或撤销。
     */
    private String grantChainGroup(Actor a, String m, String storeNo, String entityNo, String franchiseNo) {
        String recipient = str(db.one("SELECT owner_actor_no FROM mch_group WHERE tenant_no=? AND management_no=?", a.tenantNo(), m), "owner_actor_no");
        var owner = db.one("SELECT mch_account_no FROM mch_account WHERE tenant_no=? AND entity_no=? AND is_owner=1 AND status='ACTIVE' AND deleted=0 ORDER BY id LIMIT 1",
                a.tenantNo(), entityNo);
        if (owner == null) throw BizException.of(ErrorCode.CONFLICT);
        var at = Timestamp.from(Instant.now());
        String snapshot = db.encode(Map.of("franchiseNo", franchiseNo, "acceptedBy", a.actorKey()));
        var existing = db.one("SELECT grant_no FROM mch_grant WHERE grant_kind='PERMISSION' AND tenant_no=? AND management_no=? AND actor_no=? AND resource_type='STORE' AND resource_no=? AND permission_code=?",
                a.tenantNo(), m, recipient, storeNo, MEMBER_PERMISSION);
        String grantNo;
        if (existing != null) {
            grantNo = str(existing, "grant_no");
            db.update("UPDATE mch_grant SET status='ACTIVE',valid_from=?,valid_to=NULL,deleted=0,delegatable=0,authority_source_type='OWNER_ACCOUNT',authority_source_no=?,authority_snapshot=?,updated_at=?,updated_by=?,version=version+1 WHERE tenant_no=? AND grant_no=?",
                    at, str(owner, "mch_account_no"), snapshot, at, a.actorKey(), a.tenantNo(), grantNo);
        } else {
            grantNo = BizKey.next(BizKey.MANAGEMENT_GRANT);
            var g = db.base(a);
            g.put("grant_no", grantNo);
            g.put("management_no", m);
            g.put("actor_no", recipient);
            g.put("resource_type", "STORE");
            g.put("resource_no", storeNo);
            g.put("grant_kind", "PERMISSION");
            g.put("role_code", "");
            g.put("permission_code", MEMBER_PERMISSION);
            g.put("status", "ACTIVE");
            g.put("valid_from", at);
            g.put("delegatable", 0);
            g.put("authority_source_type", "OWNER_ACCOUNT");
            g.put("authority_source_no", str(owner, "mch_account_no"));
            g.put("authority_snapshot", snapshot);
            db.insert("mch_grant", g);
        }
        db.update("UPDATE mch_group SET auth_revision=auth_revision+1,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND management_no=?",
                at, a.actorKey(), a.tenantNo(), m);
        return grantNo;
    }

    private Map<String, Object> franchise(Actor a, String franchiseNo) {
        var row = db.one("SELECT * FROM mch_chain_franchise WHERE tenant_no=? AND franchise_no=? AND deleted=0", a.tenantNo(), franchiseNo);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private Map<String, Object> view(Map<String, Object> row) {
        // 通用 view 见到 grant_no 列就当授权行解析资源名；合约行的 grant_no 只是一个引用，单独放回
        var plain = new LinkedHashMap<>(row);
        Object grantNo = plain.remove("grant_no");
        var result = db.view(plain);
        result.put("grantNo", grantNo);
        result.put("feeRule", row.get("fee_rule") == null ? null : json(row.get("fee_rule")));
        result.put("permissions", json(row.get("permissions")));
        return result;
    }

    private Map<String, Object> json(Object value) {
        return value == null ? Map.of() : db.decode(value);
    }
}
