package ai.neargo.shop.merchant.chain.impl;

import static ai.neargo.shop.merchant.brand.ManagementRepository.num;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.impl.ChainAdmissionPolicy;
import ai.neargo.shop.spi.storedvalue.BrandChangeImpactPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 门店入 / 退 / 换连锁的成员写入：唯一一处（n_base 四域 05 §1「一店同时只属一个连锁」）。
 *
 * <p>门店自己提交的入退换（{@code /biz/store/chain-changes}）、加盟主接受邀请（{@code /biz/store/chain-invitations/accept}）、
 * 开通连锁版时建默认连锁，都走这里写 {@code mch_chain_store}，阻断口径（储值影响 + 连锁权益准入）也只在这里算。
 * 调用方已在平台事务里持有集团锁、连锁行锁与门店行锁，并已绑好变更单号。
 */
final class ChainMembership {

    private final ManagementRepository db;

    ChainMembership(ManagementRepository db) {
        this.db = db;
    }

    /** 入连锁的阻断项：储值影响检查的阻断 + 没有连锁权益。退出不判准入（admitted 为 null） */
    static List<String> blockers(BrandChangeImpactPort.Impact impact, ChainAdmissionPolicy.Admission admitted) {
        var out = new ArrayList<String>();
        if (impact.blocker() != null) out.add(impact.blocker());
        if (admitted != null && !admitted.allowed()) out.add(ChainAdmissionPolicy.BLOCKER);
        return out;
    }

    /** 储值期间入退在途的门店不能再走普通入退 */
    void requireNoFinancialChange(Actor a, String store) {
        if (financialChangeInFlight(a, store)) throw BizException.of(ErrorCode.CONFLICT);
    }

    boolean financialChangeInFlight(Actor a, String store) {
        return db.one("SELECT change_no FROM mch_brand_financial_change WHERE tenant_no=? AND in_flight_store_no=? AND deleted=0",
                a.tenantNo(), store) != null;
    }

    /** 门店现在所在的连锁成员行；不在连锁 = null */
    Map<String, Object> current(Actor a, String store) {
        return db.one("SELECT * FROM mch_chain_store WHERE tenant_no=? AND store_no=? AND status='ACTIVE' AND deleted=0", a.tenantNo(), store);
    }

    /**
     * 结束门店现有成员关系、两边连锁的成员范围版本加一、写入新连锁的成员行。
     *
     * @param to    新连锁；null = 只退出
     * @param basis 准入依据（{@link ChainAdmissionPolicy.Admission#basis()}）；只退出时不用
     * @return 新成员行号；只退出时 null
     */
    String move(Actor a, String store, String from, String to, String changeNo, String basis) {
        var at = Timestamp.from(Instant.now());
        db.update("UPDATE mch_chain_store SET status='ENDED',active_store_no=NULL,effective_to=?,updated_at=?,updated_by=?,version=version+1 WHERE tenant_no=? AND store_no=? AND status='ACTIVE'",
                at, at, a.actorKey(), a.tenantNo(), store);
        for (String chain : new String[] {from, to})
            if (chain != null)
                db.update("UPDATE mch_chain SET scope_revision=scope_revision+1,version=version+1,updated_at=?,updated_by=? WHERE tenant_no=? AND chain_no=?",
                        at, a.actorKey(), a.tenantNo(), chain);
        if (to == null) return null;
        var binding = db.base(a);
        String bindingNo = BizKey.next(BizKey.BRAND_BINDING);
        binding.put("binding_no", bindingNo);
        binding.put("chain_no", to);
        binding.put("store_no", store);
        binding.put("status", "ACTIVE");
        binding.put("active_store_no", store);
        binding.put("effective_from", at);
        binding.put("effective_to", null);
        binding.put("scope_revision", num(db.one("SELECT scope_revision FROM mch_chain WHERE tenant_no=? AND chain_no=?", a.tenantNo(), to), "scope_revision"));
        binding.put("change_no", changeNo);
        binding.put("admission_basis", basis);
        db.insert("mch_chain_store", binding);
        return bindingNo;
    }
}
