package ai.neargo.shop.member.service.impl;

import static ai.neargo.shop.member.service.MemberScopeRepository.s;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.MemberScopeModels;
import ai.neargo.shop.member.service.MemberScopeRepository;
import ai.neargo.shop.member.service.MemberScopeService;
import ai.neargo.shop.spi.member.MemberOperatingScopePort;
import ai.neargo.shop.spi.org.ScopeCodes;
import ai.neargo.shop.spi.org.ScopeType;
import ai.neargo.shop.spi.user.MemberIdentityFactsPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** 范围行就是 {@code mbr_member} 里 BRAND、STORE 范围的行：主体号留空，消费指标不记。 */
@Service("memberScopeService")
public class MemberScopeServiceImpl implements MemberScopeService {
    private static final Set<String> OPERATING_SCOPES =
            Set.of(ScopeCodes.BRAND, ScopeCodes.encode(ScopeType.STORE));

    private final MemberScopeRepository db;
    private final MemberOperatingScopePort organizations;
    private final MemberIdentityFactsPort identities;

    public MemberScopeServiceImpl(MemberScopeRepository db, MemberOperatingScopePort organizations,
                                  MemberIdentityFactsPort identities) {
        this.db = db;
        this.organizations = organizations;
        this.identities = identities;
    }

    @Override
    public MemberOperatingScopePort.Scope scope(String tenant, String entity, String store) {
        var scope = organizations.resolve(tenant, entity, store);
        if (!belongs(scope, tenant, entity, store) || !OPERATING_SCOPES.contains(scope.scopeType())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return scope;
    }

    private static boolean belongs(MemberOperatingScopePort.Scope scope, String tenant, String entity, String store) {
        return scope != null && tenant.equals(scope.tenantNo()) && entity.equals(scope.entityNo())
                && store.equals(scope.storeNo());
    }

    @Override
    public MemberIdentityFactsPort.Identity identity(String tenant, String customer) {
        var id = identities.find(tenant, customer).orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        if (!id.consistent() || !customer.equals(id.customerNo())) throw BizException.of(ErrorCode.CONFLICT);
        return id;
    }

    @Override
    public MemberScopeModels.ScopeMember enroll(String tenant, String entity, String store, String customer,
                                                String actor, String remark) {
        return enrollInternal(tenant, entity, store, customer, actor, remark, false);
    }

    private MemberScopeModels.ScopeMember enrollInternal(String tenant, String entity, String store, String customer,
                                                         String actor, String remark, boolean legacy) {
        identity(tenant, customer);
        if (actor == null || actor.isBlank() || actor.length() > 64 || remark != null && remark.length() > 500) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return db.write(() -> {
            var scope = organizations.lock(tenant, entity, store);
            if (!belongs(scope, tenant, entity, store)) throw BizException.of(ErrorCode.NOT_FOUND);
            var row = db.one("SELECT * FROM mbr_member WHERE tenant_no=? AND scope_type=? AND scope_no=? AND person_no=?"
                    + " FOR UPDATE", tenant, scope.scopeType(), scope.scopeNo(), customer);
            var now = Timestamp.from(Instant.now());
            if (row == null) {
                row = db.base(tenant, actor);
                row.put("member_no", BizKey.next(BizKey.MEMBER));
                row.put("scope_type", scope.scopeType());
                row.put("scope_no", scope.scopeNo());
                row.put("person_no", customer);
                row.put("first_store_no", store);
                row.put("status", identity(tenant, customer).userNo() == null ? MbrMember.LEAD : MbrMember.ACTIVE);
                row.put("joined_at", UtcTime.of(now.getTime()));
                db.insert("mbr_member", row);
            }
            touchProfile(tenant, store, customer, actor, remark, legacy, now);
            return db.member(row);
        });
    }

    /** 导入存量会员只补档案，不算一次到店。 */
    private void touchProfile(String tenant, String store, String customer, String actor, String remark,
                              boolean legacy, Timestamp now) {
        var profile = db.one("SELECT * FROM mbr_store_profile WHERE tenant_no=? AND store_no=? AND customer_no=?"
                + " FOR UPDATE", tenant, store, customer);
        if (profile == null) {
            profile = db.base(tenant, actor);
            profile.put("store_profile_no", BizKey.next(BizKey.STORE_MEMBER_PROFILE));
            profile.put("customer_no", customer);
            profile.put("store_no", store);
            profile.put("remark", remark);
            profile.put("first_seen_at", now);
            profile.put("last_seen_at", legacy ? null : now);
            db.insert("mbr_store_profile", profile);
        } else if (!legacy) {
            db.update("UPDATE mbr_store_profile SET remark=COALESCE(?,remark),last_seen_at=?,updated_at=?,updated_by=?,"
                    + "version=version+1 WHERE tenant_no=? AND store_no=? AND customer_no=?",
                    remark, now, now, actor, tenant, store, customer);
        }
    }

    @Override
    public MemberScopeModels.ScopeMember require(String tenant, String entity, String store, String no) {
        var scope = scope(tenant, entity, store);
        var member = db.member(db.one("SELECT * FROM mbr_member WHERE tenant_no=? AND member_no=? AND scope_type=?"
                + " AND scope_no=? AND deleted=0", tenant, no, scope.scopeType(), scope.scopeNo()));
        identity(tenant, member.customerNo());
        if (!MbrMember.BLOCKED.equals(member.status()) && blockedByEntity(tenant, entity, member.customerNo())) {
            return new MemberScopeModels.ScopeMember(member.scopeMemberNo(), member.customerNo(), member.scopeType(),
                    member.scopeNo(), member.firstStoreNo(), MbrMember.BLOCKED);
        }
        return member;
    }

    /** 当前门店所属主体拉黑了这个人，在它的门店里办事也算拉黑；不影响同品牌别的主体。 */
    private boolean blockedByEntity(String tenant, String entity, String customer) {
        return db.one("SELECT member_no FROM mbr_member WHERE " + MemberRows.ENTITY_SQL + " AND tenant_no=?"
                + " AND entity_no=? AND person_no=? AND deleted=0 AND status NOT IN (?,?)",
                tenant, entity, customer, MbrMember.ACTIVE, MbrMember.LEAD) != null;
    }

    @Override
    public String sourceName(String tenant, String entity, String store, String source) {
        return organizations.stores(scope(tenant, entity, store)).stream()
                .filter(x -> source.equals(x.storeNo())).map(MemberOperatingScopePort.Scope::storeName)
                .findFirst().orElse("");
    }

    @Override
    public MemberScopeModels.ScopeMember byCustomer(String tenant, String entity, String store, String customer) {
        var scope = scope(tenant, entity, store);
        var row = db.one("SELECT * FROM mbr_member WHERE tenant_no=? AND scope_type=? AND scope_no=? AND person_no=?"
                + " AND deleted=0", tenant, scope.scopeType(), scope.scopeNo(), customer);
        return require(tenant, entity, store, db.member(row).scopeMemberNo());
    }

    /** 只凭来源门店认人，不按手机号或主体推断；范围行与这家店的档案都有了的不再处理。 */
    @Override
    public long importLegacy(String tenant, String entity, String store, String actor) {
        var target = scope(tenant, entity, store);
        var conflicts = new HashSet<String>();
        for (var source : organizations.stores(target)) {
            var verified = scope(tenant, source.entityNo(), source.storeNo());
            if (!target.scopeType().equals(verified.scopeType()) || !target.scopeNo().equals(verified.scopeNo())) {
                continue;
            }
            for (var old : pendingLegacy(tenant, target, source)) {
                String customer = s(old, "person_no");
                if (identities.find(tenant, customer).filter(MemberIdentityFactsPort.Identity::consistent).isEmpty()) {
                    conflicts.add(s(old, "member_no"));
                    continue;
                }
                enrollInternal(tenant, source.entityNo(), source.storeNo(), customer, actor, null, true);
            }
        }
        return conflicts.size();
    }

    /** 两张表的字符集排序规则在旧主链里不同，跨表比号按字节比。 */
    private Iterable<Map<String, Object>> pendingLegacy(String tenant, MemberOperatingScopePort.Scope target,
                                                        MemberOperatingScopePort.Scope source) {
        return db.rows("SELECT m.member_no, m.person_no FROM mbr_member m WHERE m." + MemberRows.ENTITY_SQL + """
                 AND m.tenant_no = ? AND m.entity_no = ? AND m.deleted = 0
                 AND (m.first_store_no = ? OR EXISTS (
                     SELECT 1 FROM mbr_store_profile ms
                     WHERE ms.tenant_no = ? AND ms.entity_no = ? AND ms.store_no = ? AND ms.deleted = 0
                       AND CAST(ms.member_no AS BINARY(256)) = CAST(m.member_no AS BINARY(256))))
                 AND NOT (EXISTS (
                     SELECT 1 FROM mbr_member x
                     WHERE x.tenant_no = m.tenant_no AND x.scope_type = ? AND x.scope_no = ?
                       AND x.person_no = m.person_no)
                   AND EXISTS (
                     SELECT 1 FROM mbr_store_profile p
                     WHERE p.tenant_no = ? AND p.store_no = ?
                       AND CAST(p.customer_no AS BINARY(256)) = CAST(m.person_no AS BINARY(256))))
                """, tenant, source.entityNo(), source.storeNo(), tenant, source.entityNo(), source.storeNo(),
                target.scopeType(), target.scopeNo(), tenant, source.storeNo());
    }
}
