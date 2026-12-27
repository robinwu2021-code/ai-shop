package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.beauty.dto.AppointmentQuery;
import ai.neargo.shop.beauty.dto.RegisterAppointmentCustomerReq;
import ai.neargo.shop.beauty.dto.ResolveReceptionExceptionReq;
import ai.neargo.shop.beauty.dto.PublicStaffVO;
import ai.neargo.shop.beauty.dto.StaffBriefVO;
import ai.neargo.shop.beauty.api.mp.MpAvailabilityController;
import ai.neargo.shop.beauty.api.mp.MpStaffController;
import ai.neargo.shop.beauty.service.AppointmentAvailabilityService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.StaffDirectoryService;
import ai.neargo.shop.beauty.api.biz.BizReceptionController;
import ai.neargo.shop.beauty.api.biz.BizStaffController;
import ai.neargo.shop.beauty.api.biz.BizServiceTaskTicketController;
import ai.neargo.shop.beauty.dto.PrintServiceTaskTicketReq;
import ai.neargo.shop.beauty.dto.ReprintServiceTaskTicketReq;
import ai.neargo.shop.beauty.service.ServiceTaskTicketService;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketVO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.api.biz.BizAppointmentController;
import ai.neargo.shop.beauty.api.biz.BizScheduleBoardController;
import ai.neargo.shop.beauty.api.biz.BizScheduleExceptionController;
import ai.neargo.shop.beauty.api.biz.BizServiceAftersaleController;
import ai.neargo.shop.beauty.api.biz.BizCustomerAllergyController;
import ai.neargo.shop.beauty.api.biz.BizServiceHistoryController;
import ai.neargo.shop.beauty.api.biz.BizStoreAuditController;
import ai.neargo.shop.beauty.api.biz.BizServiceOperationController;
import ai.neargo.shop.beauty.api.biz.BizServiceSubmissionController;
import ai.neargo.shop.beauty.api.biz.BizStaleAppointmentController;
import ai.neargo.shop.beauty.api.biz.BizStoreResourceController;
import ai.neargo.shop.beauty.api.biz.BizTradeExceptionController;
import ai.neargo.shop.beauty.api.biz.BizWorkOrderController;
import ai.neargo.shop.beauty.api.mp.MpServiceHistoryController;
import ai.neargo.shop.beauty.dto.UpdateWorkOrderGoodsReq;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.AffectedAppointmentQuery;
import ai.neargo.shop.beauty.dto.AffectedAppointmentVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.ApproveServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.AssignServiceTaskReq;
import ai.neargo.shop.beauty.dto.AssigneeCandidateVO;
import ai.neargo.shop.beauty.dto.AssigneeUnavailableReason;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.CloseServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CreateServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CreateStoreResourceReq;
import ai.neargo.shop.beauty.dto.CustomerAllergyVO;
import ai.neargo.shop.beauty.dto.DayOverviewVO;
import ai.neargo.shop.beauty.dto.DeleteCustomerAllergyReq;
import ai.neargo.shop.beauty.dto.SaveCustomerAllergyReq;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.RejectServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleActionReq;
import ai.neargo.shop.beauty.dto.ServiceHistoryVO;
import ai.neargo.shop.beauty.dto.ServiceTaskExtensionVO;
import ai.neargo.shop.beauty.dto.StaleAppointmentVO;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.dto.StoreAuditQuery;
import ai.neargo.shop.beauty.dto.StoreAuditVO;
import ai.neargo.shop.beauty.dto.UpdatePersonnelSkillsReq;
import ai.neargo.shop.beauty.dto.UpdateWeeklyScheduleReq;
import ai.neargo.shop.beauty.dto.TradeExceptionVO;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.api.biz.BizItemProposalController;
import ai.neargo.shop.beauty.api.biz.BizWorkOrderPassController;
import ai.neargo.shop.beauty.dto.CreateItemProposalReq;
import ai.neargo.shop.beauty.dto.WorkOrderPassVO;
import ai.neargo.shop.beauty.service.CustomerAllergyService;
import ai.neargo.shop.beauty.service.ItemProposalService;
import ai.neargo.shop.beauty.service.WorkOrderPassService;
import ai.neargo.shop.beauty.service.DayOverviewService;
import ai.neargo.shop.beauty.service.ScheduleBoardService;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.beauty.service.ServiceAftersaleService;
import ai.neargo.shop.beauty.service.ServiceHistoryService;
import ai.neargo.shop.beauty.service.StoreAuditService;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.StoreResourceService;
import ai.neargo.shop.beauty.service.TradeExceptionService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.StaleAppointmentService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.time.Instant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 美业路径不放编号（TDD-美业接口路径不放编号）：新路径从查询串 / body 取编号，旧的带编号路径已删除。 */
class BeautyNoIdPathTest {
    private final AppointmentService appointments = mock(AppointmentService.class);
    private final WorkOrderService workOrders = mock(WorkOrderService.class);
    private final ServiceOperationQueryService operationReads = mock(ServiceOperationQueryService.class);
    private final ServiceOperationRecoveryService recoveries = mock(ServiceOperationRecoveryService.class);
    private final ServiceSubmissionService submissions = mock(ServiceSubmissionService.class);
    private final WorkOrderItemService items = mock(WorkOrderItemService.class);
    private final ServiceTaskWorkflowService workflows = mock(ServiceTaskWorkflowService.class);
    private final StoreResourceService resources = mock(StoreResourceService.class);
    private final TradeExceptionService tradeExceptions = mock(TradeExceptionService.class);
    private final ScheduleExceptionService scheduleExceptions = mock(ScheduleExceptionService.class);
    private final ScheduleBoardService scheduleBoards = mock(ScheduleBoardService.class);
    private final ServiceAftersaleService aftersales = mock(ServiceAftersaleService.class);
    private final ServiceTaskTicketService tickets = mock(ServiceTaskTicketService.class);
    private final StaffDirectoryService staffDirectory = mock(StaffDirectoryService.class);
    private final DayOverviewService dayOverviews = mock(DayOverviewService.class);
    private final ServiceHistoryService histories = mock(ServiceHistoryService.class);
    private final CustomerAllergyService allergies = mock(CustomerAllergyService.class);
    private final WorkOrderPassService passes = mock(WorkOrderPassService.class);
    private final ItemProposalService proposals = mock(ItemProposalService.class);
    private final StoreAuditService audits = mock(StoreAuditService.class);
    private final StaleAppointmentService staleAppointments = mock(StaleAppointmentService.class);
    private final ReceptionService receptions = mock(ReceptionService.class);
    private final AppointmentAvailabilityService availability = mock(AppointmentAvailabilityService.class);
    private MockMvc mvc;

    @BeforeEach void setUp() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var directory = mock(StoreDirectoryPort.class);
        when(directory.cards(any())).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard(
                "S", "store", "E", null, "ACTIVE", true, "", "", null, null, 0, 0)));
        beans.registerSingleton("appointments", appointments);
        beans.registerSingleton("workOrders", workOrders);
        beans.registerSingleton("operationReads", operationReads);
        beans.registerSingleton("recoveries", recoveries);
        beans.registerSingleton("submissions", submissions);
        beans.registerSingleton("directory", directory);
        beans.registerSingleton("items", items);
        beans.registerSingleton("workflows", workflows);
        beans.registerSingleton("resources", resources);
        beans.registerSingleton("tradeExceptions", tradeExceptions);
        beans.registerSingleton("scheduleExceptions", scheduleExceptions);
        beans.registerSingleton("scheduleBoards", scheduleBoards);
        beans.registerSingleton("aftersales", aftersales);
        beans.registerSingleton("tickets", tickets);
        beans.registerSingleton("dayOverviews", dayOverviews);
        beans.registerSingleton("histories", histories);
        beans.registerSingleton("audits", audits);
        beans.registerSingleton("allergies", allergies);
        beans.registerSingleton("passes", passes);
        beans.registerSingleton("proposals", proposals);
        beans.registerSingleton("staleAppointments", staleAppointments);
        beans.registerSingleton("staffDirectory", staffDirectory);
        beans.registerSingleton("receptions", receptions);
        beans.registerSingleton("availability", availability);
        var stores = beans.getBeanProvider(StoreDirectoryPort.class);
        var workOrderController = new BizWorkOrderController(beans.getBeanProvider(WorkOrderService.class), stores);
        ReflectionTestUtils.invokeMethod(workOrderController, "setItems",
                beans.getBeanProvider(WorkOrderItemService.class));
        ReflectionTestUtils.invokeMethod(workOrderController, "setWorkflows",
                beans.getBeanProvider(ServiceTaskWorkflowService.class));
        mvc = MockMvcBuilders.standaloneSetup(
                        new BizAppointmentController(beans.getBeanProvider(AppointmentService.class), stores),
                        workOrderController,
                        new BizStoreResourceController(beans.getBeanProvider(StoreResourceService.class), stores),
                        new BizScheduleExceptionController(beans.getBeanProvider(ScheduleExceptionService.class),
                                stores),
                        new BizScheduleBoardController(beans.getBeanProvider(ScheduleBoardService.class),
                                beans.getBeanProvider(DayOverviewService.class), stores),
                        new BizReceptionController(beans.getBeanProvider(ReceptionService.class), stores),
                        new BizStaffController(beans.getBeanProvider(StaffDirectoryService.class), stores),
                        new MpStaffController(beans.getBeanProvider(StaffDirectoryService.class)),
                        new MpAvailabilityController(beans.getBeanProvider(AppointmentAvailabilityService.class)),
                        new BizServiceHistoryController(beans.getBeanProvider(ServiceHistoryService.class), stores),
                        new BizStaleAppointmentController(beans.getBeanProvider(StaleAppointmentService.class), stores),
                        new BizCustomerAllergyController(beans.getBeanProvider(CustomerAllergyService.class), stores),
                        new BizItemProposalController(beans.getBeanProvider(ItemProposalService.class), stores),
                        new BizWorkOrderPassController(beans.getBeanProvider(WorkOrderPassService.class), stores),
                        new BizStoreAuditController(beans.getBeanProvider(StoreAuditService.class), stores),
                        new MpServiceHistoryController(beans.getBeanProvider(ServiceHistoryService.class)),
                        new BizServiceAftersaleController(beans.getBeanProvider(ServiceAftersaleService.class), stores),
                        new BizServiceTaskTicketController(beans.getBeanProvider(ServiceTaskTicketService.class), stores),
                        new BizTradeExceptionController(beans.getBeanProvider(TradeExceptionService.class), stores),
                        new BizServiceSubmissionController(beans.getBeanProvider(ServiceSubmissionService.class), stores),
                        new BizServiceOperationController(beans.getBeanProvider(ServiceOperationQueryService.class),
                                beans.getBeanProvider(ServiceOperationRecoveryService.class), stores))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("S"), "S", false));
    }

    @AfterEach void tearDown() { BizContext.clear(); }

    @Test void get_paths_take_number_from_query() throws Exception {
        perform(get("/biz/x/beauty/appointment/get").param("appointmentNo", "A1")).andExpect(status().isOk());
        perform(get("/biz/x/beauty/work-order/get").param("workOrderNo", "W1")).andExpect(status().isOk());
        perform(get("/biz/x/beauty/work-order/bill").param("workOrderNo", "W1")).andExpect(status().isOk());
        perform(get("/biz/x/beauty/operation/get").param("operationNo", "O1")).andExpect(status().isOk());
        verify(appointments).getAppointment("E", "S", "U", "A1");
        verify(workOrders).getWorkOrder("E", "S", "U", "W1");
        verify(workOrders).getBill("E", "S", "U", "W1");
        verify(operationReads).getOperation("E", "S", "U", "O1");
    }

    @Test void trade_exceptions_come_from_the_current_store_only() throws Exception {
        when(tradeExceptions.list("E", "S", "U")).thenReturn(List.of(new TradeExceptionVO(TradeExceptionVO.PAID_UNUSED,
                "SO1", null, "W1", "TWD", 1000L, 0L, null, null, Instant.parse("2026-12-22T01:00:00Z"))));
        perform(get("/biz/x/beauty/trade-exception/list")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].kind").value("PAID_UNUSED"))
                .andExpect(jsonPath("$[0].paidMinor").value(1000))
                .andExpect(jsonPath("$[0].observedAt").value("2026-12-22T01:00:00Z"));
        perform(get("/biz/x/beauty/trade-exception/list").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verify(tradeExceptions).list("E", "S", "U");
    }

    /** 服务单码：单号在请求体，不能空。 */
    @Test void work_order_pass_shapes() throws Exception {
        when(passes.issue("E", "S", "U", "W1")).thenReturn(new WorkOrderPassVO("W1", "CODE", null));
        perform(json("/biz/x/beauty/work-order-pass/issue", "{\"workOrderNo\":\"W1\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("CODE"));
        perform(json("/biz/x/beauty/work-order-pass/revoke", "{\"workOrderNo\":\"W1\"}")).andExpect(status().isOk());
        verify(passes).issue("E", "S", "U", "W1");
        verify(passes).revoke("E", "S", "U", "W1");
        for (String action : List.of("issue", "revoke")) {
            perform(json("/biz/x/beauty/work-order-pass/" + action, "{\"workOrderNo\":\" \"}"))
                    .andExpect(jsonPath("$.code").value(10400));
        }
        verifyNoMoreInteractions(passes);
    }

    /** 过敏提醒：对象恰好一个，内容去掉首尾空白后 1–200 字，第一次填要同意。 */
    @Test void customer_allergy_shapes() throws Exception {
        when(allergies.get("E", "S", "U", "A1", null)).thenReturn(CustomerAllergyVO.empty(CustomerAllergyVO.NONE, true));
        perform(get("/biz/x/beauty/customer-allergy/get").param("appointmentNo", "A1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("NONE")).andExpect(jsonPath("$.text").doesNotExist());
        verify(allergies).get("E", "S", "U", "A1", null);
        perform(json("/biz/x/beauty/customer-allergy/update",
                "{\"workOrderNo\":\"W1\",\"taskNo\":\"T1\",\"text\":\" 染劑 \",\"expectedRevision\":0,\"consent\":true}"))
                .andExpect(status().isOk());
        verify(allergies).save("E", "S", "U", new SaveCustomerAllergyReq(null, null, "W1", "T1", "染劑", 0L, true));
        perform(json("/biz/x/beauty/customer-allergy/delete", "{\"memberNo\":\"M1\",\"expectedRevision\":2}"))
                .andExpect(status().isOk());
        verify(allergies).delete("E", "S", "U", new DeleteCustomerAllergyReq(null, "M1", 2L));
        for (String bad : List.of(
                "{\"appointmentNo\":\"A1\",\"text\":\"染劑\",\"expectedRevision\":0}",
                "{\"appointmentNo\":\"A1\",\"text\":\"  \",\"expectedRevision\":1}",
                "{\"appointmentNo\":\"A1\",\"text\":\"" + "敏".repeat(201) + "\",\"expectedRevision\":1}",
                "{\"appointmentNo\":\"A1\",\"memberNo\":\"M1\",\"text\":\"染劑\",\"expectedRevision\":1}",
                "{\"workOrderNo\":\"W1\",\"text\":\"染劑\",\"expectedRevision\":1}",
                "{\"text\":\"染劑\",\"expectedRevision\":1}")) {
            perform(json("/biz/x/beauty/customer-allergy/update", bad)).andExpect(jsonPath("$.code").value(10400));
        }
        perform(json("/biz/x/beauty/customer-allergy/delete", "{\"expectedRevision\":2}"))
                .andExpect(jsonPath("$.code").value(10400));
        verifyNoMoreInteractions(allergies);
    }

    @Test void write_paths_take_number_from_body() throws Exception {
        perform(json("/biz/x/beauty/appointment/cancel",
                "{\"appointmentNo\":\"A1\",\"expectedRevision\":3,\"reason\":\"客人改期\"}"))
                .andExpect(status().isOk());
        verify(appointments).cancelAppointment("E", "S", "U", "A1", new CancelAppointmentReq(3L, "客人改期"), "K1");

        perform(json("/biz/x/beauty/operation/resume", "{\"operationNo\":\"O1\"}")).andExpect(status().isOk());
        verify(recoveries).recoverOperation("E", "S", "U", "O1");
    }

    @Test void flat_body_keeps_strict_unknown_field_rejection() throws Exception {
        perform(json("/biz/x/beauty/work-order/create",
                "{\"appointmentNo\":\"A1\",\"expectedRevision\":1,\"injected\":true}"))
                .andExpect(jsonPath("$.code").value(10400));
        verifyNoInteractions(appointments);
        perform(json("/biz/x/beauty/work-order/create", "{\"appointmentNo\":\"A1\",\"expectedRevision\":1}"))
                .andExpect(status().isOk());
        verify(appointments).openWorkOrderFromAppointment("E", "S", "U", "A1",
                new OpenAppointmentWorkOrderReq(1L, List.of()), "K1");
    }

    @Test void missing_number_is_400() throws Exception {
        perform(get("/biz/x/beauty/appointment/get")).andExpect(jsonPath("$.code").value(10400));
        perform(json("/biz/x/beauty/appointment/cancel", "{\"expectedRevision\":3,\"reason\":\"r\"}"))
                .andExpect(jsonPath("$.code").value(10400));
        perform(json("/biz/x/beauty/service-submission/create", "{\"expectedRevision\":1,"
                + "\"expectedScopeRevision\":1,\"tasks\":[],\"additions\":[]}"))
                .andExpect(jsonPath("$.code").value(10400));
        verifyNoInteractions(appointments, workOrders);
    }

    @Test void foreign_store_header_is_rejected_on_new_path() throws Exception {
        perform(get("/biz/x/beauty/appointment/get").param("appointmentNo", "A1").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verifyNoInteractions(appointments);
    }

    /** 请顾客确认加项、收回、看发起过的；代确认的原因只有三种，「其他」要写说明（TDD-美业顾客自助付款与加项确认 §2.6）。 */
    @Test void item_proposals_and_confirming_on_behalf() throws Exception {
        perform(json("/biz/x/beauty/item-proposal/create",
                "{\"workOrderNo\":\"W1\",\"expectedRevision\":2,\"skuNo\":\"SKU\",\"personnelNo\":\"P1\"}"))
                .andExpect(status().isOk());
        verify(proposals).create("E", "S", "U", new CreateItemProposalReq("W1", 2L, "SKU", "P1", null, null), "K1");
        perform(json("/biz/x/beauty/item-proposal/withdraw", "{\"proposalNo\":\"P1\"}")).andExpect(status().isOk());
        verify(proposals).withdraw("E", "S", "U", "P1");
        perform(get("/biz/x/beauty/item-proposal/list").param("workOrderNo", "W1")).andExpect(status().isOk());
        verify(proposals).list("E", "S", "U", "W1");
        for (String body : List.of("{\"workOrderNo\":\"W1\",\"skuNo\":\"SKU\"}",
                "{\"workOrderNo\":\"W1\",\"expectedRevision\":2}", "{\"expectedRevision\":2,\"skuNo\":\"SKU\"}"))
            perform(json("/biz/x/beauty/item-proposal/create", body)).andExpect(jsonPath("$.code").value(10400));
        verifyNoMoreInteractions(proposals);

        String add = "{\"workOrderNo\":\"W1\",\"expectedRevision\":2,\"skuNo\":\"SKU\",\"confirmReason\":";
        for (String broken : List.of("\"BECAUSE\"}", "\"OTHER\"}", "\"OTHER\",\"confirmNote\":\" \"}"))
            perform(json("/biz/x/beauty/work-order-item/create", add + broken))
                    .andExpect(jsonPath("$.code").value(10400));
        verifyNoInteractions(items);
        perform(json("/biz/x/beauty/work-order-item/create",
                add + "\"OTHER\",\"confirmNote\":\"電話\",\"proposalNo\":\"P1\"}")).andExpect(status().isOk());
        verify(items).addItem("E", "S", "U", "W1",
                new AddWorkOrderItemReq(2, "SKU", null, null, null, "OTHER", "電話", "P1"), "K1");
    }

    /** 加项、撤单撤项（TDD-美业加项撤单与排班维护）。 */
    @Test void work_order_items_are_added_and_cancelled_through_flat_bodies() throws Exception {
        perform(json("/biz/x/beauty/work-order-item/create",
                "{\"workOrderNo\":\"W1\",\"expectedRevision\":2,\"skuNo\":\"SKU\",\"personnelNo\":\"P1\"}"))
                .andExpect(status().isOk());
        verify(items).addItem("E", "S", "U", "W1", new AddWorkOrderItemReq(2, "SKU", "P1", null), "K1");
        perform(json("/biz/x/beauty/work-order/cancel",
                "{\"workOrderNo\":\"W1\",\"expectedRevision\":2,\"taskNos\":[\"T1\"],\"reason\":\"不做了\"}"))
                .andExpect(status().isOk());
        verify(items).cancel("E", "S", "U", "W1", new CancelWorkOrderReq(2, List.of("T1"), "不做了"), "K1");
        // 撤单必须写原因，必须明说撤哪些（空数组才是整单）
        for (String body : List.of("{\"workOrderNo\":\"W1\",\"expectedRevision\":2,\"taskNos\":[]}",
                "{\"workOrderNo\":\"W1\",\"expectedRevision\":2,\"reason\":\"r\"}"))
            perform(json("/biz/x/beauty/work-order/cancel", body)).andExpect(jsonPath("$.code").value(10400));
        verifyNoMoreInteractions(items);
    }

    /** 随单买商品（TDD-美业随单买商品）：设定件数，0 是撤掉；件数必须明说。 */
    @Test void work_order_goods_are_set_through_a_flat_body() throws Exception {
        String path = "/biz/x/beauty/work-order-goods/update";
        String body = "{\"workOrderNo\":\"W1\",\"expectedRevision\":2,\"skuNo\":\"SKU\"%s}";
        for (int quantity : List.of(2, 0)) {
            perform(json(path, body.formatted(",\"quantity\":" + quantity))).andExpect(status().isOk());
            verify(items).updateGoods("E", "S", "U", "W1", new UpdateWorkOrderGoodsReq(2, "SKU", quantity), "K1");
        }
        for (String bad : List.of("", ",\"quantity\":-1", ",\"quantity\":100"))
            perform(json(path, body.formatted(bad))).andExpect(jsonPath("$.code").value(10400));
        perform(json(path, body.formatted(",\"quantity\":1")).header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verifyNoMoreInteractions(items);
    }

    /** 换技师、提前结束（TDD-美业换人接手与提前结束）。权限在服务层判：本人任务或能管预约。 */
    @Test void service_tasks_are_reassigned_and_stopped_through_flat_bodies() throws Exception {
        var able = new AssigneeCandidateVO("P2", "小美", null);
        when(workflows.listAssigneeCandidates("E", "S", "U", "W1", "T1", false)).thenReturn(List.of(able));
        when(workflows.listAssigneeCandidates("E", "S", "U", "W1", "T1", true)).thenReturn(
                List.of(able, new AssigneeCandidateVO("P3", "小安", AssigneeUnavailableReason.ON_LEAVE)));
        perform(get("/biz/x/beauty/service-task/assignee-candidate/list").param("workOrderNo", "W1")
                .param("taskNo", "T1")).andExpect(jsonPath("$[0].personnelNo").value("P2"))
                .andExpect(jsonPath("$[0].displayName").value("小美"))
                .andExpect(jsonPath("$[0].unavailableReason").doesNotExist());
        perform(get("/biz/x/beauty/service-task/assignee-candidate/list").param("workOrderNo", "W1")
                .param("taskNo", "T1").param("includeUnavailable", "true"))
                .andExpect(jsonPath("$[0].unavailableReason").doesNotExist())
                .andExpect(jsonPath("$[1].unavailableReason").value("ON_LEAVE"));
        String assign = "/biz/x/beauty/service-task/assign", stop = "/biz/x/beauty/service-task/stop";
        String task = "{\"workOrderNo\":\"W1\",\"taskNo\":\"T1\",\"expectedTaskRevision\":3,";
        String assignBody = task + "\"fromPersonnelNo\":\"P1\",\"toPersonnelNo\":\"P2\",\"reason\":\"臨時有事\"}";
        String stopBody = task + "\"doneQty\":%s,\"reason\":\"%s\"}";
        perform(json(assign, assignBody)).andExpect(status().isOk());
        verify(workflows).assignTask("E", "S", "U", "W1", "T1", new AssignServiceTaskReq(3, "P1", "P2", "臨時有事"),
                "K1");
        perform(json(stop, stopBody.formatted("0.25", "先走"))).andExpect(status().isOk());
        verify(workflows).stopTask("E", "S", "U", "W1", "T1", new StopServiceTaskReq(3, new BigDecimal("0.25"), "先走"),
                "K1");
        // 负数、三位小数、没写原因；没说换成谁
        for (String bad : List.of(stopBody.formatted("-0.5", "r"), stopBody.formatted("0.255", "r"),
                stopBody.formatted("0.5", " "), task + "\"reason\":\"r\"}"))
            perform(json(stop, bad)).andExpect(jsonPath("$.code").value(10400));
        perform(json(assign, task + "\"fromPersonnelNo\":\"P1\",\"reason\":\"r\"}"))
                .andExpect(jsonPath("$.code").value(10400));
        for (var foreign : List.of(json(assign, assignBody), json(stop, stopBody.formatted("0.25", "先走"))))
            perform(foreign.header("X-Store-No", "FOREIGN")).andExpect(jsonPath("$.code").value(10403));
        verify(workflows).listAssigneeCandidates("E", "S", "U", "W1", "T1", false);
        verify(workflows).listAssigneeCandidates("E", "S", "U", "W1", "T1", true);
        verifyNoMoreInteractions(workflows);
    }

    /** 延长：先看、再改；allowOverlap 可以不给，几点做完一定要给。 */
    @Test void service_tasks_are_extended_through_flat_bodies() throws Exception {
        var end = OffsetDateTime.parse("2026-12-25T05:40:00Z");
        when(workflows.getExtension("E", "S", "U", "W1", "T1"))
                .thenReturn(new ServiceTaskExtensionVO(end.minusMinutes(40), true, null));
        perform(get("/biz/x/beauty/service-task/extension/get").param("workOrderNo", "W1").param("taskNo", "T1"))
                .andExpect(jsonPath("$.overrun").value(true));
        verify(workflows).getExtension("E", "S", "U", "W1", "T1");
        String update = "/biz/x/beauty/service-task/extension/update";
        String task = "{\"workOrderNo\":\"W1\",\"taskNo\":\"T1\",\"expectedTaskRevision\":3";
        String until = task + ",\"endAt\":\"2026-12-25T13:40:00+08:00\"";
        perform(json(update, until + "}")).andExpect(status().isOk());
        perform(json(update, until + ",\"allowOverlap\":true}")).andExpect(status().isOk());
        for (var allow : new Boolean[] {null, true}) {
            verify(workflows).updateExtension(eq("E"), eq("S"), eq("U"), eq("W1"), eq("T1"), argThat(req ->
                    req.expectedTaskRevision() == 3 && req.endAt().isEqual(end) && allow == req.allowOverlap()),
                    eq("K1"));
        }
        perform(json(update, task + "}")).andExpect(jsonPath("$.code").value(10400));
        perform(json(update, until + "}").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verifyNoMoreInteractions(workflows);
    }

    /** 房间、班表、技能的维护（同上）。 */
    @Test void store_resources_are_maintained_by_store_managers() throws Exception {
        assertThat(BizStoreResourceController.class.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("@perm.canBiz('biz:store')");
        perform(get("/biz/x/beauty/resource/list")).andExpect(status().isOk());
        verify(resources).resources("E", "S");
        perform(json("/biz/x/beauty/resource/create", "{\"type\":\"ROOM\",\"name\":\"一号房\",\"capacity\":1}"))
                .andExpect(status().isOk());
        verify(resources).createResource("E", "S", "U", new CreateStoreResourceReq("ROOM", "一号房", 1), "K1");
        perform(get("/biz/x/beauty/schedule/get").param("personnelNo", "P1")).andExpect(status().isOk());
        verify(resources).schedule("E", "S", "P1", null);
        perform(json("/biz/x/beauty/schedule/update", "{\"personnelNo\":\"P1\",\"expectedRevision\":0,\"rules\":"
                + "[{\"weekdays\":[1,2],\"start\":\"10:00\",\"end\":\"21:00\"}]}")).andExpect(status().isOk());
        verify(resources).updateSchedule("E", "S", new UpdateWeeklyScheduleReq("P1", null, 0,
                List.of(new UpdateWeeklyScheduleReq.Rule(List.of(1, 2), "10:00", "21:00"))));
        perform(json("/biz/x/beauty/skill/update",
                "{\"personnelNo\":\"P1\",\"expectedRevision\":1,\"goodsNos\":[\"G\"]}"))
                .andExpect(status().isOk());
        verify(resources).updateSkills("E", "S", "U", new UpdatePersonnelSkillsReq("P1", 1, List.of("G")));

        // 技师资源不能手工建；人与房间只给一个；时刻五分钟一格
        perform(json("/biz/x/beauty/resource/create", "{\"type\":\"STAFF\",\"name\":\"甲\",\"capacity\":1}"))
                .andExpect(jsonPath("$.code").value(10400));
        for (String body : List.of("{\"personnelNo\":\"P1\",\"resourceNo\":\"R1\",\"expectedRevision\":0,\"rules\":[]}",
                "{\"expectedRevision\":0,\"rules\":[]}", "{\"personnelNo\":\"P1\",\"expectedRevision\":0,\"rules\":"
                        + "[{\"weekdays\":[1],\"start\":\"10:03\",\"end\":\"21:00\"}]}",
                "{\"personnelNo\":\"P1\",\"expectedRevision\":0,\"rules\":"
                        + "[{\"weekdays\":[8],\"start\":\"10:00\",\"end\":\"21:00\"}]}"))
            perform(json("/biz/x/beauty/schedule/update", body)).andExpect(jsonPath("$.code").value(10400));
        verifyNoMoreInteractions(resources);
    }

    /** 请假、停约（TDD-美业请假与停用技师）：设与撤要店铺管理，门店只取当前认证上下文。 */
    @Test void schedule_exceptions_are_set_by_store_managers() throws Exception {
        for (String method : List.of("list", "create", "cancel"))
            assertThat(Arrays.stream(BizScheduleExceptionController.class.getMethods())
                    .filter(m -> m.getName().equals(method)).findFirst().orElseThrow()
                    .getAnnotation(PreAuthorize.class).value()).isEqualTo("@perm.canBiz('biz:store')");
        var day = LocalDate.parse("2026-12-25");
        perform(get("/biz/x/beauty/schedule-exception/list")).andExpect(status().isOk());
        verify(scheduleExceptions).list("E", "S");
        perform(json("/biz/x/beauty/schedule-exception/create", "{\"personnelNo\":\"P1\",\"startDate\":\"2026-12-25\","
                + "\"endDate\":\"2026-12-25\",\"start\":\"00:00\",\"end\":\"00:00\",\"reason\":\"請假\"}"))
                .andExpect(status().isOk());
        verify(scheduleExceptions).create("E", "S", "U",
                new CreateScheduleExceptionReq("P1", day, day, "00:00", "00:00", "請假"), "K1");
        perform(json("/biz/x/beauty/schedule-exception/cancel", "{\"exceptionNo\":\"X1\"}")).andExpect(status().isOk());
        verify(scheduleExceptions).cancel("E", "S", "X1");

        // 末日早于首日、超过 366 天、没写原因、时刻不在五分钟格上、缺日期
        String body = "{\"startDate\":\"%s\",\"endDate\":\"%s\",\"start\":\"%s\",\"end\":\"00:00\",\"reason\":\"%s\"}";
        for (String bad : List.of(body.formatted("2026-12-25", "2026-12-24", "00:00", "盤點"),
                body.formatted("2026-12-25", "2027-12-26", "00:00", "盤點"),
                body.formatted("2026-12-25", "2026-12-25", "00:00", " "),
                body.formatted("2026-12-25", "2026-12-25", "00:03", "盤點"),
                "{\"start\":\"00:00\",\"end\":\"00:00\",\"reason\":\"r\"}"))
            perform(json("/biz/x/beauty/schedule-exception/create", bad)).andExpect(jsonPath("$.code").value(10400));
        perform(json("/biz/x/beauty/schedule-exception/cancel", "{}")).andExpect(jsonPath("$.code").value(10400));
        perform(json("/biz/x/beauty/schedule-exception/cancel", "{\"exceptionNo\":\"X1\"}")
                .header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verifyNoMoreInteractions(scheduleExceptions);
    }

    /** 全店排程：日期可以不给；写错的日期 400，别的店 403。权限在服务层判。 */
    @Test void schedule_board_takes_an_optional_date() throws Exception {
        perform(get("/biz/x/beauty/schedule-board/get")).andExpect(status().isOk());
        verify(scheduleBoards).board("E", "S", "U", null);
        perform(get("/biz/x/beauty/schedule-board/get").param("date", "2026-12-25")).andExpect(status().isOk());
        verify(scheduleBoards).board("E", "S", "U", LocalDate.parse("2026-12-25"));
        perform(get("/biz/x/beauty/schedule-board/get").param("date", "25/12"))
                .andExpect(jsonPath("$.code").value(10400));
        perform(get("/biz/x/beauty/schedule-board/get").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verifyNoMoreInteractions(scheduleBoards);
    }

    /** 技师简表：只看当前门店；没有电话之类的字段。 */
    @Test void staff_list_is_scoped_to_the_current_store() throws Exception {
        when(staffDirectory.list("E", "S", "U", false)).thenReturn(List.of(new StaffBriefVO("P1", "Amy",
                List.of(new StaffBriefVO.Skill("G1", null)), true)));
        perform(get("/biz/x/beauty/staff/list")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].personnelNo").value("P1")).andExpect(jsonPath("$[0].name").value("Amy"))
                .andExpect(jsonPath("$[0].services[0].goodsNo").value("G1"))
                .andExpect(jsonPath("$[0].onDuty").value(true)).andExpect(jsonPath("$[0].schedulable").value(true)).andExpect(jsonPath("$[0].length()").value(5));
        perform(get("/biz/x/beauty/staff/list").param("includeUnschedulable", "true")).andExpect(status().isOk());
        perform(get("/biz/x/beauty/staff/list").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verify(staffDirectory).list("E", "S", "U", false);
        verify(staffDirectory).list("E", "S", "U", true);
        verifyNoMoreInteractions(staffDirectory);
    }

    /** 顾客选技师的名单：不用登录，只有称呼和会做的项目。 */
    @Test void public_staff_list_only_has_names_and_services() throws Exception {
        when(staffDirectory.listPublic("S")).thenReturn(List.of(new PublicStaffVO("P1", "Amy",
                List.of(new StaffBriefVO.Skill("G1", null)))));
        mvc.perform(get("/mp/x/beauty/staff/list").param("storeNo", "S")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Amy"))
                .andExpect(jsonPath("$[0].services[0].goodsNo").value("G1"))
                .andExpect(jsonPath("$[0].length()").value(3));
    }

    /** 顾客查可约时段：不带预约号的不用登录，带了的要登录。 */
    @Test void own_appointment_needs_a_login_when_asking_for_times() throws Exception {
        String body = "{\"storeNo\":\"S\",\"items\":[{\"skuNo\":\"SKU\",\"qty\":1}],"
                + "\"from\":\"2026-12-24T01:00:00Z\",\"to\":\"2026-12-24T02:00:00Z\"%s}";
        var path = "/mp/x/beauty/availability/list";
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body.formatted("")))
                .andExpect(status().isOk());
        verify(availability).queryPublicAvailability(any());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted(",\"appointmentNo\":\"A1\""))).andExpect(jsonPath("$.code").value(10401));
        verifyNoMoreInteractions(availability);
    }

    /** 接待异常：默认只列没了结的；了结选「其他」要写备注。 */
    @Test void reception_exceptions_are_listed_and_resolved() throws Exception {
        perform(get("/biz/x/beauty/reception-exception/list")).andExpect(status().isOk());
        verify(receptions).listReceptionExceptions("E", "S", "U", true, null);
        perform(get("/biz/x/beauty/reception-exception/list").param("open", "false").param("appointmentNo", "BA1"))
                .andExpect(status().isOk());
        verify(receptions).listReceptionExceptions("E", "S", "U", false, "BA1");
        perform(json("/biz/x/beauty/reception-exception/resolve", "{\"requestNo\":\"R1\",\"resolution\":\"KEPT\"}"))
                .andExpect(status().isOk());
        verify(receptions).resolveReceptionException("E", "S", "U",
                new ResolveReceptionExceptionReq("R1", "KEPT", null));
        for (String body : List.of("{\"requestNo\":\"R1\",\"resolution\":\"OTHER\"}",
                "{\"requestNo\":\"R1\",\"resolution\":\"DONE\"}", "{\"resolution\":\"KEPT\"}")) {
            perform(json("/biz/x/beauty/reception-exception/resolve", body))
                    .andExpect(jsonPath("$.code").value(10400));
        }
        verifyNoMoreInteractions(receptions);
    }

    /** 换机器接着结账：按服务单查，按送审号续。 */
    @Test void active_checkouts_are_listed_and_resumed() throws Exception {
        perform(get("/biz/x/beauty/service-submission/list").param("workOrderNo", "WO1")).andExpect(status().isOk());
        verify(submissions).listActive("E", "S", "U", "WO1");
        perform(json("/biz/x/beauty/service-submission/resume", "{\"submissionNo\":\"SUB\"}"))
                .andExpect(status().isOk());
        verify(submissions).resume("E", "S", "U", "SUB");
        perform(get("/biz/x/beauty/service-submission/list")).andExpect(jsonPath("$.code").value(10400));
        perform(json("/biz/x/beauty/service-submission/resume", "{}")).andExpect(jsonPath("$.code").value(10400));
        verifyNoMoreInteractions(submissions);
    }

    /** 补登记顾客：会员号与散客登记号恰好给一个。 */
    @Test void appointment_customer_takes_exactly_one_reference() throws Exception {
        perform(json("/biz/x/beauty/appointment/customer/update",
                "{\"appointmentNo\":\"BA1\",\"expectedRevision\":2,\"memberNo\":\"M1\"}")).andExpect(status().isOk());
        verify(appointments).registerCustomer("E", "S", "U", new RegisterAppointmentCustomerReq("BA1", 2L, "M1", null));
        for (String who : List.of("", ",\"memberNo\":\"M1\",\"guestNo\":\"G1\"")) {
            perform(json("/biz/x/beauty/appointment/customer/update",
                    "{\"appointmentNo\":\"BA1\",\"expectedRevision\":2" + who + "}"))
                    .andExpect(jsonPath("$.code").value(10400));
        }
        verifyNoMoreInteractions(appointments);
    }

    /** 预约清单：不给排序照旧，给了才正序，写错的 400。 */
    @Test void appointment_list_takes_an_optional_sort() throws Exception {
        perform(get("/biz/x/beauty/appointment/list").param("page", "1").param("size", "20"))
                .andExpect(status().isOk());
        verify(appointments).listAppointments("E", "S", "U",
                new AppointmentQuery(null, null, null, null, null, 1, 20, null, null));
        perform(get("/biz/x/beauty/appointment/list").param("sort", "START_ASC")).andExpect(status().isOk());
        verify(appointments).listAppointments("E", "S", "U",
                new AppointmentQuery(null, null, null, null, null, null, null, null, "START_ASC"));
        perform(get("/biz/x/beauty/appointment/list").param("sort", "NAME"))
                .andExpect(jsonPath("$.code").value(10400));
    }

    /** 当日概览：日期可以不给，别的店 403。 */
    @Test void day_overview_takes_an_optional_date() throws Exception {
        var day = LocalDate.parse("2026-12-25");
        when(dayOverviews.get("E", "S", "U", day)).thenReturn(new DayOverviewVO(day, "Asia/Taipei", 6, 5, 4, 3, 2, 1));
        String path = "/biz/x/beauty/day-overview/get";
        perform(get(path).param("date", "2026-12-25")).andExpect(jsonPath("$.date").value("2026-12-25"))
                .andExpect(jsonPath("$.booked").value(6)).andExpect(jsonPath("$.inService").value(2));
        perform(get(path)).andExpect(status().isOk());
        verify(dayOverviews).get("E", "S", "U", null);
        perform(get(path).header("X-Store-No", "FOREIGN")).andExpect(jsonPath("$.code").value(10403));
    }

    /** 技师本人的一天：日期可以不给，不收人员号；别的店 403。 */
    @Test void my_schedule_takes_only_a_date() throws Exception {
        String path = "/biz/x/beauty/my-schedule/get";
        perform(get(path).param("date", "2026-12-25")).andExpect(status().isOk());
        verify(scheduleBoards).mine("E", "S", "U", LocalDate.parse("2026-12-25"));
        perform(get(path)).andExpect(status().isOk());
        verify(scheduleBoards).mine("E", "S", "U", null);
        perform(get(path).header("X-Store-No", "FOREIGN")).andExpect(jsonPath("$.code").value(10403));
    }

    /** 服务历史：商家按会员号查本店，顾客只查自己；一页最多 50。 */
    @Test void service_history_is_paged_per_member_or_self() throws Exception {
        when(histories.ofMember("E", "S", "U", "M1", 1, 20)).thenReturn(new PageData<>(List.of(new ServiceHistoryVO(
                "W1", "A1", "S", "FINISHED", Instant.parse("2026-12-25T10:00:00Z"), null, null, List.of(), null)),
                1, 1, 20));
        String path = "/biz/x/beauty/service-history/list";
        perform(get(path).param("memberNo", "M1")).andExpect(jsonPath("$.records[0].workOrderNo").value("W1"))
                .andExpect(jsonPath("$.records[0].openedAt").value("2026-12-25T10:00:00Z"));
        perform(get(path).param("memberNo", "M1").param("size", "51")).andExpect(jsonPath("$.code").value(10400));
        perform(get(path).param("memberNo", " ")).andExpect(jsonPath("$.code").value(10400));
        perform(get(path).param("memberNo", "M1").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        perform(get("/mp/x/beauty/service-history/list").param("page", "2")).andExpect(status().isOk());
        verify(histories).mine("U", 2, 20);
    }

    /** 隔天没收尾的：分页，一页最多 100；别的店 403。 */
    @Test void stale_appointments_are_paged_for_the_current_store() throws Exception {
        when(staleAppointments.list("E", "S", "U", 1, 20)).thenReturn(new PageData<>(List.of(
                new StaleAppointmentVO(StaleAppointmentVO.NOT_ARRIVED, null)), 1, 1, 20));
        String path = "/biz/x/beauty/stale-appointment/list";
        perform(get(path)).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.records[0].kind").value("NOT_ARRIVED"));
        perform(get(path).param("page", "2").param("size", "100")).andExpect(status().isOk());
        verify(staleAppointments).list("E", "S", "U", 2, 100);
        perform(get(path).param("size", "101")).andExpect(jsonPath("$.code").value(10400));
        perform(get(path).param("page", "0")).andExpect(jsonPath("$.code").value(10400));
        perform(get(path).header("X-Store-No", "FOREIGN")).andExpect(jsonPath("$.code").value(10403));
    }

    /** 操作记录：商家与门店只认登录身份，参数里写别的店不起作用，头里写别的店拒绝；一页最多 50。 */
    @Test void store_audit_scope_comes_from_the_login() throws Exception {
        when(audits.list("E", "S", "U", new StoreAuditQuery(null, null, null, null), 1, 20))
                .thenReturn(new PageData<>(List.of(new StoreAuditVO("BEAUTY_TASK_ASSIGN", "換技師", false, "小美", "W1",
                        "W1", null, null, "P1", "P2", "Amy", null, Instant.parse("2026-12-25T10:00:00Z"))), 1, 1, 20));
        String path = "/biz/x/beauty/audit-log/list";
        perform(get(path).param("storeNo", "FOREIGN").param("entityNo", "FOREIGN"))
                .andExpect(jsonPath("$.records[0].refNo").value("W1"))
                .andExpect(jsonPath("$.records[0].fromPersonnelName").value("Amy"))
                .andExpect(jsonPath("$.records[0].toPersonnelName").value(nullValue()))
                .andExpect(jsonPath("$.records[0].at").value("2026-12-25T10:00:00Z"));
        verify(audits).list("E", "S", "U", new StoreAuditQuery(null, null, null, null), 1, 20);
        perform(get(path).param("action", "BEAUTY_TASK_ASSIGN").param("refNo", "W1")
                .param("from", "2026-12-01T00:00:00+08:00").param("to", "2026-12-02T00:00:00+08:00")
                .param("page", "2").param("size", "50")).andExpect(status().isOk());
        verify(audits).list("E", "S", "U", new StoreAuditQuery("BEAUTY_TASK_ASSIGN", "W1",
                OffsetDateTime.parse("2026-12-01T00:00:00+08:00"), OffsetDateTime.parse("2026-12-02T00:00:00+08:00")),
                2, 50);
        perform(get(path).param("size", "51")).andExpect(jsonPath("$.code").value(10400));
        perform(get(path).param("refNo", "W1 OR 1")).andExpect(jsonPath("$.code").value(10400));
        perform(get(path).header("X-Store-No", "FOREIGN")).andExpect(jsonPath("$.code").value(10403));
        verifyNoMoreInteractions(audits);
    }

    /** 受影响的预约：三种查法都从查询串取；日期时刻要么四个都给，要么都不给。权限在服务层判。 */
    @Test void affected_appointments_are_queried_three_ways() throws Exception {
        var day = LocalDate.parse("2026-12-25");
        when(scheduleExceptions.affected("E", "S", "U", new AffectedAppointmentQuery(null, null, null, null, null)))
                .thenReturn(List.of(new AffectedAppointmentVO("A1", null, "CONFIRMED",
                        Instant.parse("2026-12-25T10:00:00Z"), Instant.parse("2026-12-25T10:20:00Z"), "P1",
                        AffectedAppointmentVO.STAFF_LEAVE)));
        String path = "/biz/x/beauty/affected-appointment/list";
        perform(get(path)).andExpect(jsonPath("$[0].appointmentNo").value("A1"))
                .andExpect(jsonPath("$[0].startAt").value("2026-12-25T10:00:00Z"))
                .andExpect(jsonPath("$[0].cause").value("STAFF_LEAVE"));
        perform(get(path).param("personnelNo", "P1")).andExpect(status().isOk());
        verify(scheduleExceptions).affected("E", "S", "U", new AffectedAppointmentQuery("P1", null, null, null, null));
        perform(get(path).param("startDate", "2026-12-25").param("endDate", "2026-12-25").param("start", "10:00")
                .param("end", "12:00")).andExpect(status().isOk());
        verify(scheduleExceptions).affected("E", "S", "U",
                new AffectedAppointmentQuery(null, day, day, "10:00", "12:00"));
        perform(get(path).param("startDate", "2026-12-25")).andExpect(jsonPath("$.code").value(10400));
        perform(get(path).param("startDate", "2026-12-25").param("endDate", "2026-12-24").param("start", "10:00")
                .param("end", "12:00")).andExpect(jsonPath("$.code").value(10400));
        perform(get(path).header("X-Store-No", "FOREIGN")).andExpect(jsonPath("$.code").value(10403));
    }

    /** 服务售后（TDD-美业售后与按量退）：编号从查询串 / body 取；格式不对 400，别的店 403。权限在服务层判。 */
    /** 第三批 AC12：看、印、补印自己的任务单；补印要请求键。 */
    @Test void own_task_tickets_are_listed_printed_and_reprinted() throws Exception {
        String base = "/biz/x/beauty/service-task-ticket/";
        when(tickets.list("E", "S", "U", "W1")).thenReturn(List.of(new TicketVO("SERVICE_START", "SERVICE_TASK", "F1",
                Instant.parse("2026-12-22T01:00:00Z"), null, null, null, List.of(), "T1")));
        perform(get(base + "list").param("workOrderNo", "W1")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].serviceTaskNo").value("T1"));
        perform(json(base + "print", "{\"workOrderNo\":\"W1\",\"taskNo\":\"T1\"}")).andExpect(status().isOk());
        verify(tickets).print("E", "S", "U", new PrintServiceTaskTicketReq("W1", "T1"));
        perform(json(base + "reprint", "{\"workOrderNo\":\"W1\",\"taskNo\":\"T1\",\"reason\":\"卡紙\"}"))
                .andExpect(status().isOk());
        verify(tickets).reprint("E", "S", "U", new ReprintServiceTaskTicketReq("W1", "T1", "卡紙"), "K1");
        perform(json(base + "print", "{\"workOrderNo\":\"W1\"}")).andExpect(jsonPath("$.code").value(10400));
        perform(get(base + "list").param("workOrderNo", "W1").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
    }

    @Test void service_aftersales_go_through_flat_bodies() throws Exception {
        String base = "/biz/x/beauty/service-aftersale/";
        perform(get(base + "quote/get").param("workOrderNo", "W1").param("taskNo", "T1")).andExpect(status().isOk());
        verify(aftersales).quote("E", "S", "U", "W1", "T1");
        perform(get(base + "list")).andExpect(status().isOk());
        verify(aftersales).list("E", "S", "U", false, null);
        perform(get(base + "list").param("open", "true").param("workOrderNo", "W1")).andExpect(status().isOk());
        verify(aftersales).list("E", "S", "U", true, "W1");
        perform(get(base + "get").param("aftersaleNo", "R1")).andExpect(status().isOk());
        verify(aftersales).get("E", "S", "U", "R1");

        String create = "{\"workOrderNo\":\"W1\",\"taskNo\":\"T1\",\"handling\":\"%s\",\"amountMinor\":%s,"
                + "\"reason\":\"%s\",\"images\":%s}";
        perform(json(base + "create", create.formatted("REFUND", 700, "敏感", "[\"E/S/aftersale/1.jpg\"]")))
                .andExpect(status().isOk());
        verify(aftersales).create("E", "S", "U", new CreateServiceAftersaleReq("W1", "T1", "REFUND", 700L, "敏感",
                List.of("E/S/aftersale/1.jpg")), "K1");
        String target = "{\"aftersaleNo\":\"R1\",\"expectedRevision\":2";
        perform(json(base + "approve", target + ",\"amountMinor\":500}")).andExpect(status().isOk());
        verify(aftersales).approve("E", "S", "U", new ApproveServiceAftersaleReq("R1", 2, 500L));
        perform(json(base + "reject", target + ",\"comment\":\"已送贈品\"}")).andExpect(status().isOk());
        verify(aftersales).reject("E", "S", "U", new RejectServiceAftersaleReq("R1", 2, "已送贈品"));
        perform(json(base + "retry", target + "}")).andExpect(status().isOk());
        verify(aftersales).retry("E", "S", "U", new ServiceAftersaleActionReq("R1", 2));
        perform(json(base + "complete", target + "}")).andExpect(status().isOk());
        verify(aftersales).complete("E", "S", "U", new ServiceAftersaleActionReq("R1", 2));

        perform(json(base + "close", target + ",\"reason\":\"已退現金\"}")).andExpect(status().isOk());
        verify(aftersales).close("E", "S", "U", new CloseServiceAftersaleReq("R1", 2, "已退現金"));
        perform(json(base + "close", target + "}")).andExpect(jsonPath("$.code").value(10400));

        // 处理方式不认识、金额不是正数、没写原因、照片传了空的；没批不写原因
        for (String bad : List.of(create.formatted("SWAP", 700, "r", "[]"), create.formatted("REFUND", 0, "r", "[]"),
                create.formatted("REFUND", 700, " ", "[]"), create.formatted("REFUND", 700, "r", "null"),
                create.formatted("REFUND", 700, "r", "[\"1\",\"2\",\"3\",\"4\",\"5\",\"6\",\"7\"]")))
            perform(json(base + "create", bad)).andExpect(jsonPath("$.code").value(10400));
        perform(json(base + "reject", target + "}")).andExpect(jsonPath("$.code").value(10400));
        perform(json(base + "approve", target + "}").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verifyNoMoreInteractions(aftersales);
    }

    @Test void legacy_paths_are_gone() throws Exception {
        perform(get("/biz/x/beauty/appointments/A1")).andExpect(status().isNotFound());
        perform(json("/biz/x/beauty/appointments/A1/cancellations", "{\"expectedRevision\":3,\"reason\":\"r\"}"))
                .andExpect(status().isNotFound());
        perform(get("/biz/x/beauty/operations/O1")).andExpect(status().isNotFound());
        verifyNoInteractions(appointments, operationReads);
    }

    /** 旧结账退场时一并去掉的两条端点（TDD-美业与零售隔离 任务 A）。 */
    @Test void retired_checkout_paths_are_gone() throws Exception {
        perform(json("/biz/x/beauty/work-order/task-preparations", "{\"workOrderNo\":\"W1\",\"taskNo\":\"T1\"}"))
                .andExpect(status().isNotFound());
        perform(json("/biz/x/beauty/service-submission/recovery-requests",
                "{\"submissionNo\":\"SUB\",\"expectedRevision\":1,\"reason\":\"r\"}"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(workOrders, submissions);
    }

    private static MockHttpServletRequestBuilder json(String path, String body) {
        return post(path).contentType("application/json").header("Idempotency-Key", "K1").content(body);
    }

    private ResultActions perform(RequestBuilder request) {
        var user = LoginUser.merchantByUser("U", "u");
        return DelegatedIdentityContext.call(new DelegatedIdentity(user.tenantNo(), user.realm().name(),
                user.subjectKind().name(), user.userNo()), () -> {
                    try { return mvc.perform(request); } catch (Exception e) { throw new RuntimeException(e); }
                });
    }
}
