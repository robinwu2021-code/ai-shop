package ai.neargo.shop.merchant.chain.impl;

import static ai.neargo.shop.merchant.brand.ManagementRepository.str;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import java.util.Map;

/** 连锁运营各服务共用：读连锁行、判连锁资源权限（与 {@code ChainServiceImpl#require} 同一口径：进得了集团 + CHAIN 资源权限）。 */
final class ChainAccess {

    private final ManagementRepository db;
    private final ManagementScopeService scopes;

    ChainAccess(ManagementRepository db, ManagementScopeService scopes) {
        this.db = db;
        this.scopes = scopes;
    }

    Map<String, Object> chain(Actor a, String chainNo) {
        var row = db.one("SELECT * FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0", a.tenantNo(), chainNo);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    /** 连锁所在集团号 */
    String group(Actor a, String chainNo) {
        return str(chain(a, chainNo), "management_no");
    }

    void require(Actor a, String m, String chainNo, String permission) {
        scopes.resolve(a, m);
        if (!scopes.can(a, m, "CHAIN", chainNo, permission)) throw BizException.of(ErrorCode.CHAIN_PERMISSION_DENIED);
    }

    /** 连锁行加锁（调用方已在平台事务里、已持集团锁） */
    Map<String, Object> lockChain(Actor a, String chainNo) {
        var row = db.one("SELECT * FROM mch_chain WHERE tenant_no=? AND chain_no=? AND deleted=0 FOR UPDATE", a.tenantNo(), chainNo);
        if (row == null) throw BizException.of(ErrorCode.CONFLICT);
        return row;
    }
}
