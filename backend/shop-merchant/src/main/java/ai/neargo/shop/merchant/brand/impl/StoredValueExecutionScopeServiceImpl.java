package ai.neargo.shop.merchant.brand.impl;

import ai.neargo.shop.merchant.brand.StoredValueExecutionScopeService;
import ai.neargo.shop.merchant.brand.ManagementRepository;

import static ai.neargo.shop.merchant.brand.ManagementRepository.str;
import static ai.neargo.shop.merchant.brand.ManagementRepository.num;
import static ai.neargo.shop.merchant.brand.ManagementRepository.instant;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.entitlement.ContractChecks;
import ai.neargo.shop.spi.storedvalue.StoredValueWallets;
import java.util.List;
import java.time.Instant;
import org.springframework.stereotype.Service;

/** Organization facts only. Resource authorization stays with the calling BFF; no Core lookup inside a Pay lock. */
@Service("storedValueExecutionScopeService")
public class StoredValueExecutionScopeServiceImpl implements StoredValueExecutionScopeService {
    private final ManagementRepository db;
    public StoredValueExecutionScopeServiceImpl(ManagementRepository db){this.db=db;}
    public StoredValueWallets.ExecutionScope current(String tenant,String actor,String entity,String store,String currency){
        for(String value:List.of(tenant,actor,entity,store))ContractChecks.id(value);ContractChecks.currency(currency);
        var row=db.one("SELECT s.version FROM mch_store s JOIN mch_entity e ON CAST(e.tenant_no AS BINARY(256))=CAST(s.tenant_no AS BINARY(256)) AND CAST(e.entity_no AS BINARY(256))=CAST(s.entity_no AS BINARY(256)) WHERE s.tenant_no=? AND s.store_no=? AND s.entity_no=? AND s.accepting_orders=1 AND s.deleted=0 AND e.status='ACTIVE' AND e.deleted=0",tenant,store,entity);
        if(row==null)throw BizException.of(ErrorCode.NOT_FOUND);
        if(db.one("SELECT binding_no FROM mch_chain_store WHERE tenant_no=? AND store_no=? AND status='PREPARING' AND deleted=0 LIMIT 1",tenant,store)!=null)throw BizException.of(ErrorCode.CONFLICT);
        var binding=db.one("SELECT * FROM mch_chain_store WHERE tenant_no=? AND store_no=? AND status='ACTIVE' AND deleted=0",tenant,store);
        if(binding==null)return new StoredValueWallets.ExecutionScope(tenant,actor,null,entity,store,num(row,"version"),null,null,-1,currency);
        // 储值的「品牌」范围就是连锁（迁移令连锁号 = 原品牌号）
        var chain=db.one("SELECT c.management_no,c.version FROM mch_chain c JOIN mch_group m ON CAST(m.tenant_no AS BINARY(256))=CAST(c.tenant_no AS BINARY(256)) AND CAST(m.management_no AS BINARY(256))=CAST(c.management_no AS BINARY(256)) WHERE c.tenant_no=? AND c.chain_no=? AND c.status='ACTIVE' AND c.deleted=0 AND m.status='ACTIVE' AND m.deleted=0",tenant,str(binding,"chain_no"));
        var now=Instant.now();var from=instant(binding.get("effective_from"));var to=instant(binding.get("effective_to"));
        if(chain==null||from==null||now.isBefore(from)||to!=null&&!now.isBefore(to))throw BizException.of(ErrorCode.CONFLICT);
        return new StoredValueWallets.ExecutionScope(tenant,actor,str(chain,"management_no"),entity,store,num(row,"version"),str(binding,"chain_no"),str(binding,"binding_no"),num(binding,"scope_revision"),currency,num(chain,"version"),2);
    }
}
