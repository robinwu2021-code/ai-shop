package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.store.MemoryTokenStore;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.dto.ArchiveTableReq;
import ai.neargo.shop.food.dto.CreateTableAreaReq;
import ai.neargo.shop.food.dto.CreateTableReq;
import ai.neargo.shop.food.dto.ListTableAreasQuery;
import ai.neargo.shop.food.dto.ListTablesQuery;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.SaveTableAreaReq;
import ai.neargo.shop.food.dto.SaveTableReq;
import ai.neargo.shop.food.dto.SetStatusTableAreaReq;
import ai.neargo.shop.food.dto.SetStatusTableReq;
import ai.neargo.shop.food.dto.TableAreaResultVO;
import ai.neargo.shop.food.dto.TableAreaVO;
import ai.neargo.shop.food.dto.TableResultVO;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.TableService;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

class TableConfigurationApiTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FoodWebAutoConfiguration.class))
            .withUserConfiguration(FoodPolicyApiTest.PolicyHost.class, FoodPolicyApiTest.PolicySecurity.class,Host.class)
            .withPropertyValues("shop.food.enabled=true","spring.profiles.active=api");
    @Test void allSixRoutesUseTrustedContextAndOriginalEnvelope() {
        runner.run(c -> {
            var mvc=mvc(c);String auth=token(c,"staff");
            // 新格式：门店不传取当前门店，传了以传的为准。
            mvc.perform(post("/biz/x/food/table/list").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(post("/biz/x/food/table/list").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"storeNo\":\"A\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(post("/biz/x/food/table/get").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"tableNo\":\"T1\"}"))
                    .andExpect(jsonPath("$.data.table.tableNo").value("T1"));
            mvc.perform(post("/biz/x/food/table/create").header("Authorization",auth)
                            .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"areaNo\":\"AREA1\",\"code\":\"T1\",\"name\":\"四人桌\",\"capacity\":4,\"sortNo\":0}"))
                    .andExpect(jsonPath("$.data.table.capacity").value(4));
            mvc.perform(post("/biz/x/food/table/update").header("Authorization",auth)
                            .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"tableNo\":\"T1\",\"areaNo\":\"AREA1\",\"name\":\"四人桌\",\"capacity\":4,\"sortNo\":0,\"version\":0}"))
                    .andExpect(jsonPath("$.data.table.tableNo").value("T1"));
            // 旧路径：Pocket 还在调的两条照常。
            mvc.perform(get("/biz/x/food/stores/A/tables").header("Authorization",auth))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(post("/biz/x/food/stores/A/tables").header("Authorization",auth)
                            .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"areaNo\":\"AREA1\",\"code\":\"T1\",\"name\":\"四人桌\",\"capacity\":4,\"sortNo\":0}"))
                    .andExpect(jsonPath("$.data.table.capacity").value(4));
            for(String action:List.of("set-status","archive")) {
                String body=action.equals("archive")?"{\"tableNo\":\"T1\",\"version\":0,\"reason\":\"调整\"}"
                        :"{\"tableNo\":\"T1\",\"status\":\"DISABLED\",\"version\":0,\"reason\":\"调整\"}";
                mvc.perform(post("/biz/x/food/table/"+action).header("Authorization",auth)
                                .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
            }
        });
    }
    /** 整桌操作记录：看订单的权限，门店取自登录身份，编号与分页原样交给服务；空栏位也写出来 */
    @Test void tableRecordsNeedTheOrderViewPermission() {
        var merchants=mock(ai.neargo.shop.spi.user.MerchantQueryPort.class);
        when(merchants.staffDisplayNames("E",Set.of("U1"))).thenReturn(java.util.Map.of("U1","小王"));
        runner.withBean(ai.neargo.shop.spi.user.MerchantQueryPort.class,() -> merchants).run(c -> {
            var mvc=mvc(c);String path="/biz/x/food/table/record/list";
            mvc.perform(post(path).header("Authorization",token(c,"staff"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"checkNo\":\"C1\",\"includeCart\":true}"))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].actorName").value("小王"))
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("\"reason\":null")));
            mvc.perform(post(path).header("Authorization",token(c,"staff"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"checkNo\":\"C1\",\"size\":101}"))
                    .andExpect(jsonPath("$.code").value(10400));
            mvc.perform(post(path).header("Authorization",token(c,"cashier"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"checkNo\":\"C1\"}"))
                    .andExpect(jsonPath("$.code").value(70006));
        });
    }
    /** 清台确认用核销权限（服务员有），门店取自登录身份 */
    @Test void cleaningNeedsOnlyTheVerifyPermission() {
        runner.run(c -> {
            var mvc=mvc(c);
            mvc.perform(post("/biz/x/food/table/clean").header("Authorization",token(c,"staff"))
                            .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"tableNo\":\"T1\",\"version\":3}"))
                    .andExpect(jsonPath("$.data.table.turnoverState").value("IDLE"));
            mvc.perform(post("/biz/x/food/table/clean").header("Authorization",token(c,"staff"))
                            .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"tableNo\":\"T1\"}"))
                    .andExpect(jsonPath("$.code").value(10400));
        });
    }
    /** 先付桌推算（TDD-餐饮先付堂食 第 4 步）只在新路径上标；旧路径给 Pocket 的形状不变，不出现这个栏位 */
    @Test void prepayDiningIsMarkedOnlyOnTheNewListPath() {
        var views = mock(FoodTableViewService.class);
        when(views.prepayDiningTables("E", "A")).thenReturn(Set.of("T1"));
        runner.withBean(FoodTableViewService.class, () -> views).run(c -> {
            var mvc=mvc(c);String auth=token(c,"staff");
            mvc.perform(post("/biz/x/food/table/list").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(jsonPath("$.data.records[0].prepayDining").value(true));
            mvc.perform(get("/biz/x/food/stores/A/tables").header("Authorization",auth))
                    .andExpect(jsonPath("$.data.records[0].tableNo").value("T1"))
                    .andExpect(jsonPath("$.data.records[0].prepayDining").doesNotExist());
            mvc.perform(post("/biz/x/food/table/get").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"tableNo\":\"T1\"}"))
                    .andExpect(jsonPath("$.data.table.prepayDining").doesNotExist());
        });
    }
    /** 有没有桌码只在新路径上给，且响应里没有桌码内容 */
    @Test void tableCodeFlagAppearsOnlyOnTheNewListPath() {
        runner.run(c -> {
            var mvc=mvc(c);String auth=token(c,"staff");
            mvc.perform(post("/biz/x/food/table/list").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(jsonPath("$.data.records[0].hasTableCode").value(true))
                    .andExpect(jsonPath("$.data.records[0].token").doesNotExist());
            mvc.perform(get("/biz/x/food/stores/A/tables").header("Authorization",auth))
                    .andExpect(jsonPath("$.data.records[0].tableNo").value("T1"))
                    .andExpect(jsonPath("$.data.records[0].hasTableCode").doesNotExist());
        });
    }
    /** 顾客目录里查不到的店（待补证照）：桌台能先设好，清台、换桌这些营业动作仍不行 */
    @Test void tablesCanBeSetUpBeforeTheLicenceButNotOperated() {
        runner.run(c -> {
            c.getBean(FoodPolicyApiTest.Calls.class).owner.set(null);
            var mvc=mvc(c);String auth=token(c,"staff");
            mvc.perform(post("/biz/x/food/table/list").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(post("/biz/x/food/table-area/list").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(jsonPath("$.code").value(0));
            mvc.perform(post("/biz/x/food/table/create").header("Authorization",auth)
                            .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"areaNo\":\"AREA1\",\"code\":\"T1\",\"name\":\"四人桌\",\"capacity\":4,\"sortNo\":0}"))
                    .andExpect(jsonPath("$.data.table.capacity").value(4));
            mvc.perform(post("/biz/x/food/table/clean").header("Authorization",auth)
                            .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"tableNo\":\"T1\",\"version\":3}"))
                    .andExpect(jsonPath("$.code").value(10404));
        });
    }
    @Test void rejectsPermissionHeaderForeignObjectAndForgedState() {
        runner.run(c -> {
            var mvc=mvc(c);String auth=token(c,"staff");
            mvc.perform(post("/biz/x/food/table/get").header("Authorization",token(c,"cashier"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"tableNo\":\"T1\"}"))
                    .andExpect(jsonPath("$.code").value(70006));
            mvc.perform(post("/biz/x/food/table/get").header("Authorization",auth)
                            .header(BizContextFilter.STORE_HEADER,"OTHER")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"tableNo\":\"T1\"}"))
                    .andExpect(jsonPath("$.code").value(10403));
            mvc.perform(post("/biz/x/food/table/get").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"tableNo\":\"FOREIGN\"}"))
                    .andExpect(jsonPath("$.code").value(10404));
            mvc.perform(post("/biz/x/food/table/list").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"size\":101}"))
                    .andExpect(jsonPath("$.code").value(10400));
            String body="{\"areaNo\":\"AREA1\",\"code\":\"T1\",\"name\":\"四人桌\",\"capacity\":4,\"sortNo\":0}";
            mvc.perform(post("/biz/x/food/table/create").header("Authorization",auth)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(10400));
            for(String field:List.of("actorNo","entityNo","turnoverState")) {
                mvc.perform(post("/biz/x/food/table/create").header("Authorization",auth)
                                .header("Idempotency-Key","original").contentType(MediaType.APPLICATION_JSON)
                                .content(body.replace("{","{\""+field+"\":\"forged\",")))
                        .andExpect(jsonPath("$.code").value(10400));
            }
        });
    }
    private String token(WebApplicationContext c,String actor) {
        return "Bearer "+c.getBean(MemoryTokenStore.class)
                .issue(TokenStore.SessionData.of(LoginUser.merchant(actor,actor)));
    }
    private MockMvc mvc(WebApplicationContext c) {
        return MockMvcBuilders.webAppContextSetup(c).addFilters(c.getBean(FilterChainProxy.class)).build();
    }
    @Configuration(proxyBeanMethods=false)
    static class Host {
        @Bean TableService tableService() {
            return new TableService() {
                private TableResultVO table(String e,String s,String n) {
                    assertThat(e).isEqualTo("E");assertThat(s).isEqualTo("A");
                    if("FOREIGN".equals(n)) throw BizException.of(ErrorCode.NOT_FOUND);
                    return new TableResultVO(new TableVO("T1","A","AREA1","T1","四人桌",4,0,"ACTIVE","IDLE",null,0));
                }
                private void actor(String actor,String key) {
                    assertThat(actor).isEqualTo("staff");assertThat(key).isEqualTo("original");
                }
                public PageData<TableVO> listTables(String e,String s,ListTablesQuery q) {
                    return PageData.of(List.of(table(e,s,"T1").table().withTableCode(true)),1,1,20);
                }
                public PageData<ai.neargo.shop.food.dto.TableRecordVO> listRecords(String e,String s,
                        ai.neargo.shop.food.dto.TableCommands.RecordList q) {
                    assertThat(e).isEqualTo("E");assertThat(s).isEqualTo("A");
                    assertThat(q.checkNo()).isEqualTo("C1");assertThat(q.includeCart()).isTrue();
                    return PageData.of(List.of(new ai.neargo.shop.food.dto.TableRecordVO("PAY:1","PAID",
                            java.time.Instant.EPOCH,"STAFF","U1",null,null,null,5000L,"TWD",null,null,null)),1,1,20);
                }
                public TableResultVO getTable(String e,String s,String n) { return table(e,s,n); }
                public TableResultVO createTable(String e,String s,String a,CreateTableReq r,String k) {
                    actor(a,k);return table(e,s,"T1");
                }
                public TableResultVO saveTable(String e,String s,String n,String a,SaveTableReq r,String k) {
                    actor(a,k);return table(e,s,n);
                }
                public TableResultVO setStatusTable(String e,String s,String n,String a,SetStatusTableReq r,String k) {
                    actor(a,k);return table(e,s,n);
                }
                public TableResultVO cleanTable(String e,String s,String n,String a,long version,String k) {
                    actor(a,k);assertThat(version).isEqualTo(3);return table(e,s,n);
                }
                public OperationResultVO archiveTable(String e,String s,String n,String a,ArchiveTableReq r,String k) {
                    actor(a,k);table(e,s,n);
                    return new OperationResultVO(new OperationVO("OP1","SUCCEEDED",1,"T1"));
                }
                public PageData<TableAreaVO> listTableAreas(String e,String s,ListTableAreasQuery q) {
                    assertThat(e).isEqualTo("E");assertThat(s).isEqualTo("A");
                    return PageData.of(List.of(),0,1,20);
                }
                public TableAreaResultVO createTableArea(String e,String s,String a,CreateTableAreaReq r,String k) {
                    throw new AssertionError("Unexpected area");
                }
                public TableAreaResultVO saveTableArea(String e,String s,String n,String a,SaveTableAreaReq r,String k) {
                    throw new AssertionError("Unexpected area");
                }
                public TableAreaResultVO setStatusTableArea(String e,String s,String n,String a,SetStatusTableAreaReq r,String k) {
                    throw new AssertionError("Unexpected area");
                }
            };
        }
    }
}
