package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.service.StoreCreationAccessService;
import ai.neargo.shop.merchant.service.StoreOpeningService;
import ai.neargo.shop.merchant.service.StoreOperationalReviewService;
import ai.neargo.shop.merchant.service.StoreAdminService;
import ai.neargo.shop.spi.user.MerchantAdminPort;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StoreOpeningServiceImpl implements StoreOpeningService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final MerchantAdminPort merchants;
    private final StoreAdminService stores;
    private final StoreCreationAccessService access;
    public StoreOpeningServiceImpl(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc, ObjectMapper json, MerchantAdminPort merchants,
                                   StoreAdminService stores, StoreCreationAccessService access) {
        this.jdbc=jdbc; this.json=json; this.merchants=merchants; this.stores=stores; this.access=access;
    }
    private StoreOperationalReviewService reviews;
    private boolean planConfirmation;
    /**
     * 台湾 P0 S1a（T18）：能力位 planConfirmation 打开时，新店建好即送开通审核（PENDING_OPEN + PENDING），
     * 由方案订单（含 0 元方案）履约时 activatePaid 开通。关闭时与旧行为一致：新店直接 ACTIVE。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPlanConfirmation(StoreOperationalReviewService reviews,
            @org.springframework.beans.factory.annotation.Value("${shop.capabilities.plan-confirmation:false}") boolean enabled) {
        this.reviews=reviews; this.planConfirmation=enabled;
    }
    private static String actor(LoginUser user) { return user.subjectKind().name()+":"+user.userNo(); }
    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public Receipt open(LoginUser user, String requestNo, String entityNo, String sourceStoreNo,
                        MerchantAdminPort.QuickStartCommand command, Contact contact) {
        if(sourceStoreNo!=null && sourceStoreNo.isBlank()) sourceStoreNo=null;
        // A request without contact keeps the digest it had before phone/hours existed
        String digest=Digests.sha256Hex(json.writeValueAsString(new Intent(entityNo,sourceStoreNo,command,contact.empty()?null:contact)));
        jdbc.update("INSERT IGNORE INTO mch_store_opening_request(tenant_no,actor_key,request_no,intent_hash,created_at) VALUES(?,?,?,?,?)",
            user.tenantNo(),actor(user),requestNo,digest,System.currentTimeMillis());
        var rows=jdbc.query("SELECT intent_hash,entity_no,store_no FROM mch_store_opening_request WHERE tenant_no=? AND actor_key=? AND request_no=? FOR UPDATE",
            (rs,n)->new String[]{rs.getString(1),rs.getString(2),rs.getString(3)},user.tenantNo(),actor(user),requestNo);
        var row=rows.getFirst();
        if(!digest.equals(row[0])) throw BizException.of(ErrorCode.CONFLICT);
        if(row[2]!=null) return new Receipt(requestNo,row[1],row[2],"COMPLETED");
        var choices=access.access(user);
        String createdEntity, createdStore;
        boolean newlyCreated = true;
        if(entityNo==null) {
            if(!choices.canQuickStart() && !choices.canResumeQuickStart()) throw BizException.of(ErrorCode.FORBIDDEN);
            var outcome = merchants.quickStartForOpening(command);
            newlyCreated = outcome.created();
            if (!newlyCreated && !command.storeName().trim().equals(outcome.storeName())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            var result = outcome.store();
            createdEntity=result.entityNo(); createdStore=result.storeNo();
        } else {
            // Without sourceStoreNo the entity's own source store applies; with it, it must be that store
            String wanted=sourceStoreNo;
            var source=choices.sources().stream().filter(s->entityNo.equals(s.entityNo()) && (wanted==null || wanted.equals(s.storeNo()))).findFirst()
                .orElseThrow(()->BizException.of(ErrorCode.FORBIDDEN));
            if(!source.market().equals(command.market())) throw BizException.of(ErrorCode.BAD_REQUEST);
            var result=stores.create(entityNo,new StoreAdminService.CreateCommand(command.storeName(),command.address(),command.businessTypeCode(),requestNo,null));
            createdEntity=entityNo; createdStore=result.storeNo();
            int updated=jdbc.update("UPDATE mch_store SET address_detail=?,industry_code=?,sub_industry_code=?,industry_text=?,sub_industry_text=?,lat_e6=?,lng_e6=?,coord_sys=? WHERE tenant_no=? AND entity_no=? AND store_no=? AND deleted=0",
                command.addressDetail(),command.industryCode(),command.subIndustryCode(),command.industryText(),command.subIndustryText(),
                command.latE6(),command.lngE6(),command.coordSys(),user.tenantNo(),createdEntity,createdStore);
            if(updated!=1) throw BizException.of(ErrorCode.CONFLICT);
        }
        if(createdStore==null) throw BizException.of(ErrorCode.CONFLICT);
        if(newlyCreated && planConfirmation && reviews!=null && "STORE_V1".equals(jdbc.query("SELECT commerce_model FROM mch_store WHERE tenant_no=? AND store_no=? AND deleted=0",
                (rs,n)->rs.getString(1),user.tenantNo(),createdStore).stream().findFirst().orElse(null)))
            reviews.submitCreated(createdEntity,createdStore);
        if(newlyCreated && !contact.empty()) jdbc.update("UPDATE mch_store SET contact_phone=?,open_hours=? WHERE tenant_no=? AND store_no=? AND deleted=0",
            contact.phone(),contact.hours(),user.tenantNo(),createdStore);
        jdbc.update("UPDATE mch_store_opening_request SET entity_no=?,store_no=? WHERE tenant_no=? AND actor_key=? AND request_no=?",
            createdEntity,createdStore,user.tenantNo(),actor(user),requestNo);
        return new Receipt(requestNo,createdEntity,createdStore,"COMPLETED");
    }
    private record Intent(String entityNo,String sourceStoreNo,MerchantAdminPort.QuickStartCommand fields,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Contact contact) {}
    @Override
    public Receipt find(LoginUser user,String requestNo) {
        var result=jdbc.query("SELECT entity_no,store_no FROM mch_store_opening_request WHERE tenant_no=? AND actor_key=? AND request_no=? AND store_no IS NOT NULL",
            (rs,n)->new Receipt(requestNo,rs.getString(1),rs.getString(2),"COMPLETED"),user.tenantNo(),actor(user),requestNo);
        if(result.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        return result.getFirst();
    }

}
