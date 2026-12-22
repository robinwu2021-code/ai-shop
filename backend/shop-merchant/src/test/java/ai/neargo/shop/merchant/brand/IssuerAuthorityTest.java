package ai.neargo.shop.merchant.brand;

import ai.neargo.shop.merchant.brand.impl.IssuerAuthorityServiceImpl;
import ai.neargo.shop.merchant.brand.impl.PaymentMerchantScopeServiceImpl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.storedvalue.StoredValueIssuers.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static ai.neargo.shop.merchant.brand.ManagementModels.*;
import static org.assertj.core.api.Assertions.*;

class IssuerAuthorityTest {
    @Test void inactiveBrandRemainsReadableButAllConfigurationWritesStayBlocked() throws Exception {
        var f=new BrandFixture();String m=f.no(f.space(),"managementNo");
        String b=f.chainNo(m,"只读连锁");
        var service=new IssuerAuthorityServiceImpl(f.repo,f.scopes,new PaymentMerchantScopeServiceImpl(f.repo,f.scopes,f.collecting));
        f.jdbc.update("UPDATE mch_chain SET status='INACTIVE' WHERE chain_no=?",b);
        assertThat(service.readScope(f.owner,m,"BRAND",b).scopeNo()).isEqualTo(b);
        assertThatThrownBy(()->service.configurationLookup(f.owner,m,"BRAND",b)).isInstanceOfSatisfying(BizException.class,e->assertThat(e.errorCode().code()).isEqualTo(10404));
        assertThatThrownBy(()->service.requireConfigurationWritable(f.owner,m,"BRAND",b)).isInstanceOf(BizException.class);
        assertThatThrownBy(()->service.settlementCandidates(f.owner,m,"BRAND",b)).isInstanceOf(BizException.class);
        assertThatThrownBy(()->service.readScope(f.other,m,"BRAND",b)).isInstanceOf(BizException.class);
        assertThatThrownBy(()->service.readScope(new Actor("OTHER",f.owner.actorKey()),m,"BRAND",b)).isInstanceOf(BizException.class);
        f.jdbc.update("UPDATE mch_chain SET deleted=1 WHERE chain_no=?",b);
        assertThatThrownBy(()->service.readScope(f.owner,m,"BRAND",b)).isInstanceOf(BizException.class);
    }

    @Test void preparationUsesLiveStoreOwnerWithoutInventingManagementOrSettlementGrant() throws Exception {
        var f=new BrandFixture();var service=new IssuerAuthorityServiceImpl(f.repo,f.scopes,new PaymentMerchantScopeServiceImpl(f.repo,f.scopes,f.collecting));
        f.jdbc.update("UPDATE mch_store SET version=7 WHERE store_no='S1'");
        var scope=service.storePreparationScope(f.owner,"S1");
        assertThat(scope.entityNo()).isEqualTo("E1");assertThat(scope.storeRevision()).isEqualTo(7);
        assertThat(scope.storeName()).isEqualTo("甲店");assertThat(scope.actorNo()).isEqualTo("MCH:MA1");
        assertThatThrownBy(()->service.storePreparationScope(f.other,"S1")).isInstanceOf(BizException.class);
        assertThatThrownBy(()->service.storePreparationScope(new Actor("OTHER","MCH:MA1"),"S1")).isInstanceOf(BizException.class);
        f.jdbc.update("UPDATE mch_entity SET status='INACTIVE' WHERE entity_no='E1'");
        assertThatThrownBy(()->service.storePreparationScope(f.owner,"S1")).isInstanceOf(BizException.class);
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM mch_group",Long.class)).isZero();
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM mch_grant WHERE grant_kind='PERMISSION'",Long.class)).isZero();
    }

    @Test void storeManagementDoesNotImplicitlyAuthorizeSettlementAndOfflineHasNoFakeMerchant() throws Exception {
        var f=new BrandFixture();String m=f.no(f.space(),"managementNo");
        var service=new IssuerAuthorityServiceImpl(f.repo,f.scopes,new PaymentMerchantScopeServiceImpl(f.repo,f.scopes,f.collecting));
        var offline=new Route(null,"E1","S1","MERCHANT_OFFLINE","OFFLINE");
        var c=new Config("本店发行","E1","STORE_LOCAL","INTERNAL_RECON","PRO_RATA","CNY","Asia/Shanghai",List.of(offline),0);
        f.scopes.grant(f.owner,m,new GrantCommand("MCH:MA1","STORE","S1","sv.issuer.configure",null,null,false,null,false));
        assertThatThrownBy(()->service.configureScope(f.owner,m,"STORE","S1",c)).isInstanceOf(BizException.class);
        f.scopes.grant(f.owner,m,new GrantCommand("MCH:MA1","ENTITY","E1","sv.issuer.settlement.authorize",null,null,false,null,false));
        var authority=service.configureScope(f.owner,m,"STORE","S1",c);
        assertThat(authority.authorizedSettlementEntities()).containsExactly("E1");
        assertThat(authority.authorizedRoutes().getFirst().paymentMerchantNo()).isNull();
        assertThatThrownBy(()->service.configureScope(f.other,m,"STORE","S1",c)).isInstanceOf(BizException.class);
        var wrong=new Config("本店发行","E2","STORE_LOCAL","INTERNAL_RECON","PRO_RATA","CNY","Asia/Shanghai",List.of(offline),0);
        assertThatThrownBy(()->service.configureScope(f.owner,m,"STORE","S1",wrong)).isInstanceOf(BizException.class);
    }

    @Test void explicitOwnerPreparationGrantsSettingsButNeverSettlementOrAnotherOwnersStore() throws Exception {
        var f=new BrandFixture();String m=f.no(f.space(),"managementNo");
        var service=new IssuerAuthorityServiceImpl(f.repo,f.scopes,new PaymentMerchantScopeServiceImpl(f.repo,f.scopes,f.collecting));
        f.scopes.grant(f.owner,m,new GrantCommand(f.owner.actorKey(),"STORE","S1","store.read",null,null,false,null,false));
        f.scopes.grant(f.owner,m,new GrantCommand(f.owner.actorKey(),"ENTITY","E1","entity.read",null,null,false,null,false));
        assertThat(f.scopes.can(f.owner,m,"STORE","S1","sv.issuer.configure")).isFalse();
        assertThatThrownBy(()->service.prepareSettings(f.other,m,"S1")).isInstanceOf(BizException.class);
        service.prepareSettings(f.owner,m,"S1");service.prepareSettings(f.owner,m,"S1");
        assertThat(f.scopes.can(f.owner,m,"STORE","S1","sv.issuer.read")).isTrue();
        assertThat(f.scopes.can(f.owner,m,"STORE","S1","sv.issuer.configure")).isTrue();
        assertThat(f.scopes.can(f.owner,m,"ENTITY","E1","sv.issuer.settlement.authorize")).isFalse();
        var candidates=service.settlementCandidates(f.owner,m,"STORE","S1");
        assertThat(candidates).hasSize(1);assertThat(candidates.getFirst()).containsEntry("entityNo","E1").containsEntry("accepted",false).containsEntry("canAccept",true);
        f.scopes.grant(f.owner,m,new GrantCommand(f.owner.actorKey(),"ENTITY","E1","sv.issuer.settlement.authorize",null,null,false,null,false));
        assertThat(service.settlementCandidates(f.owner,m,"STORE","S1").getFirst()).containsEntry("accepted",true).containsEntry("canAccept",false);
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM mch_grant WHERE grant_kind='PERMISSION' AND resource_type='STORE' AND permission_code LIKE 'sv.issuer.%'",Long.class)).isEqualTo(2);
    }
}
