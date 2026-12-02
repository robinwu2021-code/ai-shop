package ai.neargo.shop.merchant.chain.impl;

import static ai.neargo.shop.merchant.brand.ManagementRepository.str;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.impl.ChainAdmissionPolicy;
import ai.neargo.shop.merchant.chain.ChainDefaultService;
import ai.neargo.shop.merchant.service.impl.StoreRoleGrants;
import ai.neargo.shop.numbering.DocumentSource;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.storedvalue.BrandChangeImpactPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * 开通连锁版时的默认品牌与连锁（n_base 四域 WP6，AC11；05 §4.2）。
 *
 * <p>两步：先在一个平台事务里建品牌 + 连锁 + 第一版结算指定（集团已有连锁就直接返回它）；再把开通主体下营业中的门店逐家作为直营成员
 * 加入，每家一个事务、一张变更单，准入与阻断与 {@code /biz/store/chain-changes} 同一口径（{@link ChainMembership}），
 * 不准入的门店跳过、以后照常自己入连锁。变更单号要在事务外预留，所以调用方须在业务事务之外调它。
 *
 * <p>操作人记集团所有人（默认连锁由系统代他建，他天然有这个连锁的全部能力，不另写授权）。
 */
@Service
public class ChainDefaultServiceImpl implements ChainDefaultService {

    private final ManagementRepository db;
    private final StoreRoleGrants groups;
    private final BrandChangeImpactPort impacts;
    private final DocumentNumberCoordinator numbers;
    private final ChainMembership membership;
    private final ChainAdmissionPolicy admission;

    public ChainDefaultServiceImpl(ManagementRepository db, StoreRoleGrants groups, BrandChangeImpactPort impacts,
            @Qualifier("coreDocumentNumberCoordinator") DocumentNumberCoordinator numbers) {
        this.db = db;
        this.groups = groups;
        this.impacts = impacts;
        this.numbers = numbers;
        this.membership = new ChainMembership(db);
        this.admission = new ChainAdmissionPolicy(db);
    }

    private record Created(Actor owner, String chainNo, boolean fresh) {
    }

    @Override
    public String ensureDefault(String entityNo) {
        var created = db.write(() -> {
            String m = groups.ensureGroupOfEntity(entityNo);
            var group = db.one("SELECT * FROM mch_group WHERE tenant_no='MAIN' AND management_no=? AND deleted=0 FOR UPDATE", m);
            var owner = new Actor(str(group, "tenant_no"), str(group, "owner_actor_no"));
            var existing = db.one("SELECT chain_no FROM mch_chain WHERE tenant_no=? AND management_no=? AND deleted=0 ORDER BY id LIMIT 1",
                    owner.tenantNo(), m);
            if (existing != null) return new Created(owner, str(existing, "chain_no"), false);
            String name = str(group, "name");
            String brandNo = brand(owner, m, name);
            var chain = db.base(owner);
            String chainNo = BizKey.next(BizKey.CHAIN);
            chain.put("chain_no", chainNo);
            chain.put("management_no", m);
            chain.put("brand_no", brandNo);
            chain.put("entity_no", entityNo);
            chain.put("name", name);
            chain.put("name_key", name);
            chain.put("status", "ACTIVE");
            chain.put("stored_value_status", "NONE");
            chain.put("scope_revision", 0);
            db.insert("mch_chain", chain);
            var at = Timestamp.from(Instant.now());
            var designation = db.base(owner);
            designation.put("designation_no", BizKey.next(BizKey.SETTLEMENT_DESIGNATION));
            designation.put("subject_type", "CHAIN");
            designation.put("subject_no", chainNo);
            designation.put("entity_no", entityNo);
            designation.put("version_index", 1);
            designation.put("status", "ACTIVE");
            designation.put("acceptance", db.encode(Map.of("acceptedBy", owner.actorKey(), "acceptedAt", at.toInstant().toString(), "source", "CHAIN_PLAN_OPEN")));
            designation.put("effective_at", at);
            db.insert("mch_settlement_designation", designation);
            db.emit(owner, ManagementRepository.hash(owner.tenantNo() + "|CHAIN_DEFAULT|" + m), chainNo, "CHAIN_DEFAULT_CREATE",
                    ManagementRepository.hash(entityNo), db.view(chain));
            return new Created(owner, chainNo, true);
        });
        if (created.fresh()) {
            List<String> stores = db.rows("SELECT store_no FROM mch_store WHERE tenant_no=? AND entity_no=? AND status='ACTIVE' AND deleted=0 ORDER BY id",
                    created.owner().tenantNo(), entityNo).stream().map(r -> str(r, "store_no")).toList();
            for (String store : stores) join(created.owner(), entityNo, created.chainNo(), store);
        }
        return created.chainNo();
    }

    /** 集团已有在用品牌就用最早那个；没有就建一个，名 = 集团名 */
    private String brand(Actor owner, String m, String name) {
        var existing = db.one("SELECT brand_no FROM mch_brand WHERE tenant_no=? AND management_no=? AND status='ACTIVE' AND deleted=0 ORDER BY id LIMIT 1",
                owner.tenantNo(), m);
        if (existing != null) return str(existing, "brand_no");
        var brand = db.base(owner);
        String brandNo = BizKey.next(BizKey.BRAND);
        brand.put("brand_no", brandNo);
        brand.put("management_no", m);
        brand.put("name", name);
        brand.put("name_key", name);
        brand.put("status", "ACTIVE");
        brand.put("stored_value_status", "NONE");
        brand.put("scope_revision", 0);
        db.insert("mch_brand", brand);
        return brandNo;
    }

    /** 一家门店作为直营成员入默认连锁：准入或影响检查不过、已在别的连锁、储值入退在途的，跳过 */
    private void join(Actor owner, String entityNo, String chainNo, String store) {
        var admitted = admission.admit(owner.tenantNo(), store);
        if (!ChainMembership.blockers(impacts.inspect(owner.tenantNo(), entityNo, store), admitted).isEmpty()) return;
        numbers.withReservation(Map.of(DocumentType.BRAND_CHANGE, 1), () -> db.write(() -> {
            db.one("SELECT chain_no FROM mch_chain WHERE tenant_no=? AND chain_no=? FOR UPDATE", owner.tenantNo(), chainNo);
            db.one("SELECT store_no FROM mch_store WHERE tenant_no=? AND store_no=? FOR UPDATE", owner.tenantNo(), store);
            if (membership.current(owner, store) != null || membership.financialChangeInFlight(owner, store)) return null;
            String changeNo = numbers.bind(DocumentType.BRAND_CHANGE,
                    new DocumentSource(owner.tenantNo(), "MERCHANT", "CHAIN_DEFAULT", chainNo + "|" + store));
            membership.move(owner, store, null, chainNo, changeNo, admitted.basis());
            db.update("UPDATE mch_store SET version=version+1 WHERE tenant_no=? AND store_no=?", owner.tenantNo(), store);
            return null;
        }));
    }
}
