package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeHandler;
import ai.neargo.common.data.scope.DataScopeTableRegistry;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LivePermResolver;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.MerchantTokenAuthFilter;
import ai.neargo.shop.auth.PermChecker;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.store.MemoryTokenStore;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.dto.ActionLogVO;
import ai.neargo.shop.food.dto.CheckCancelVO;
import ai.neargo.shop.food.dto.CheckDetailVO;
import ai.neargo.shop.food.dto.CheckResultVO;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.PrintFactVO;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.FoodNoticeService;
import ai.neargo.shop.food.service.FoodPickupCallService;
import ai.neargo.shop.food.dto.PickupCallVO;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.dto.NoticeContracts.RuleReq;
import ai.neargo.shop.food.dto.NoticeContracts.RuleVO;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import java.io.IOException;
import java.math.BigDecimal;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class CheckApiTest {
    final WebApplicationContextRunner runner=new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FoodWebAutoConfiguration.class))
            .withUserConfiguration(FoodPolicyApiTest.PolicyHost.class,Security.class,Host.class)
            .withPropertyValues("shop.food.enabled=true","spring.profiles.active=api");
    static final String OPEN="{\"tableNos\":[\"T1\"],\"partySize\":2,\"payMode\":\"PREPAY\",\"tableVersions\":[{\"tableNo\":\"T1\",\"version\":0}],\"sharingMode\":\"EXCLUSIVE\",\"seats\":[]}";
    @Test void allTenRoutesUseOriginalPermissionsAndTrustedScope() {
        runner.run(c -> {
            var mvc=mvc(c);String auth=auth(c,"staff");
            mvc.perform(get("/biz/x/food/stores/A/checks").header("Authorization",auth)).andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(get("/biz/x/food/checks/C1").header("Authorization",auth)).andExpect(jsonPath("$.data.check.checkNo").value("C1"));
            mvc.perform(post("/biz/x/food/check/action/list").header("Authorization",auth)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"checkNo\":\"C1\"}")).andExpect(jsonPath("$.data.records[0].action").value("CLEAR"));
            mvc.perform(post("/biz/x/food/table-operation/get").header("Authorization",auth)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"operationNo\":\"OP1\"}")).andExpect(jsonPath("$.data.operation.status").value("SUCCEEDED"));
            for(String[] action:List.of(
                    new String[]{"/biz/x/food/stores/A/checks",OPEN},
                    new String[]{"/biz/x/food/checks/C1:clear","{\"version\":0,\"reason\":\"离店\",\"occupancyNos\":[\"O1\"]}"},
                    new String[]{"/biz/x/food/checks/C1:transfer","{\"version\":0,\"reason\":\"换台\",\"targetTableNos\":[\"T2\"],\"tableVersions\":[{\"tableNo\":\"T1\",\"version\":0},{\"tableNo\":\"T2\",\"version\":0}]}"},
                    new String[]{"/biz/x/food/check/combine-tables","{\"checkNo\":\"C1\",\"version\":0,\"reason\":\"并桌\",\"tableVersions\":[{\"tableNo\":\"T2\",\"version\":0}]}"},
                    new String[]{"/biz/x/food/table/share","{\"tableNo\":\"T1\",\"version\":0,\"partySize\":1,\"payMode\":\"PREPAY\"}"}))
                mvc.perform(post(action[0]).header("Authorization",auth).header("Idempotency-Key","original")
                        .contentType(MediaType.APPLICATION_JSON).content(action[1])).andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(0));
            mvc.perform(put("/biz/x/food/checks/C1/seats").header("Authorization",auth).header("Idempotency-Key","original")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"partySize\":2,\"seats\":[],\"reason\":\"加人\"}"))
                    .andExpect(jsonPath("$.data.check.partySize").value(2));
            assertThat(c.getBean(Calls.class).count.get()).isEqualTo(10);
        });
    }
    /** 新格式（09-API设计 §0.6）：编号在请求体里，门店不传取当前门店；越权、越店、缺幂等键照样被拒。 */
    @Test void fixedPathRoutesTakeIdentifiersFromBody() {
        runner.run(c -> {
            var mvc=mvc(c);String auth=auth(c,"staff");
            mvc.perform(post("/biz/x/food/check/list").header("Authorization",auth)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(post("/biz/x/food/check/get").header("Authorization",auth)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"checkNo\":\"C1\"}"))
                    .andExpect(jsonPath("$.data.check.checkNo").value("C1"));
            for(String[] action:List.of(
                    new String[]{"/biz/x/food/check/open",OPEN},
                    new String[]{"/biz/x/food/check/open",OPEN.replaceFirst("\\{","{\"storeNo\":\"A\",")},
                    new String[]{"/biz/x/food/check/clear","{\"checkNo\":\"C1\",\"version\":0,\"reason\":\"离店\",\"occupancyNos\":[\"O1\"]}"},
                    new String[]{"/biz/x/food/check/transfer","{\"checkNo\":\"C1\",\"version\":0,\"reason\":\"换台\",\"targetTableNos\":[\"T2\"],\"tableVersions\":[{\"tableNo\":\"T1\",\"version\":0},{\"tableNo\":\"T2\",\"version\":0}]}"},
                    new String[]{"/biz/x/food/check/seat/update","{\"checkNo\":\"C1\",\"version\":0,\"partySize\":2,\"seats\":[],\"reason\":\"加人\"}"}))
                mvc.perform(post(action[0]).header("Authorization",auth).header("Idempotency-Key","original")
                        .contentType(MediaType.APPLICATION_JSON).content(action[1])).andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(0));
            assertThat(c.getBean(Calls.class).count.get()).isEqualTo(7);
            mvc.perform(post("/biz/x/food/check/list").header("Authorization",auth)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"storeNo\":\"B\"}")).andExpect(jsonPath("$.code").value(10403));
            mvc.perform(post("/biz/x/food/check/get").header("Authorization",auth(c,"denied"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"checkNo\":\"C1\"}")).andExpect(jsonPath("$.code").value(70006));
            mvc.perform(post("/biz/x/food/check/clear").header("Authorization",auth)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"checkNo\":\"C1\",\"version\":0,\"reason\":\"离店\",\"occupancyNos\":[]}"))
                    .andExpect(jsonPath("$.code").value(10400));
            assertThat(c.getBean(Calls.class).count.get()).isEqualTo(7);
        });
    }
    /** 作废帐单可能放弃应收：服务员没有权限；要有原因和幂等键，不认识的参数拒绝。 */
    @Test void cancellingACheckNeedsTheAftersalePermissionAndAReason() {
        runner.run(c -> {
            var mvc=mvc(c);String body="{\"checkNo\":\"C1\",\"version\":0,\"reason\":\"跑单\",\"writeOff\":true}";
            mvc.perform(post("/biz/x/food/check/cancel").header("Authorization",auth(c,"staff")).header("Idempotency-Key","original")
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(jsonPath("$.code").value(70006));
            String manager=auth(c,"aftersale");
            for(String wrong:List.of(body.replace("跑单"," "),body.replace("\"version\":0,",""),body.replace("writeOff","amount")))
                mvc.perform(post("/biz/x/food/check/cancel").header("Authorization",manager).header("Idempotency-Key","original")
                        .contentType(MediaType.APPLICATION_JSON).content(wrong)).andExpect(jsonPath("$.code").value(10400));
            mvc.perform(post("/biz/x/food/check/cancel").header("Authorization",manager)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(jsonPath("$.code").value(10400));
            assertThat(c.getBean(Calls.class).count.get()).isZero();
            mvc.perform(post("/biz/x/food/check/cancel").header("Authorization",manager).header("Idempotency-Key","original")
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(jsonPath("$.data.unpaidMinor").value(1500));
        });
    }
    @Test void rejectsUnauthorizedStoreVersionBodyAndMissingKeyBeforeBusinessCall() {
        runner.run(c -> {
            var mvc=mvc(c);var staff=auth(c,"staff");
            mvc.perform(get("/biz/x/food/checks/C1").header("Authorization",auth(c,"denied"))).andExpect(jsonPath("$.code").value(70006));
            mvc.perform(get("/biz/x/food/checks/C1").header("Authorization",auth(c,"clerk"))).andExpect(jsonPath("$.code").value(70006));
            mvc.perform(get("/biz/x/food/checks/C1").header("Authorization",staff).header("X-Store-No","B")).andExpect(jsonPath("$.code").value(10404));
            mvc.perform(get("/biz/x/food/checks/FOREIGN").header("Authorization",staff)).andExpect(jsonPath("$.code").value(10404));
            mvc.perform(get("/biz/x/food/stores/B/checks").header("Authorization",staff)).andExpect(jsonPath("$.code").value(10403));
            mvc.perform(get("/biz/x/food/stores/A/checks").header("Authorization",staff).param("size","101")).andExpect(jsonPath("$.code").value(10400));
            mvc.perform(post("/biz/x/food/stores/A/checks").header("Authorization",staff)
                    .contentType(MediaType.APPLICATION_JSON).content(OPEN)).andExpect(jsonPath("$.code").value(10400));
            for(String field:List.of("actorNo","entityNo","financialStatus"))
                mvc.perform(post("/biz/x/food/stores/A/checks").header("Authorization",staff).header("Idempotency-Key","original")
                        .contentType(MediaType.APPLICATION_JSON).content(OPEN.replaceFirst("\\{","{\""+field+"\":\"forged\",")))
                        .andExpect(jsonPath("$.code").value(10400));
        });
    }
    @Test void waiterCanReadTableMetadataWithoutConfigurationWritePermission() {
        runner.withUserConfiguration(TableConfigurationApiTest.Host.class).run(c -> {
            var mvc=mvc(c);var staff=auth(c,"staff");
            mvc.perform(get("/biz/x/food/stores/A/table-areas").header("Authorization",staff))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
            mvc.perform(get("/biz/x/food/stores/A/tables").header("Authorization",staff))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(post("/biz/x/food/table/get").header("Authorization",staff)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"tableNo\":\"T1\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.table.tableNo").value("T1"));
            mvc.perform(post("/biz/x/food/stores/A/tables").header("Authorization",staff).header("Idempotency-Key","original")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"areaNo\":\"AREA1\",\"code\":\"T1\",\"name\":\"四人桌\",\"capacity\":4,\"sortNo\":0}"))
                    .andExpect(jsonPath("$.code").value(70006));
        });
    }
    /** 预结单（TDD-餐饮点餐事件与旁路 P2a）：权限用打印中心的「提交打印」；没装打印实现时回打印不可用。 */
    @Test void preBillUsesPrintSubmitAndFailsCleanlyWithoutPrintCenter() {
        String body="{\"checkNo\":\"C1\"}";
        runner.run(c -> {
            var mvc=mvc(c);
            mvc.perform(post("/biz/x/food/check/print").header("Authorization",auth(c,"staff"))
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(jsonPath("$.code").value(70006));
            mvc.perform(post("/biz/x/food/check/print").header("Authorization",auth(c,"cashier"))
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(ErrorCode.PRINT_UNAVAILABLE.code()));
        });
        FoodPrintService prints=new FoodPrintService() {
            @Override public PrintFactVO preBill(String entity,String store,String checkNo) {
                assertThat(List.of(entity,store,checkNo)).containsExactly("E","A","C1");
                return new PrintFactVO("FPRT1","FOOD_BILL","FS1","PRE_BILL","1");
            }
            @Override public boolean freezeKitchen(String entity,String store,String batchNo) { return true; }
            @Override public void freezeCheckout(String entity,String store,String settlementNo) { }
            @Override public void freezeTaskEvent(String entity,String store,String eventNo,String taskNo,
                    String action,BigDecimal qty,String reason) { }
            @Override public void freezeFire(String entity,String store,String eventNo,
                    List<DiningServiceEvent.Fired> fired) { }
            @Override public void freezeTransfer(String entity,String store,String checkNo,String transferNo,
                    List<String> from,List<String> to) { }
            @Override public void freezeCombine(String entity,String store,String checkNo,String operationNo,
                    List<String> from,List<String> to) { }
            @Override public void freezeMoved(String entity,String store,String action,String operationNo,
                    CheckChanged.Moved moved) { }
            @Override public void freezeBatchTransfer(String entity,String store,List<String> batchNos,
                    String transferNo,List<String> from,List<String> to) { }
        };
        runner.withBean(FoodPrintService.class,() -> prints).run(c -> mvc(c).perform(post("/biz/x/food/check/print")
                .header("Authorization",auth(c,"cashier")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.data.factNo").value("FPRT1"))
                .andExpect(jsonPath("$.data.scene").value("PRE_BILL")));
    }
    /**
     * 门店通知（TDD-餐饮点餐事件与旁路 P4）：规则读写要「门店管理」，领取、确认要「接单」；门店取自登录上下文；
     * 没有通知实现（独立部署）时回依赖不可用。
     */
    @Test void noticeRoutesUseStoreAdminAndReceive() {
        String rule="{\"eventType\":\"DINING_SETTLEMENT_CHANGED\",\"action\":\"SETTLED\",\"targetKind\":\"CASHIER\","
                +"\"template\":\"{tableLabel} 桌已结帐\",\"voice\":true,\"enabled\":true,\"version\":0}";
        runner.run(c -> mvc(c).perform(post("/biz/x/food/notice-rule/get").header("Authorization",auth(c,"manager")))
                .andExpect(jsonPath("$.code").value(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE.code())));
        var notice=new NoticeVO("FNTC1","CASHIER","","5 桌已结帐",true,"CLAIMED","L1","2026-12-21T04:00:30Z",
                "2026-12-21T04:10:00Z","DINING_SETTLEMENT_CHANGED");
        FoodNoticeService notices=new FoodNoticeService() {
            @Override public List<RuleVO> rules(String e,String s) {
                assertThat(List.of(e,s)).containsExactly("E","A");
                return List.of();
            }
            @Override public RuleVO saveRule(String e,String s,String actor,RuleReq req) {
                assertThat(List.of(e,s,actor,req.targetKind())).containsExactly("E","A","manager","CASHIER");
                return new RuleVO(req.eventType(),req.action(),req.targetKind(),"",req.template(),true,true,0);
            }
            @Override public List<NoticeVO> claim(String e,String s,String actor,String device) {
                assertThat(List.of(e,s,actor,device)).containsExactly("E","A","screen","POS1");
                return List.of(notice);
            }
            @Override public NoticeVO acknowledge(String e,String s,String actor,AckReq req) {
                assertThat(List.of(e,s,req.deliveryNo(),req.leaseToken(),req.result()))
                        .containsExactly("E","A","FNTC1","L1","PLAYED");
                return notice;
            }
            @Override public int ingest(OutboxEnvelope event) { return 0; }
            @Override public int expire(int limit) { return 0; }
        };
        runner.withBean(FoodNoticeService.class,() -> notices).run(c -> {
            var mvc=mvc(c);
            mvc.perform(post("/biz/x/food/notice-rule/save").header("Authorization",auth(c,"screen"))
                    .contentType(MediaType.APPLICATION_JSON).content(rule)).andExpect(jsonPath("$.code").value(70006));
            mvc.perform(post("/biz/x/food/notice-rule/save").header("Authorization",auth(c,"manager"))
                    .contentType(MediaType.APPLICATION_JSON).content(rule))
                    .andExpect(jsonPath("$.data.template").value("{tableLabel} 桌已结帐"));
            mvc.perform(post("/biz/x/food/notice-rule/get").header("Authorization",auth(c,"manager")))
                    .andExpect(jsonPath("$.code").value(0));
            mvc.perform(post("/biz/x/food/notice/claim").header("Authorization",auth(c,"staff"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"deviceNo\":\"POS1\"}"))
                    .andExpect(jsonPath("$.code").value(70006));
            mvc.perform(post("/biz/x/food/notice/claim").header("Authorization",auth(c,"screen"))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"deviceNo\":\"POS1\"}"))
                    .andExpect(jsonPath("$.data[0].leaseToken").value("L1"))
                    .andExpect(jsonPath("$.data[0].eventType").value("DINING_SETTLEMENT_CHANGED"));
            mvc.perform(post("/biz/x/food/notice/acknowledge").header("Authorization",auth(c,"screen"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"deliveryNo\":\"FNTC1\",\"leaseToken\":\"L1\",\"result\":\"PLAYED\"}"))
                    .andExpect(jsonPath("$.data.deliveryNo").value("FNTC1"));
            mvc.perform(post("/biz/x/food/notice/acknowledge").header("Authorization",auth(c,"screen"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"deliveryNo\":\"FNTC1\",\"leaseToken\":\"L1\",\"result\":\"MAYBE\"}"))
                    .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        });
    }
    /** 叫外带顾客来取：要「接单」、要幂等键，门店取自登录上下文；没有收件箱的部署回依赖不可用。 */
    @Test void pickupCallNeedsReceiveAndAnIdempotencyKey() {
        String body="{\"batchNo\":\"B1\"}";
        runner.run(c -> mvc(c).perform(post("/biz/x/food/batch/pickup-call/send").header("Authorization",auth(c,"screen"))
                .header("Idempotency-Key","K1").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.code").value(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE.code())));
        FoodPickupCallService calls=new FoodPickupCallService() {
            @Override public PickupCallVO call(String e,String s,String batch,String key) {
                assertThat(List.of(e,s,batch,key)).containsExactly("E","A","B1","K1");
                return new PickupCallVO(batch,false,"NOT_READY",null,"7K2M");
            }
            @Override public void withdraw(String e,String s,String batch) { }
        };
        runner.withBean(FoodPickupCallService.class,() -> calls).run(c -> {
            var mvc=mvc(c);
            mvc.perform(post("/biz/x/food/batch/pickup-call/send").header("Authorization",auth(c,"screen"))
                    .header("Idempotency-Key","K1").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.data.called").value(false))
                    .andExpect(jsonPath("$.data.reason").value("NOT_READY"))
                    .andExpect(jsonPath("$.data.callNo").value("7K2M"));
            mvc.perform(post("/biz/x/food/batch/pickup-call/send").header("Authorization",auth(c,"staff"))
                    .header("Idempotency-Key","K1").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(70006));
            mvc.perform(post("/biz/x/food/batch/pickup-call/send").header("Authorization",auth(c,"screen"))
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        });
    }
    @Test void offAndOpsHaveNoCheckRoutes() {
        for(String setting:List.of("shop.food.migration.mode=off","spring.profiles.active=ops"))
            runner.withPropertyValues(setting).run(c -> mvc(c).perform(get("/biz/x/food/checks/C1")
                    .header("Authorization",auth(c,"staff"))).andExpect(status().isNotFound()));
    }
    MockMvc mvc(WebApplicationContext c) {
        return MockMvcBuilders.webAppContextSetup(c).addFilters(c.getBean(FilterChainProxy.class),
                new OncePerRequestFilter() {
                    @Override protected void doFilterInternal(HttpServletRequest request,
                            HttpServletResponse response,FilterChain chain)
                            throws IOException,ServletException {
                        var original=DataScopeContext.current();
                        try { chain.doFilter(request,response); }
                        finally { assertThat(DataScopeContext.current()).isSameAs(original); }
                    }
                }).build();
    }
    String auth(WebApplicationContext c,String actor) { return "Bearer "+c.getBean(MemoryTokenStore.class)
            .issue(TokenStore.SessionData.of(LoginUser.merchant(actor,actor))); }
    static class Calls { final AtomicInteger count=new AtomicInteger(); }
    @Configuration(proxyBeanMethods=false) static class Host {
        @Bean Calls checkCalls() { return new Calls(); }
        @Bean CheckService checkService(Calls calls) {
            return (CheckService)Proxy.newProxyInstance(CheckService.class.getClassLoader(),new Class<?>[]{CheckService.class},(p,m,a) -> {
                if(m.getDeclaringClass()==Object.class) return m.getName().equals("hashCode")?System.identityHashCode(p):"fixture";
                var registry=new DataScopeTableRegistry();
                registry.register("fnb_check",Map.of(ScopeDim.MERCHANT,"entity_no"));
                var predicate=new DataScopeHandler(registry).getSqlSegment(
                        new net.sf.jsqlparser.schema.Table("fnb_check"),null,"food-scope-proof");
                assertThat(predicate.toString()).contains("entity_no").contains("'E'");
                assertThat(a[0]).isEqualTo("E");
                if("B".equals(a[1])) throw BizException.of(ErrorCode.NOT_FOUND);
                assertThat(a[1]).isEqualTo("A");
                if(a.length>2 && "FOREIGN".equals(a[2])) throw BizException.of(ErrorCode.NOT_FOUND);
                if(List.of("openCheck","saveSeats","clearCheck","cancelCheck","transferCheck","combineTables","openSharedCheck").contains(m.getName())) {
                    assertThat(a[a.length-1]).isEqualTo("original");assertThat(a[m.getName().equals("openCheck")?2:3]).isEqualTo(m.getName().equals("cancelCheck")?"aftersale":"staff");
                }
                calls.count.incrementAndGet();
                var check=new CheckVO("C1","A",LocalDate.of(2026,10,21),"OPEN","PREPAY",2,List.of("T1"),0L);
                var op=new OperationVO("OP1","SUCCEEDED",1L,"C1");
                return switch(m.getName()) {
                    case "listChecks" -> PageData.of(List.of(check),1,1,20);
                    case "listActions" -> PageData.of(List.of(new ActionLogVO("OP1","CLEAR","staff",Instant.EPOCH,"离店",null,null,null)),1,1,20);
                    case "getCheck" -> new CheckDetailVO(check,List.of(),List.of());
                    case "clearCheck" -> op;
                    case "cancelCheck" -> new CheckCancelVO("C1",1L,"OP1",1500L,"CNY",null);
                    case "transferCheck","combineTables","getTableOperation" -> new OperationResultVO(op);
                    default -> new CheckResultVO(check);
                };
            });
        }
    }
    @Configuration(proxyBeanMethods=false) @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    static class Security {
        @Bean MemoryTokenStore tokens() { return new MemoryTokenStore(Duration.ofMinutes(5)); }
        @Bean("perm") PermChecker perm(ObjectProvider<LivePermResolver> resolver) { return new PermChecker(resolver); }
        @Bean GlobalExceptionHandler errors() { return new GlobalExceptionHandler(); }
        @Bean SecurityFilterChain chain(HttpSecurity http,MemoryTokenStore tokens) throws Exception {
            // 餐饮服务员显式获得订单查看和核销，不继承门店配置权限。
            var waiter = Set.of(BizPerms.ORDER_VIEW, BizPerms.VERIFY);
            var filter=new BizContextFilter((actor,requested) -> new BizContext("E",Set.of(),Set.of(),Set.of("A","B"),"A",false,
                    Map.of(),Map.of("A", switch (actor) {
                        case "denied" -> Set.<String>of();
                        case "aftersale" -> Set.of(BizPerms.AFTERSALE);
                        case "clerk" -> BizPerms.of(Set.of(BizPerms.CLERK));
                        case "cashier" -> Set.of(BizPerms.PRINT_SUBMIT);
                        case "manager" -> Set.of(BizPerms.STORE_ADMIN, BizPerms.RECEIVE);
                        case "screen" -> Set.of(BizPerms.RECEIVE);
                        default -> waiter;
                    }, "B", waiter)));
            return http.csrf(x -> x.disable()).authorizeHttpRequests(x -> x.anyRequest().authenticated())
                    .addFilterBefore(new MerchantTokenAuthFilter(tokens),UsernamePasswordAuthenticationFilter.class)
                    .addFilterAfter(filter,MerchantTokenAuthFilter.class).build();
        }
    }
}
