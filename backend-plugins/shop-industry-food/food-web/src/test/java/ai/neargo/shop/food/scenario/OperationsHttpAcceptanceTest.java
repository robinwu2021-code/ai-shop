package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.*;
import ai.neargo.shop.auth.store.MemoryTokenStore;
import ai.neargo.shop.common.*;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.api.FoodStaffNames;
import ai.neargo.shop.food.api.biz.*;
import ai.neargo.shop.food.api.ops.OpsFoodSupportController;
import ai.neargo.shop.food.dto.BusinessCloseContracts.*;
import ai.neargo.shop.food.dto.BusinessOperationsContracts.*;
import ai.neargo.shop.food.dto.FoodSupportContracts.ReadinessVO;
import ai.neargo.shop.food.service.*;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.*;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Public HTTP/security/serialization contracts. Owners are mocks; this is not a DB end-to-end test. */
class OperationsHttpAcceptanceTest {
    final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(Host.class).withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api,ops");

    @Test void opsReadsReadinessCasesAndOriginalSourceThroughAuthenticatedHttp() {
        runner.run(c -> {
            var service = c.getBean(FoodSupportService.class);
            when(service.readiness()).thenReturn(new ReadinessVO("standalone", false, true, "v1", List.of("PAY"), Map.of("facts", 1)));
            var source = new Source("BATCH", "B1");
            when(service.cases("E", "A", "OPEN")).thenReturn(List.of(new CaseVO("CASE1",source,"owner","OPEN","hash",null,3)));
            when(service.evidence("E","A",source)).thenReturn(new Evidence(source,"UNKNOWN",9,"hash",false,"owner"));
            var mvc = mvc(c); String token = ops(c,true);
            mvc.perform(get("/ops/x/food/support/readiness").header("Authorization",token).param("entityNo","E").param("storeNo","A"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data.ready").value(false))
                    .andExpect(jsonPath("$.data.missingCapabilities[0]").value("PAY"));
            mvc.perform(get("/ops/x/food/support/cases").header("Authorization",token).param("entityNo","E").param("storeNo","A").param("status","OPEN"))
                    .andExpect(jsonPath("$.data[0].caseNo").value("CASE1")).andExpect(jsonPath("$.data[0].version").value(3));
            mvc.perform(get("/ops/x/food/support/source").header("Authorization",token).param("entityNo","E").param("storeNo","A").param("kind","BATCH").param("sourceNo","B1"))
                    .andExpect(jsonPath("$.data.status").value("UNKNOWN")).andExpect(jsonPath("$.data.source.sourceNo").value("B1"));
            verify(service).cases("E","A","OPEN"); verify(service).evidence("E","A",source);
        });
    }

    @Test void opsRejectsMissingPermissionForeignMerchantForeignStoreAndMissingSource() {
        runner.run(c -> {
            var mvc = mvc(c); String token = ops(c,true);
            mvc.perform(get("/ops/x/food/support/cases").header("Authorization",ops(c,false)).param("entityNo","E").param("storeNo","A"))
                    .andExpect(jsonPath("$.code").value(10403));
            mvc.perform(get("/ops/x/food/support/cases").header("Authorization",token).param("entityNo","FOREIGN").param("storeNo","A"))
                    .andExpect(jsonPath("$.code").value(10403));
            mvc.perform(get("/ops/x/food/support/readiness").header("Authorization",token).param("entityNo","E").param("storeNo","B"))
                    .andExpect(jsonPath("$.code").value(10403));
            mvc.perform(get("/ops/x/food/support/source").header("Authorization",token).param("entityNo","E").param("storeNo","A").param("kind","BATCH"))
                    .andExpect(jsonPath("$.code").value(10400));
            mvc.perform(get("/ops/x/food/support/cases").header("Authorization",token(c,LoginUser.consumer("buyer","buyer"))).param("entityNo","E").param("storeNo","A"))
                    .andExpect(status().isUnauthorized());
            String unsupported=token(c,LoginUser.operator("limited","limited",List.of(),List.of(Perms.MERCHANT_READ),DataScopeSpec.of(ScopeDim.COMMUNITY,Set.of("COMMUNITY"))));
            mvc.perform(get("/ops/x/food/support/cases").header("Authorization",unsupported).param("entityNo","E").param("storeNo","A"))
                    .andExpect(jsonPath("$.code").value(10403));
            verifyNoInteractions(c.getBean(FoodSupportService.class));
        });
    }

    @Test void monthOfDaysTellsWhichAreClosedAndByWhom() {
        runner.run(c -> {
            var asked=new DaysReq(LocalDate.of(2026,12,1),LocalDate.of(2026,12,31));
            var at=LocalDateTime.of(2026,12,2,1,0);
            when(c.getBean(BusinessCloseService.class).closings("E","A","staff",asked)).thenReturn(List.of(
                    new DayClosing(LocalDate.of(2026,12,1),"CLOSED",List.of(new CurrencyClose("TWD",true,"CL1",at,"boss",null))),
                    new DayClosing(LocalDate.of(2026,12,2),"OPEN",List.of())));
            when(c.getBean(MerchantQueryPort.class).staffDisplayNames("E",Set.of("boss"))).thenReturn(Map.of("boss","王小明"));
            mvc(c).perform(post("/biz/x/food/business-day/list").header("Authorization",biz(c,"staff"))
                            .contentType("application/json").content("{\"from\":\"2026-12-01\",\"to\":\"2026-12-31\"}"))
                    .andExpect(jsonPath("$.data[0].signed[0].signedByName").value("王小明"))
                    .andExpect(jsonPath("$.data[1].dayStatus").value("OPEN")).andExpect(jsonPath("$.data[1].signed").isEmpty());
            mvc(c).perform(post("/biz/x/food/business-day/list").header("Authorization",biz(c,"staff"))
                            .contentType("application/json").content("{\"from\":\"2026-12-01\"}"))
                    .andExpect(jsonPath("$.code").value(10400));
        });
    }

    /** 老板没填姓名显示「店主」，填了显示姓名；员工没填的照旧只有编号 */
    @Test void ownerWithoutANameIsShownAsTheOwner() {
        runner.run(c -> {
            var merchants=c.getBean(MerchantQueryPort.class); var names=c.getBean(FoodStaffNames.class);
            when(c.getBean(MerchantStaffPort.class).staffUserNos("E",Set.of())).thenReturn(List.of("boss"));
            when(merchants.staffDisplayNames("E",Set.of("boss","staff"))).thenReturn(Map.of());
            assertThat(names.of("E",List.of("boss","staff")))
                    .isEqualTo(Map.of("boss",Messages.get("auth.identity.role.owner")));
            when(merchants.staffDisplayNames("E",Set.of("boss","staff"))).thenReturn(Map.of("boss","王小明"));
            assertThat(names.of("E",List.of("boss","staff")))
                    .isEqualTo(Map.of("boss","王小明"));
        });
    }

    /** 记录里存的是老板的员工号，也认得出是店主 */
    @Test void ownerIsRecognisedByTheirStaffNumberToo() {
        runner.run(c -> {
            when(c.getBean(MerchantStaffPort.class).staffUserNos("E",Set.of())).thenReturn(List.of("boss"));
            when(c.getBean(StaffOperatorPort.class).staffNo("E","boss",false)).thenReturn("SF1");
            assertThat(c.getBean(FoodStaffNames.class).of("E",List.of("SF1","staff")))
                    .isEqualTo(Map.of("SF1",Messages.get("auth.identity.role.owner")));
        });
    }

    @Test void closeSignAndCarryCommandsPreserveTrustedActorOriginalHashAndVersion() {
        runner.run(c -> {
            var owner = c.getBean(BusinessCloseService.class); String hash = "a".repeat(64);
            when(owner.sign("E","A","staff",new SignReq("CL1",hash,null),"sign-key"))
                    .thenReturn(new CloseVO("CL1","D1","CNY",1,"SIGNED",hash,null,"former","staff",LocalDateTime.of(2026,10,25,10,0),null,4,null,null));
            when(c.getBean(MerchantQueryPort.class).staffDisplayNames("E",Set.of("former","staff"))).thenReturn(Map.of("staff","王小明"));
            when(owner.proposeCarry(eq("E"),eq("A"),eq("staff"),eq("CL1"),eq("EX1"),any(),eq("carry-key")))
                    .thenReturn(new ExceptionVO("EX1","CL1","SYNC","B1","PROPOSED","owner","D2","retry tomorrow","staff",null,null,null,5,null,null,null));
            when(c.getBean(StoreStaffPort.class).staffWith("E","A",BizPerms.ORDER_VIEW)).thenReturn(List.of(new StoreStaffPort.StoreStaff("owner",null)));
            mvc(c).perform(post("/biz/x/food/business-day/close/confirm").header("Authorization",biz(c,"staff")).header("Idempotency-Key","sign-key")
                            .contentType("application/json").content("{\"closeNo\":\"CL1\",\"snapshotHash\":\""+hash+"\"}"))
                    .andExpect(jsonPath("$.data.snapshotHash").value(hash)).andExpect(jsonPath("$.data.signedBy").value("staff"))
                    .andExpect(jsonPath("$.data.signedByName").value("王小明"))
                    .andExpect(jsonPath("$.data.previewedBy").value("former")).andExpect(jsonPath("$.data.previewedByName").doesNotExist());
            mvc(c).perform(post("/biz/x/food/business-day/carry/create").header("Authorization",biz(c,"staff")).header("Idempotency-Key","carry-key")
                            .contentType("application/json").content("{\"closeNo\":\"CL1\",\"exceptionNo\":\"EX1\",\"version\":4,\"ownerNo\":\"owner\",\"nextDayNo\":\"D2\",\"reason\":\"retry tomorrow\"}"))
                    .andExpect(jsonPath("$.data.kind").value("SYNC")).andExpect(jsonPath("$.data.status").value("PROPOSED"));
            verify(owner).proposeCarry("E","A","staff","CL1","EX1",new ProposeCarryReq(4L,"owner","D2","retry tomorrow"),"carry-key");
            when(owner.approveCarry("E","A","reviewer","CL1","EX1",new ApproveCarryReq(5L),"approve-key"))
                    .thenReturn(new ExceptionVO("EX1","CL1","SYNC","B1","CARRIED","owner","D2","retry tomorrow","staff","reviewer",LocalDateTime.of(2026,10,25,11,0),"approval",6,null,null,null));
            mvc(c).perform(post("/biz/x/food/business-day/carry/approve").header("Authorization",biz(c,"reviewer")).header("Idempotency-Key","approve-key")
                            .contentType("application/json").content("{\"closeNo\":\"CL1\",\"exceptionNo\":\"EX1\",\"version\":5}"))
                    .andExpect(jsonPath("$.data.status").value("CARRIED")).andExpect(jsonPath("$.data.approvedBy").value("reviewer"));
            verify(owner).approveCarry("E","A","reviewer","CL1","EX1",new ApproveCarryReq(5L),"approve-key");
        });
    }

    @Test void closeRejectsInvalidHashMissingKeyRoleAndStoreBeforeOwner() {
        runner.run(c -> {
            var mvc = mvc(c); String body = "{\"closeNo\":\"CL1\",\"snapshotHash\":\""+"a".repeat(64)+"\"}";
            mvc.perform(post("/biz/x/food/business-day/close/confirm").header("Authorization",biz(c,"staff")).header("Idempotency-Key","key").contentType("application/json").content(body.replace("a".repeat(64),"bad")))
                    .andExpect(jsonPath("$.code").value(10400));
            mvc.perform(post("/biz/x/food/business-day/close/confirm").header("Authorization",biz(c,"staff")).contentType("application/json").content(body))
                    .andExpect(jsonPath("$.code").value(10400));
            mvc.perform(post("/biz/x/food/business-day/close/confirm").header("Authorization",biz(c,"cashier")).header("Idempotency-Key","key").contentType("application/json").content(body))
                    .andExpect(jsonPath("$.code").value(70006));
            mvc.perform(post("/biz/x/food/business-day/close/confirm").header("Authorization",biz(c,"staff")).header("X-Store-No","B").header("Idempotency-Key","key").contentType("application/json").content(body))
                    .andExpect(jsonPath("$.code").value(10403));
            verifyNoInteractions(c.getBean(BusinessCloseService.class));
        });
    }

    static MockMvc mvc(WebApplicationContext c) { return MockMvcBuilders.webAppContextSetup(c).addFilters(c.getBean(FilterChainProxy.class)).build(); }
    static String biz(WebApplicationContext c,String actor) { return token(c,LoginUser.merchant(actor,actor)); }
    static String ops(WebApplicationContext c,boolean permitted) { return token(c,LoginUser.operator("support","support",List.of(),permitted ? List.of(Perms.MERCHANT_READ,Perms.SYSTEM_INDUSTRY_READ) : List.of(),DataScopeSpec.of(ScopeDim.MERCHANT,Set.of("E")))); }
    static String token(WebApplicationContext c,LoginUser user) { return "Bearer "+c.getBean(MemoryTokenStore.class).issue(TokenStore.SessionData.of(user)); }

    @Configuration(proxyBeanMethods=false) @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    static class Host {
        @Bean static org.springframework.validation.beanvalidation.MethodValidationPostProcessor methodValidation() { return new org.springframework.validation.beanvalidation.MethodValidationPostProcessor(); }
        @Bean MemoryTokenStore tokens() { return new MemoryTokenStore(Duration.ofMinutes(5)); }
        @Bean("perm") PermChecker perm(ObjectProvider<LivePermResolver> p) { return new PermChecker(p); }
        @Bean GlobalExceptionHandler errors() { return new GlobalExceptionHandler(); }
        @Bean ApiResponseWrapper wrapper() { return new ApiResponseWrapper(); }
        @Bean FoodRequestScopeValidator validator() { return new FoodRequestScopeValidator(); }
        @Bean FoodSupportService support() { return mock(FoodSupportService.class); }
        @Bean BusinessCloseService close() { return mock(BusinessCloseService.class); }
        @Bean StoreDirectoryPort stores() {
            var stores=mock(StoreDirectoryPort.class);
            when(stores.cards(anyCollection())).thenReturn(Map.of("A",new StoreDirectoryPort.StoreCard("A","A","E","","ACTIVE",true,"","",null,null,0,0),"B",new StoreDirectoryPort.StoreCard("B","B","FOREIGN","","ACTIVE",true,"","",null,null,0,0)));
            return stores;
        }
        @Bean OpsFoodSupportController ops(FoodSupportService s,StoreDirectoryPort d) { return new OpsFoodSupportController(s,d); }
        @Bean MerchantQueryPort merchants() { return mock(MerchantQueryPort.class); }
        @Bean FoodStaffNames names(ObjectProvider<MerchantQueryPort> p,ObjectProvider<MerchantStaffPort> s,ObjectProvider<StaffOperatorPort> o) { return new FoodStaffNames(p,s,o); }
        @Bean StaffOperatorPort operators() { return mock(StaffOperatorPort.class); }
        @Bean MerchantStaffPort staffPort() { return mock(MerchantStaffPort.class); }
        @Bean StoreStaffPort storeStaff() { return mock(StoreStaffPort.class); }
        @Bean BizBusinessCloseController closeController(BusinessCloseService s,StoreDirectoryPort d,FoodRequestScopeValidator v,FoodStaffNames n,ObjectProvider<StoreStaffPort> p) { return new BizBusinessCloseController(s,d,v,n,p::getIfAvailable); }
        /*
         * 与生产 SecurityConfig 一致分两条链：BizContextFilter 只挂在 /biz/** 商家链上
         * （它对非 /biz 路径一律 400 NONCANONICAL_MERCHANT_PATH），运营端走 /ops/** 自己的链。
         */
        @Bean @org.springframework.core.annotation.Order(1)
        SecurityFilterChain chain(HttpSecurity http,MemoryTokenStore tokens,ObjectProvider<LiveIdentityResolver> identities) throws Exception {
            var context=new BizContextFilter((actor,requested) -> new BizContext("E",Set.of(),Set.of(),Set.of("A"),"A",false,Map.of(),Map.of("A",actor.equals("cashier") ? Set.of() : Set.of(BizPerms.FINANCE,BizPerms.VERIFY,BizPerms.RECEIVE,BizPerms.STORE_ADMIN,BizPerms.ORDER_VIEW))));
            return http.securityMatcher("/biz/**").csrf(c -> c.disable()).authorizeHttpRequests(a -> a.anyRequest().authenticated())
                    .exceptionHandling(e -> e.authenticationEntryPoint((q,r,x) -> r.sendError(401)))
                    .addFilterBefore(new OperatorTokenAuthFilter(tokens,identities),UsernamePasswordAuthenticationFilter.class)
                    .addFilterBefore(new MerchantTokenAuthFilter(tokens),UsernamePasswordAuthenticationFilter.class)
                    .addFilterAfter(context,MerchantTokenAuthFilter.class).build();
        }
        @Bean @org.springframework.core.annotation.Order(2)
        SecurityFilterChain opsChain(HttpSecurity http,MemoryTokenStore tokens,ObjectProvider<LiveIdentityResolver> identities) throws Exception {
            return http.securityMatcher("/ops/**").csrf(c -> c.disable()).authorizeHttpRequests(a -> a.anyRequest().authenticated())
                    .exceptionHandling(e -> e.authenticationEntryPoint((q,r,x) -> r.sendError(401)))
                    .addFilterBefore(new OperatorTokenAuthFilter(tokens,identities),UsernamePasswordAuthenticationFilter.class)
                    .build();
        }
    }
}
