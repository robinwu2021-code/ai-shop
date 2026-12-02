package ai.neargo.shop.merchant.chain.impl;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementRepository;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchant.chain.ChainHqRoleService;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** 总部角色列表（n_base 四域 WP6）：当前连锁与其门店分组上的生效授权，读 {@code mch_grant}；权限 {@code chain.manage}。 */
@Service
public class ChainHqRoleServiceImpl implements ChainHqRoleService {

    private final ManagementRepository db;
    private final ChainAccess access;

    public ChainHqRoleServiceImpl(ManagementRepository db, ManagementScopeService scopes) {
        this.db = db;
        this.access = new ChainAccess(db, scopes);
    }

    @Override
    public List<Map<String, Object>> list(Actor a, String chainNo) {
        String m = access.group(a, chainNo);
        access.require(a, m, chainNo, "chain.manage");
        return db.rows("SELECT * FROM mch_grant WHERE tenant_no=? AND management_no=? AND status='ACTIVE' AND deleted=0"
                        + " AND ((resource_type='CHAIN' AND resource_no=?) OR (resource_type='STORE_GROUP' AND resource_no IN"
                        + " (SELECT group_no FROM mch_store_group WHERE tenant_no=? AND chain_no=? AND deleted=0)))"
                        + " ORDER BY resource_type, resource_no, actor_no, id LIMIT 1000",
                a.tenantNo(), m, chainNo, a.tenantNo(), chainNo).stream().map(db::view).toList();
    }
}
