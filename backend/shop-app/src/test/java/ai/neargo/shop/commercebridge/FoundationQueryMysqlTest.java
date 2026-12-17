package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.shop.auth.*;
import ai.neargo.shop.common.ApiResponseWrapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.*;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.EntityPlanMapper;
import ai.neargo.shop.merchant.plan.mapper.PlanMappers.PlanDefMapper;
import ai.neargo.shop.merchant.port.MerchantPortImpl;
import ai.neargo.shop.merchant.service.*;
import ai.neargo.shop.merchant.service.impl.MerchantServiceImpl;
import ai.neargo.shop.platform.OpsService;
import ai.neargo.shop.spi.notify.OpsAlertPort;
import ai.neargo.shop.spi.user.MerchantAdminPort;
import ai.neargo.shop.user.service.AuthService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;

import tools.jackson.databind.*;

import java.util.*;
import java.util.function.Supplier;

@EnabledIfEnvironmentVariable(
        named = "COMMERCE_MYSQL_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:.*")
class FoundationQueryMysqlTest {
    private final ObjectMapper json = new ObjectMapper();

    private JsonNode ok(MockMvc mvc, MockHttpServletRequestBuilder req, String bearer)
            throws Exception {
        var body =
                mvc.perform(req.header("Authorization", bearer))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(0))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return json.readTree(body).get("data");
    }

    /** Opens a store on demand and answers its context as the mall does: its own plan data on top of the host's member. */
    private FakePlatstore mall(Set<String> opened) {
        var mall = new FakePlatstore();
        mall.on("queries/business-types", call -> data("types"));
        mall.on("queries/plans", call -> data("plans"));
        mall.on("queries/store-context", call -> {
            var member = call.body().get("member");
            var store = call.body().at("/store/storeNo").asString();
            if (!opened.contains(store)) throw new FakePlatstore.Refusal(409, "SUBSCRIPTION_MISSING");
            var answer = (tools.jackson.databind.node.ObjectNode) data("context");
            answer.put("storeNo", store);
            answer.set("entityNo", member.at("/store/merchantNo"));
            for (var field : List.of("storeStatus", "entityStatus", "owner", "roles", "canProcure"))
                answer.set(field, member.get(field));
            return answer;
        });
        return mall;
    }

    private void open(FakePlatstore mall, Set<String> opened, String store) {
        mall.on("stores/" + store + "/provision", call -> {
            assertEquals("RETAIL", call.body().get("businessTypeCode").asString());
            assertEquals("CNY", call.body().get("currency").asString());
            assertEquals(List.of("platstore:store:provision"), call.caller().points());
            assertEquals(store, call.caller().store());
            assertNotNull(call.caller().entity());
            return opened.add(store);
        });
    }

    private static JsonNode data(String example) {
        try {
            return FoundationHttpExamples.example(example).at("/response/data");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void storeCreatedWhileTheMallIsDownOpensThereOnFirstReadAndKeepsWorkingThroughLaterOutages() throws Exception {
        try (var f = new AccessMysqlFixture(java.time.Clock.systemUTC());
                var web = new AnnotationConfigWebApplicationContext();
                var services = new AnnotationConfigApplicationContext()) {
            var opened = new HashSet<String>();
            var mall = mall(opened);
            // 新老板 N 是商家全局登录人（会话主体与开店市场都读 mch_login）
            f.jdbc.update(
                    "insert into mch_login(login_no,origin,status,market) values ('N','SIGNUP','ACTIVE','CN')");
            var authority = new HostStoreCreationAuthority(f.ds, mock(ai.neargo.shop.auth.PermChecker.class));
            var creation = new MerchantStoreCreation(true, Optional.of(authority), Optional.of(mall.stores(f.ds)));
            var entities = f.mybatis.getMapper(MchEntityMapper.class);
            var stores = f.mybatis.getMapper(MchStoreMapper.class);
            var port =
                    new MerchantPortImpl(
                            creation,
                            entities,
                            null,
                            null,
                            null,
                            null,
                            f.mybatis.getMapper(MchAccountMapper.class),
                            stores,
                            null,
                            null,
                            null,
                            null,
                            null,
                            new ai.neargo.shop.merchant.plan.impl.EntityPlanProvisionerImpl(
                                    f.mybatis.getMapper(EntityPlanMapper.class),
                                    f.mybatis.getMapper(PlanDefMapper.class)),
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            (ai.neargo.shop.merchant.service.PayMerchantMirror) entityNo -> {},
                            new org.springframework.beans.factory.support.StaticListableBeanFactory()
                                    .getBeanProvider(ai.neargo.shop.spi.pay.PayMerchantReadSwitch.class),
                            new org.springframework.beans.factory.support.StaticListableBeanFactory()
                                    .getBeanProvider(ai.neargo.shop.spi.pay.PayMerchantQueryPort.class));
            services.registerBean(MerchantPortImpl.class, () -> port);
            BizFoundationAccessMysqlTest.registerApplication(
                    f, services, port, mock(OpsAlertPort.class));
            services.refresh();
            web.register(
                    ApiResponseWrapper.class,
                    ai.neargo.shop.portal.biz.BizFoundationController.class);
            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/migration/V673__store_opening_receipts.sql")).execute(f.ds);
            var openingAccess=mock(StoreCreationAccessService.class);
            when(openingAccess.access(any())).thenReturn(new StoreCreationAccessService.Access(true,false,List.of()));
            var openingImpl=new ai.neargo.shop.merchant.service.impl.StoreOpeningServiceImpl(
                f.jdbc,new tools.jackson.databind.ObjectMapper(),services.getBean(MerchantAdminPort.class),mock(StoreAdminService.class),openingAccess);
            var openingTx=new org.springframework.transaction.support.TransactionTemplate(f.manager);
            StoreOpeningService openingService=new StoreOpeningService() {
                public Receipt open(LoginUser user,String requestNo,String entity,String anchor,MerchantAdminPort.QuickStartCommand cmd,
                                    Contact contact) {
                    return openingTx.execute(status->openingImpl.open(user,requestNo,entity,anchor,cmd,contact));
                }
                public Receipt find(LoginUser user,String requestNo) {return openingImpl.find(user,requestNo);}
            };
            var accountMarkets = mock(AuthService.class);
            when(accountMarkets.accountMarket("N")).thenReturn("CN");
            var mvc =
                    CommerceAccessSecurityFlowTest.merchantMvc(
                            f,
                            web,
                            true,
                            Map.of(
                                    StoreOpeningService.class, openingService,
                                    AuthService.class,
                                    accountMarkets,
                                    MerchantAdminPort.class,
                                    services.getBean(MerchantAdminPort.class),
                                    FakePlatstore.class,
                                    mall,
                                    OpsService.class,
                                    services.getBean(OpsService.class),
                                    MerchantService.class,
                                    new MerchantServiceImpl(entities, null, json, stores, null)));
            String bearer =
                    "Bearer "
                            + f.store.issue(
                                    TokenStore.SessionData.of(
                                            LoginUser.merchantByUser("N", "new")));
            // A mall that has not answered since the start does not stop a merchant from opening a store.
            mall.down = true;
            assertEquals("RETAIL", ok(mvc, get("/biz/business-types"), bearer).at("/0/businessTypeCode").asText());
            mall.down = false;
            assertEquals(data("types"), ok(mvc, get("/biz/business-types"), bearer));
            assertEquals(data("plans"), ok(mvc, get("/biz/business-types/RETAIL/plans"), bearer));

            // Outage while the merchant is opening the store: types come from memory, the store is created.
            mall.down = true;
            assertEquals(data("types"), ok(mvc, get("/biz/business-types"), bearer));
            unavailable(mvc, get("/biz/business-types/RETAIL/plans"), bearer);
            Supplier<MockHttpServletRequestBuilder> create = () -> post("/biz/merchant/store-openings").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"requestNo\":\"OPEN-HTTP-1\",\"fields\":{\"storeName\":\"Example\",\"businessTypeCode\":\"RETAIL\"}}");
            var profile = ok(mvc, create.get(), bearer);
            String store = profile.get("storeNo").asText(), entity = profile.get("entityNo").asText();
            assertEquals(store, ok(mvc, create.get(), bearer).get("storeNo").asText());
            var scope = "/biz/stores/" + store;
            Supplier<MockHttpServletRequestBuilder> context =
                    () -> get("/biz/store/context").param("storeNo", store).header("X-Store-No", store);
            var waiting = ok(mvc, context.get(), bearer);
            assertEquals("ACTIVE", waiting.get("storeStatus").asText());
            assertTrue(waiting.get("subscription").isNull());
            assertTrue(waiting.at("/entitlements/items").isEmpty());
            unavailable(mvc, get(scope + "/subscription").header("X-Store-No", store), bearer);

            // The first read after recovery opens the store in the mall, once.
            mall.down = false;
            open(mall, opened, store);
            var ctx = ok(mvc, context.get(), bearer);
            FoundationHttpExamples.data("context", ctx);
            assertEquals("PENDING_LICENSE", ctx.get("entityStatus").asText());
            assertEquals("FREE-v", ctx.at("/subscription/free/planVersionNo").asText());
            // 能力位（台湾 P0 S1a + 发票 P1 S8）：固定结构；本装配未配 shop.capabilities.* → 全关
            var caps = ctx.get("capabilities");
            assertEquals(Set.of("onboardingV2", "planConfirmation", "invoiceUsage", "invoiceEligible"),
                    Set.copyOf(caps.propertyNames()));
            assertFalse(caps.get("onboardingV2").asBoolean());
            assertTrue(caps.get("invoiceUsage").isNull());
            assertTrue(caps.get("invoiceEligible").asBoolean());
            // 旧路径（pocket 切换前的弃用别名，10-pocket接口对照表）
            ok(mvc, get(scope + "/context").header("X-Store-No", store), bearer);
            FoundationHttpExamples.data("subscription",
                    ok(mvc, get(scope + "/subscription").header("X-Store-No", store), bearer));
            FoundationHttpExamples.data("entitlements",
                    ok(mvc, get(scope + "/entitlements").header("X-Store-No", store), bearer));
            assertEquals(1, mall.count("stores/" + store + "/provision"));

            // Staff: the host decides who they are, the mall only echoes it.
            f.jdbc.update("insert into mch_account(mch_account_no,entity_no,display_name,created_at,updated_at)"
                    + " values ('worker',?,'worker',now(),now())", entity);
            new ai.neargo.shop.merchant.service.impl.StoreRoleGrants(f.jdbc).grant(store, "worker", "VIEWER", "test");
            f.jdbc.update("insert into mch_role(entity_no,role_code,name,perms,created_at,updated_at)"
                    + " values (?,'VIEWER','viewer','[]',now(),now())", entity);
            String worker = "Bearer "
                    + f.store.issue(TokenStore.SessionData.of(LoginUser.merchant("worker", "worker")));
            var staff = ok(mvc, context.get(), worker);
            assertFalse(staff.get("canProcure").asBoolean());
            assertEquals("VIEWER", staff.at("/roles/0").asText());
            long asked = mall.count("queries/store-context");
            for (var request : List.of(
                    get("/biz/store/context").param("storeNo", store),
                    get(scope + "/subscription").header("X-Store-No", "S"),
                    get(scope + "/entitlements").header("X-Store-No", store).param("entityNo", "M"),
                    get("/biz/store/context").header("X-Store-No", "S")))
                mvc.perform(request.header("Authorization", worker)).andExpect(status().isForbidden());
            assertEquals(asked, mall.count("queries/store-context"), "a refused person never reaches the mall");

            // A later outage: rights the mall already activated here still open the store.
            new ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore(f.ds).applyAll(
                    new StoreRef("MAIN", store), List.of(new ai.neargo.commerce.persistence.platform
                            .JdbcPlatformEndGrantStore.Task("task", new ai.neargo.commerce.persistence.platform
                                    .JdbcPlatformEndGrantStore.Change(store, "END_BIZ_APP", "BIZ_APP", "biz-app", "op",
                                            f.clock.millis(), 1, "U", "TEST", Set.of(),
                                            List.of(new ai.neargo.commerce.api.subscription.AccessSegment("free",
                                                    "END_BIZ_APP", f.clock.instant().minusSeconds(1), null))))));
            mall.down = true;
            var offline = ok(mvc, context.get(), worker);
            assertTrue(offline.get("subscription").isNull());
            assertEquals("ACTIVE", offline.at("/entitlements/items/0/commercialStatus").asText());
            assertEquals("END_BIZ_APP", offline.at("/entitlements/items/0/entitlementCode").asText());
            ok(mvc, get(scope + "/entitlements").header("X-Store-No", store), worker);
            mall.down = false;
            // Neither does a mall that answers, but with its own error or with something unreadable.
            mall.on("queries/store-context", call -> { throw new FakePlatstore.Refusal(409, "MALL_WRITER_CHANGED"); });
            assertTrue(ok(mvc, context.get(), worker).get("subscription").isNull());
            mall.on("queries/store-context", call -> List.of("unreadable"));
            assertTrue(ok(mvc, context.get(), worker).get("subscription").isNull());
            open(mall, opened, store);
            ok(mvc, context.get(), worker);
            var rights = mall.calls.getLast().body().get("grants");
            assertEquals("BIZ_APP", rights.at("/states/END_BIZ_APP/endCode").asString());
            assertEquals(1, rights.at("/activated/END_BIZ_APP").size());

            new ai.neargo.shop.merchant.service.impl.StoreRoleGrants(f.jdbc).revoke(store, "worker", "VIEWER", "test");
            mvc.perform(context.get().header("Authorization", worker)).andExpect(status().isForbidden());
        }
    }

    private static void unavailable(MockMvc mvc, MockHttpServletRequestBuilder request, String bearer) throws Exception {
        mvc.perform(request.header("Authorization", bearer)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.msg").value("CHECK_UNAVAILABLE"));
    }

    @Test
    void legacyStoreHasNoSubscriptionAndNeverAsksTheMall() throws Exception {
        try (var f = new AccessMysqlFixture(); var web = new AnnotationConfigWebApplicationContext()) {
            var mall = mall(new HashSet<>());
            web.register(ApiResponseWrapper.class, ai.neargo.shop.portal.biz.BizFoundationController.class);
            var mvc = CommerceAccessSecurityFlowTest.merchantMvc(f, web, true, Map.of(FakePlatstore.class, mall));
            var bearer = "Bearer "
                    + f.store.issue(TokenStore.SessionData.of(LoginUser.merchantByUser("U", "owner")));
            mvc.perform(get("/biz/business-types").header("Authorization", bearer).param("entityNo", "other"))
                    .andExpect(status().isForbidden());
            f.jdbc.update("update mch_store set commerce_model='LEGACY',business_type_code=null where store_no='S'");
            mvc.perform(get("/biz/stores/S/subscription").header("Authorization", bearer).header("X-Store-No", "S"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.commerceModel").value("LEGACY"))
                    .andExpect(jsonPath("$.data.free").doesNotExist());
            mvc.perform(get("/biz/stores/S/subscription").header("Authorization", bearer))
                    .andExpect(status().isForbidden());
            assertTrue(mall.calls.isEmpty());
        }
    }

    @Test
    void singleEndUsesItsExistingTimeAndProofWireTypes() throws Exception {
        try (var f = new AccessMysqlFixture();
                var web = new AnnotationConfigWebApplicationContext()) {
            f.grantFree(1);
            web.register(ApiResponseWrapper.class);
            var mvc = CommerceAccessSecurityFlowTest.merchantMvc(f, web, true);
            var bearer =
                    "Bearer "
                            + f.store.issue(
                                    TokenStore.SessionData.of(
                                            LoginUser.merchantByUser("U", "owner")));
            var result =
                    ok(
                            mvc,
                            get("/biz/stores/S/end-access")
                                    .header("X-Store-No", "S")
                                    .param("endCode", "BIZ_APP")
                                    .param("clientId", "biz-app"),
                            bearer);
            assertEquals(FoundationHttpExamples.example("endAccess").at("/response/data"), result);
            assertEquals("ALLOWED", result.get("status").asText());
            var proof =
                    ok(
                            mvc,
                            post("/biz/stores/S/end-sessions")
                                    .header("X-Store-No", "S")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"endCode\":\"BIZ_APP\",\"clientId\":\"biz-app\"}"),
                            bearer);
            assertTrue(proof.get("expiresAt").isString());
            assertFalse(proof.get("value").asText().isBlank());
        }
    }
}
