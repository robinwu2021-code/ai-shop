package ai.neargo.shop.food.scenario;

import static ai.neargo.shop.food.scenario.OperationsHttpAcceptanceTest.biz;
import static ai.neargo.shop.food.scenario.OperationsHttpAcceptanceTest.mvc;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCheck;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryItem;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryOutcome;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.spi.merchant.StoreStaffPort;
import ai.neargo.shop.spi.merchant.StoreStaffPort.StoreStaff;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

/** 「留到今天」：选负责人、提交时再核一次、三个人都带姓名（TDD-餐饮日结收尾 §3「两个人各用自己的手机」）。 */
class CloseCarryApiTest {
    private static final String BASE = "/biz/x/food/business-day/";
    private static final String CREATE = """
            {"closeNo":"CL1","exceptionNo":"X1","version":0,"ownerNo":"%s","nextDayNo":"D2","reason":"等回执"}""";

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(OperationsHttpAcceptanceTest.Host.class)
            .withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api");

    /** 只回编号与姓名；没填姓名的只有编号 */
    @Test
    void ownersAreTheStaffOfThisStore() {
        runner.run(c -> {
            staff(c);
            when(c.getBean(MerchantQueryPort.class).staffDisplayNames("E", Set.of("SF2", "SF3")))
                    .thenReturn(Map.of("SF2", "陈店长"));
            call(c, "carry-owner/list", "{}")
                    .andExpect(jsonPath("$.data.length()").value(2))
                    .andExpect(jsonPath("$.data[0].staffNo").value("SF2"))
                    .andExpect(jsonPath("$.data[0].name").value("陈店长"))
                    .andExpect(jsonPath("$.data[0].length()").value(2))
                    .andExpect(jsonPath("$.data[1].staffNo").value("SF3"))
                    .andExpect(jsonPath("$.data[1].length()").value(1));
        });
    }

    /** 不在清单里的（离职、别家店的、填姓名的）到不了日结服务 */
    @Test
    void theChosenOwnerIsCheckedAgain() {
        runner.run(c -> {
            staff(c);
            var service = c.getBean(BusinessCloseService.class);
            for (String refused : List.of("SF9", "陈店长"))
                call(c, "carry/create", CREATE.formatted(refused)).andExpect(jsonPath("$.code").value(80150));
            verifyNoInteractions(service);
        });
    }

    @Test
    void everyCarryAnswerNamesTheThreePeople() {
        runner.run(c -> {
            staff(c);
            var service = c.getBean(BusinessCloseService.class);
            var names = c.getBean(MerchantQueryPort.class);
            when(names.staffDisplayNames("E", Set.of("SF2", "boss"))).thenReturn(Map.of("SF2", "陈店长", "boss", "王小明"));
            when(names.staffDisplayNames("E", Set.of("SF2", "boss", "SF3")))
                    .thenReturn(Map.of("SF2", "陈店长", "boss", "王小明", "SF3", "李会计"));
            var waiting = row("ASSIGNED", null);
            var carried = row("CARRIED", "SF3");
            when(service.proposeCarry(any(), any(), any(), any(), any(), any(), any())).thenReturn(waiting);
            when(service.approveCarry(any(), any(), any(), any(), any(), any(), any())).thenReturn(carried);
            when(service.exceptions("E", "A", "boss", "CL1")).thenReturn(List.of(carried));

            call(c, "carry/create", CREATE.formatted("SF2"))
                    .andExpect(jsonPath("$.data.ownerNo").value("SF2"))
                    .andExpect(jsonPath("$.data.ownerName").value("陈店长"))
                    .andExpect(jsonPath("$.data.proposedByName").value("王小明"))
                    .andExpect(jsonPath("$.data.approvedByName").doesNotExist());
            verify(service).proposeCarry("E", "A", "boss", "CL1", "X1",
                    new ProposeCarryReq(0L, "SF2", "D2", "等回执"), "key");
            call(c, "carry/approve", "{\"closeNo\":\"CL1\",\"exceptionNo\":\"X1\",\"version\":1}")
                    .andExpect(jsonPath("$.data.approvedByName").value("李会计"));
            verify(service).approveCarry("E", "A", "boss", "CL1", "X1", new ApproveCarryReq(1L), "key");
            call(c, "exception/list", "{\"closeNo\":\"CL1\"}")
                    .andExpect(jsonPath("$.data[0].ownerName").value("陈店长"))
                    .andExpect(jsonPath("$.data[0].proposedByName").value("王小明"))
                    .andExpect(jsonPath("$.data[0].approvedByName").value("李会计"));
        });
    }

    /** 还没人提的那条：三个人都是空的，照样列得出来 */
    @Test
    void anItemNobodyHasProposedYetIsStillListed() {
        runner.run(c -> {
            when(c.getBean(BusinessCloseService.class).exceptions("E", "A", "boss", "CL1")).thenReturn(List.of(
                    new ExceptionVO("X1", "CL1", "SYNC", "B1", "OPEN", null, null, null, null, null, null, null, 0,
                            null, null, null)));
            call(c, "exception/list", "{\"closeNo\":\"CL1\"}")
                    .andExpect(jsonPath("$.data[0].status").value("OPEN"))
                    .andExpect(jsonPath("$.data[0].ownerName").doesNotExist())
                    .andExpect(jsonPath("$.data[0].proposedByName").doesNotExist())
                    .andExpect(jsonPath("$.data[0].approvedByName").doesNotExist());
        });
    }

    /** 预览时把现在能当负责人的人一起交过去 */
    @Test
    void previewPassesWhoCanStillOwnACarry() {
        runner.run(c -> {
            staff(c);
            var service = c.getBean(BusinessCloseService.class);
            call(c, "close/preview", "{\"businessDate\":\"2026-12-22\",\"currency\":\"TWD\"}");
            verify(service).preview("E", "A", "boss", new PreviewReq(LocalDate.of(2026, 12, 22), "TWD"),
                    List.of("SF2", "SF3"), "key");
        });
    }

    /** 「谁交给你的」要有姓名；没填姓名的只有编号 */
    @Test
    void openItemsNameTheOwnerAndWhoHandedThemOver() {
        runner.run(c -> {
            var service = c.getBean(BusinessCloseService.class);
            when(c.getBean(MerchantQueryPort.class).staffDisplayNames("E", Set.of("SF2", "boss")))
                    .thenReturn(Map.of("boss", "王小明"));
            var item = new CarryItem("X1", "TWD", "B1", LocalDate.of(2026, 12, 23), "ORDER_PENDING", "SF2", null, "boss",
                    null, "等回执", LocalDate.of(2026, 12, 25), CarryOutcome.WAIT_PAY, "BOUND", true);
            when(service.openCarries("E", "A", "boss", true)).thenReturn(new CarryList(true, List.of(item)));
            when(service.checkCarry("E", "A", "boss", true, "X1"))
                    .thenReturn(new CarryCheck(false, true, CarryOutcome.WAIT_PAY, "BOUND", item));

            call(c, "carry/list", "{}")
                    .andExpect(jsonPath("$.data.all").value(true))
                    .andExpect(jsonPath("$.data.items[0].originalRef").value("B1"))
                    .andExpect(jsonPath("$.data.items[0].originalDate").value("2026-12-23"))
                    .andExpect(jsonPath("$.data.items[0].carriedTo").value("2026-12-25"))
                    .andExpect(jsonPath("$.data.items[0].outcome").value("WAIT_PAY"))
                    .andExpect(jsonPath("$.data.items[0].proposedByName").value("王小明"))
                    .andExpect(jsonPath("$.data.items[0].ownerNo").value("SF2"))
                    .andExpect(jsonPath("$.data.items[0].mine").value(true))
                    .andExpect(jsonPath("$.data.items[0].ownerName").doesNotExist());
            call(c, "carry/check", "{\"exceptionNo\":\"X1\"}")
                    .andExpect(jsonPath("$.data.resolved").value(false))
                    .andExpect(jsonPath("$.data.checked").value(true))
                    .andExpect(jsonPath("$.data.outcome").value("WAIT_PAY"))
                    .andExpect(jsonPath("$.data.item.proposedByName").value("王小明"));
            call(c, "carry/check", "{}").andExpect(jsonPath("$.code").value(10400));
        });
    }

    private static ExceptionVO row(String status, String approvedBy) {
        return new ExceptionVO("X1", "CL1", "SYNC", "B1", status, "SF2", "D2", "等回执", "boss", approvedBy,
                approvedBy == null ? null : LocalDateTime.of(2026, 12, 25, 1, 0), null, 1, null, null, null);
    }

    private static void staff(WebApplicationContext c) {
        when(c.getBean(StoreStaffPort.class).staffWith("E", "A", BizPerms.ORDER_VIEW))
                .thenReturn(List.of(new StoreStaff("SF2", "陈店长"), new StoreStaff("SF3", null)));
    }

    private static ResultActions call(WebApplicationContext c, String path, String body) throws Exception {
        return mvc(c).perform(post(BASE + path).header("Authorization", biz(c, "boss"))
                .header("Idempotency-Key", "key").contentType("application/json").content(body));
    }
}
