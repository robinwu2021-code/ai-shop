package ai.neargo.shop.food.scenario;

import static ai.neargo.shop.food.scenario.OperationsHttpAcceptanceTest.biz;
import static ai.neargo.shop.food.scenario.OperationsHttpAcceptanceTest.mvc;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.api.FoodStaffNames;
import ai.neargo.shop.food.api.biz.BizCloseAdjustmentController;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort.StoreStaff;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

/** 关帐后补记：看清单、选同意人、提交时再核一次（TDD-餐饮关帐后补记）。「boss」是提出的老板，员工号 SF1。 */
class CloseAdjustmentApiTest {
    private static final String BASE = "/biz/x/food/business-day/";
    private static final StoreStaff BOSS = new StoreStaff("SF1", null);
    private static final StoreStaff MANAGER = new StoreStaff("SF2", "陈店长");
    private static final StoreStaff ACCOUNTANT = new StoreStaff("SF3", null);

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(OperationsHttpAcceptanceTest.Host.class, Host.class)
            .withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api");

    @Test
    void approversAreTheOthersWhoCanCloseTheDay() {
        runner.run(c -> {
            staff(c, List.of(BOSS, ACCOUNTANT), List.of(BOSS, MANAGER));
            when(c.getBean(MerchantQueryPort.class).staffDisplayNames("E", Set.of("SF2", "SF3")))
                    .thenReturn(Map.of("SF2", "陈店长"));
            call(c, "close-approver/list", "{}")
                    .andExpect(jsonPath("$.data.approvers.length()").value(2))
                    .andExpect(jsonPath("$.data.approvers[0].staffNo").value("SF3"))
                    .andExpect(jsonPath("$.data.approvers[0].name").doesNotExist())
                    .andExpect(jsonPath("$.data.approvers[1].staffNo").value("SF2"))
                    .andExpect(jsonPath("$.data.approvers[1].name").value("陈店长"))
                    .andExpect(jsonPath("$.data.unavailableReason").doesNotExist());
        });
    }

    @Test
    void nobodyElseSaysWhy() {
        runner.run(c -> {
            staff(c, List.of(BOSS), List.of(BOSS));
            call(c, "close-approver/list", "{}")
                    .andExpect(jsonPath("$.data.approvers").isEmpty())
                    .andExpect(jsonPath("$.data.unavailableReason").value("NO_OTHER_APPROVER"));
        });
    }

    /** 选自己、选不在名单里的、只送以前的批准编号，都到不了日结服务。 */
    @Test
    void theChosenApproverIsCheckedAgain() {
        runner.run(c -> {
            staff(c, List.of(BOSS), List.of(BOSS, MANAGER));
            var service = c.getBean(BusinessCloseService.class);
            for (String refused : List.of("SF1", "SF9", "陈店长")) {
                call(c, "close/adjust", body(refused)).andExpect(jsonPath("$.code").value(80147));
            }
            call(c, "close/adjust", body("SF2").replace("approverNo", "approvalRef"))
                    .andExpect(jsonPath("$.code").value(10400));
            verifyNoInteractions(service);
            when(service.adjust(any(), any(), any(), any(), any()))
                    .thenReturn(new OperationVO("FCAD1", "SUCCEEDED", 0, "CL1"));
            call(c, "close/adjust", body("SF2")).andExpect(jsonPath("$.data.operationNo").value("FCAD1"));
            verify(service).adjust("E", "A", "boss", new AdjustmentReq("CL1", "D2", "S1", "没收到钱", "SF2"), "key");
        });
    }

    @Test
    void listShowsWhoProposedAndWhoWasChosen() {
        runner.run(c -> {
            when(c.getBean(BusinessCloseService.class).adjustments("E", "A", "boss", "CL1")).thenReturn(List.of(
                    new AdjustmentVO("FCAD1", "CL1", "D2", "S1", "没收到钱", "boss", null, "SF2", null,
                            "CHOSEN_BY_PROPOSER", Instant.parse("2026-12-25T01:40:00Z"))));
            when(c.getBean(MerchantQueryPort.class).staffDisplayNames("E", Set.of("boss", "SF2")))
                    .thenReturn(Map.of("boss", "王小明", "SF2", "陈店长"));
            call(c, "close-adjustment/list", "{\"closeNo\":\"CL1\"}")
                    .andExpect(jsonPath("$.data[0].coreReference").value("S1"))
                    .andExpect(jsonPath("$.data[0].proposerName").value("王小明"))
                    .andExpect(jsonPath("$.data[0].approverNo").value("SF2"))
                    .andExpect(jsonPath("$.data[0].approverName").value("陈店长"))
                    .andExpect(jsonPath("$.data[0].approvalKind").value("CHOSEN_BY_PROPOSER"));
            call(c, "close-adjustment/list", "{}").andExpect(jsonPath("$.code").value(10400));
        });
    }

    private static void staff(WebApplicationContext c, List<StoreStaff> finance, List<StoreStaff> store) {
        var port = c.getBean(StoreStaffPort.class);
        when(port.staffWith("E", "A", BizPerms.FINANCE)).thenReturn(finance);
        when(port.staffWith("E", "A", BizPerms.STORE)).thenReturn(store);
        when(c.getBean(StaffOperatorPort.class).staffNo("E", "boss", true)).thenReturn("SF1");
    }

    private static String body(String approver) {
        return "{\"originalCloseNo\":\"CL1\",\"currentDayNo\":\"D2\",\"coreReference\":\"S1\",\"reason\":\"没收到钱\","
                + "\"approverNo\":\"" + approver + "\"}";
    }

    private static ResultActions call(WebApplicationContext c, String path, String body) throws Exception {
        return mvc(c).perform(post(BASE + path).header("Authorization", biz(c, "boss"))
                .header("Idempotency-Key", "key").contentType("application/json").content(body));
    }

    @Configuration(proxyBeanMethods = false)
    static class Host {
        @Bean
        StoreStaffPort storeStaff() {
            return mock(StoreStaffPort.class);
        }

        @Bean
        BizCloseAdjustmentController adjustmentController(BusinessCloseService service, StoreDirectoryPort stores,
                FoodRequestScopeValidator scope, FoodStaffNames names, ObjectProvider<StoreStaffPort> staff,
                ObjectProvider<StaffOperatorPort> operators) {
            return new BizCloseAdjustmentController(service, stores, scope, names, staff::getIfAvailable,
                    operators::getIfAvailable);
        }
    }
}
