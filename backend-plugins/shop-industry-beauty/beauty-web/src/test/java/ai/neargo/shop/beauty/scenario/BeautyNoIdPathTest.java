package ai.neargo.shop.beauty.scenario;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.api.biz.BizAppointmentController;
import ai.neargo.shop.beauty.api.biz.BizServiceOperationController;
import ai.neargo.shop.beauty.api.biz.BizWorkOrderController;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.PrepareServiceTaskReq;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.beauty.service.ServiceTaskPreparationService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 美业路径不放编号（TDD-美业接口路径不放编号）：新路径从查询串 / body 取编号，与旧路径调同一服务。 */
class BeautyNoIdPathTest {
    private final AppointmentService appointments = mock(AppointmentService.class);
    private final WorkOrderService workOrders = mock(WorkOrderService.class);
    private final ServiceTaskPreparationService preparations = mock(ServiceTaskPreparationService.class);
    private final ServiceOperationQueryService operationReads = mock(ServiceOperationQueryService.class);
    private final ServiceOperationRecoveryService recoveries = mock(ServiceOperationRecoveryService.class);
    private MockMvc mvc;

    @BeforeEach void setUp() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var directory = mock(StoreDirectoryPort.class);
        when(directory.cards(any())).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard(
                "S", "store", "E", null, "ACTIVE", true, "", "", null, null, 0, 0)));
        beans.registerSingleton("appointments", appointments);
        beans.registerSingleton("workOrders", workOrders);
        beans.registerSingleton("preparations", preparations);
        beans.registerSingleton("operationReads", operationReads);
        beans.registerSingleton("recoveries", recoveries);
        beans.registerSingleton("directory", directory);
        var stores = beans.getBeanProvider(StoreDirectoryPort.class);
        var workOrderController = new BizWorkOrderController(beans.getBeanProvider(WorkOrderService.class), stores);
        Method setter = BizWorkOrderController.class.getDeclaredMethod("setTaskPreparations",
                org.springframework.beans.factory.ObjectProvider.class);
        setter.setAccessible(true);
        setter.invoke(workOrderController, beans.getBeanProvider(ServiceTaskPreparationService.class));
        mvc = MockMvcBuilders.standaloneSetup(
                        new BizAppointmentController(beans.getBeanProvider(AppointmentService.class), stores),
                        workOrderController,
                        new BizServiceOperationController(beans.getBeanProvider(ServiceOperationQueryService.class),
                                beans.getBeanProvider(ServiceOperationRecoveryService.class), stores))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("S"), "S", false));
    }

    @AfterEach void tearDown() { BizContext.clear(); }

    @Test void get_paths_take_number_from_query() throws Exception {
        perform(get("/biz/x/beauty/appointment").param("appointmentNo", "A1")).andExpect(status().isOk());
        perform(get("/biz/x/beauty/work-order").param("workOrderNo", "W1")).andExpect(status().isOk());
        perform(get("/biz/x/beauty/work-order/bill").param("workOrderNo", "W1")).andExpect(status().isOk());
        perform(get("/biz/x/beauty/operation").param("operationNo", "O1")).andExpect(status().isOk());
        verify(appointments).getAppointment("E", "S", "U", "A1");
        verify(workOrders).getWorkOrder("E", "S", "U", "W1");
        verify(workOrders).getBill("E", "S", "U", "W1");
        verify(operationReads).getOperation("E", "S", "U", "O1");
    }

    @Test void write_paths_take_number_from_body() throws Exception {
        perform(json("/biz/x/beauty/appointment/cancellations",
                "{\"appointmentNo\":\"A1\",\"expectedRevision\":3,\"reason\":\"客人改期\"}"))
                .andExpect(status().isOk());
        verify(appointments).cancelAppointment("E", "S", "U", "A1", new CancelAppointmentReq(3L, "客人改期"), "K1");

        perform(json("/biz/x/beauty/work-order/task-preparations",
                "{\"workOrderNo\":\"W1\",\"taskNo\":\"T1\",\"expectedTaskRevision\":0,"
                        + "\"expectedBindingRevision\":1,\"expectedScopeRevision\":1}"))
                .andExpect(status().isOk());
        verify(preparations).prepareTask("E", "S", "U", "W1", "T1", new PrepareServiceTaskReq(0, 1, 1), "K1");

        perform(json("/biz/x/beauty/operation/recoveries", "{\"operationNo\":\"O1\"}")).andExpect(status().isOk());
        verify(recoveries).recoverOperation("E", "S", "U", "O1");
    }

    @Test void flat_body_keeps_strict_unknown_field_rejection() throws Exception {
        perform(json("/biz/x/beauty/appointment/work-orders",
                "{\"appointmentNo\":\"A1\",\"expectedRevision\":1,\"injected\":true}"))
                .andExpect(jsonPath("$.code").value(10400));
        verifyNoInteractions(appointments);
        perform(json("/biz/x/beauty/appointment/work-orders", "{\"appointmentNo\":\"A1\",\"expectedRevision\":1}"))
                .andExpect(status().isOk());
        verify(appointments).openWorkOrderFromAppointment("E", "S", "U", "A1",
                new OpenAppointmentWorkOrderReq(1L, List.of()), "K1");
    }

    @Test void missing_number_is_400() throws Exception {
        perform(get("/biz/x/beauty/appointment")).andExpect(jsonPath("$.code").value(10400));
        perform(json("/biz/x/beauty/appointment/cancellations", "{\"expectedRevision\":3,\"reason\":\"r\"}"))
                .andExpect(jsonPath("$.code").value(10400));
        perform(json("/biz/x/beauty/work-order/service-submissions", "{\"expectedRevision\":1,"
                + "\"expectedScopeRevision\":1,\"tasks\":[],\"additions\":[]}"))
                .andExpect(jsonPath("$.code").value(10400));
        verifyNoInteractions(appointments, workOrders);
    }

    @Test void foreign_store_header_is_rejected_on_new_path() throws Exception {
        perform(get("/biz/x/beauty/appointment").param("appointmentNo", "A1").header("X-Store-No", "FOREIGN"))
                .andExpect(jsonPath("$.code").value(10403));
        verifyNoInteractions(appointments);
    }

    @Test void legacy_paths_still_work() throws Exception {
        perform(get("/biz/x/beauty/appointments/A1")).andExpect(status().isOk());
        perform(json("/biz/x/beauty/appointments/A1/cancellations", "{\"expectedRevision\":3,\"reason\":\"r\"}"))
                .andExpect(status().isOk());
        perform(get("/biz/x/beauty/operations/O1")).andExpect(status().isOk());
        verify(appointments).getAppointment("E", "S", "U", "A1");
        verify(appointments).cancelAppointment("E", "S", "U", "A1", new CancelAppointmentReq(3L, "r"), "K1");
        verify(operationReads).getOperation("E", "S", "U", "O1");
    }

    private static RequestBuilder json(String path, String body) {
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
