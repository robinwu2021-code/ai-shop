package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.beauty.api.mp.MpItemProposalController;
import ai.neargo.shop.beauty.api.mp.MpWorkOrderPassController;
import ai.neargo.shop.beauty.dto.RedeemWorkOrderPassReq;
import ai.neargo.shop.beauty.dto.RedeemedWorkOrderVO;
import ai.neargo.shop.beauty.dto.WorkOrderPassVO;
import ai.neargo.shop.beauty.service.ItemProposalService;
import ai.neargo.shop.beauty.service.WorkOrderPassService;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO;
import ai.neargo.shop.beauty.dto.PayMyWorkOrderReq;
import ai.neargo.shop.beauty.dto.WorkOrderPaymentLinkVO;
import ai.neargo.shop.beauty.api.mp.MpWorkOrderController;
import ai.neargo.shop.common.ErrorCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
import ai.neargo.shop.beauty.api.biz.BizServiceOperationController;
import ai.neargo.shop.beauty.api.biz.BizAppointmentController;
import ai.neargo.shop.beauty.api.biz.BizAvailabilityController;
import ai.neargo.shop.beauty.api.mp.MpAppointmentController;
import ai.neargo.shop.beauty.api.mp.MpAvailabilityController;
import ai.neargo.shop.beauty.dto.OperationVO;
import ai.neargo.shop.beauty.dto.PublicAvailabilityVO;
import ai.neargo.shop.beauty.service.AppointmentAvailabilityService;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** No security gate protects /mp: each private controller must still require the real consumer namespace. */
class BeautyBookingIngressTest {
    @Test void permitAllPrivateListStillRequiresConsumerUsrAndUsesOnlyCurrentUser() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var appointments = mock(AppointmentService.class);
        beans.registerSingleton("appointments", appointments);
        when(appointments.listMyAppointments(anyString(), any())).thenAnswer(i -> {
            assertThat((String) i.getArgument(0)).isEqualTo("C"); return PageData.empty(1, 20);
        });
        var mvc = MockMvcBuilders.standaloneSetup(new MpAppointmentController(
                beans.getBeanProvider(AppointmentService.class))).setControllerAdvice(new
                        GlobalExceptionHandler()).build();
        mvc.perform(get("/mp/x/beauty/appointment/list")).andExpect(status().isUnauthorized());
        verifyNoInteractions(appointments);
        for (LoginUser user : List.of(LoginUser.merchant("M", "m"), LoginUser.merchantByUser("B", "b"))) {
            DelegatedIdentityContext.call(identity(user), () -> {
                try { mvc.perform(get("/mp/x/beauty/appointment/list")).andExpect(jsonPath("$.code").value(10403)); }
                catch (Exception e) { throw new RuntimeException(e); }
                return null;
            });
        }
        verifyNoInteractions(appointments);
        DelegatedIdentityContext.call(identity(LoginUser.consumer("C", "c")), () -> {
            try { mvc.perform(get("/mp/x/beauty/appointment/list").param("userNo", "VICTIM"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.records").isEmpty()); }
            catch (Exception e) { throw new RuntimeException(e); }
            return null;
        });
    }
    @Test void appointmentPaymentRequiresConsumerAndKeyAndUsesOnlyCurrentUser() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var appointments = mock(AppointmentService.class);
        beans.registerSingleton("appointments", appointments);
        when(appointments.payMyAppointment(anyString(), anyString(), anyString())).thenAnswer(i -> {
            assertThat((String) i.getArgument(0)).isEqualTo("C");
            assertThat((String) i.getArgument(1)).isEqualTo("BTAP1");
            assertThat((String) i.getArgument(2)).isEqualTo("K1");
            return new ai.neargo.shop.beauty.dto.AppointmentPaymentLinkVO("SO1", "https://pay/x", null);
        });
        var mvc = MockMvcBuilders.standaloneSetup(new MpAppointmentController(
                beans.getBeanProvider(AppointmentService.class))).setControllerAdvice(new
                        GlobalExceptionHandler()).build();
        String path = "/mp/x/beauty/appointment/pay";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType("application/json").content("{\"appointmentNo\":\"BTAP1\"}")
                .header("Idempotency-Key", "K1")).andExpect(status().isUnauthorized());
        DelegatedIdentityContext.call(identity(LoginUser.merchant("M", "m")), () -> {
            try { mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType("application/json").content("{\"appointmentNo\":\"BTAP1\"}")
                    .header("Idempotency-Key", "K1")).andExpect(jsonPath("$.code").value(10403)); }
            catch (Exception e) { throw new RuntimeException(e); }
            return null;
        });
        verifyNoInteractions(appointments);
        DelegatedIdentityContext.call(identity(LoginUser.consumer("C", "c")), () -> {
            try { mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType("application/json").content("{\"appointmentNo\":\"BTAP1\"}")
                    .header("Idempotency-Key", "K1")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.storeOrderNo").value("SO1"))
                    .andExpect(jsonPath("$.payUrl").value("https://pay/x")); }
            catch (Exception e) { throw new RuntimeException(e); }
            return null;
        });
    }
    /** 顾客账单与付款：只认登录的顾客，编号不在路径上，缺版本、缺金额、缺幂等键都到不了业务。 */
    @Test void workOrderBillAndPaymentUseOnlyTheCurrentCustomer() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var checkout = mock(CustomerCheckoutService.class);
        when(checkout.bill("C", "BTWO1")).thenReturn(new MyWorkOrderBillVO("BTWO1", 3, "TWD", List.of(), 1000L, 0, 0,
                MyWorkOrderBillVO.PAYABLE, null, null, null, "信義店", "Asia/Taipei"));
        when(checkout.pay("C", new PayMyWorkOrderReq("BTWO1", 3L, 1000L), "K1")).thenReturn(
                new WorkOrderPaymentLinkVO("SO1", "https://pay/x", null, 1000, 0));
        var mvc = MockMvcBuilders.standaloneSetup(new MpWorkOrderController(
                beans.getBeanProvider(WorkOrderService.class), beans.getBeanProvider(CustomerCheckoutService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        String body = "{\"workOrderNo\":\"BTWO1\",\"expectedRevision\":3,\"expectedDueMinor\":1000}";
        var bill = get("/mp/x/beauty/work-order/bill").param("workOrderNo", "BTWO1");
        mvc.perform(bill).andExpect(status().isUnauthorized());
        as(LoginUser.consumer("C", "c"), () -> mvc.perform(bill)
                .andExpect(jsonPath("$.code").value(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE.code())));
        beans.registerSingleton("checkout", checkout);
        as(LoginUser.merchant("M", "m"), () -> {
            mvc.perform(bill).andExpect(jsonPath("$.code").value(10403));
            mvc.perform(payment(body).header("Idempotency-Key", "K1")).andExpect(jsonPath("$.code").value(10403));
        });
        as(LoginUser.consumer("C", "c"), () -> {
            for (String broken : List.of("{\"workOrderNo\":\"BTWO1\",\"expectedRevision\":3}",
                    "{\"workOrderNo\":\"BTWO1\",\"expectedDueMinor\":1000}",
                    "{\"expectedRevision\":3,\"expectedDueMinor\":1000}",
                    "{\"workOrderNo\":\"BTWO1\",\"expectedRevision\":3,\"expectedDueMinor\":-1}")) {
                mvc.perform(payment(broken).header("Idempotency-Key", "K1"))
                        .andExpect(jsonPath("$.code").value(10400));
            }
            mvc.perform(payment(body)).andExpect(jsonPath("$.code").value(10400));
        });
        verifyNoInteractions(checkout);
        as(LoginUser.consumer("C", "c"), () -> {
            mvc.perform(bill).andExpect(jsonPath("$.dueMinor").value(1000))
                    .andExpect(jsonPath("$.storeName").value("信義店"))
                    .andExpect(jsonPath("$.timezone").value("Asia/Taipei"))
                    .andExpect(jsonPath("$.blockReason").doesNotExist());
            mvc.perform(payment(body).header("Idempotency-Key", "K1"))
                    .andExpect(jsonPath("$.storeOrderNo").value("SO1")).andExpect(jsonPath("$.payMinor").value(1000));
        });
    }
    /** 同意、不同意加项：要登录，只传加项号；美业单独部署时回「暂时不可用」。 */
    @Test void decidingAnAddedItemUsesOnlyTheCurrentCustomer() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var proposals = mock(ItemProposalService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new MpItemProposalController(
                beans.getBeanProvider(ItemProposalService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        var confirm = post("/mp/x/beauty/item-proposal/confirm").contentType("application/json")
                .content("{\"proposalNo\":\"P1\",\"userNo\":\"VICTIM\"}");
        var decline = post("/mp/x/beauty/item-proposal/decline").contentType("application/json")
                .content("{\"proposalNo\":\"P1\"}");
        as(LoginUser.consumer("C", "c"), () -> mvc.perform(confirm)
                .andExpect(jsonPath("$.code").value(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE.code())));
        beans.registerSingleton("proposals", proposals);
        mvc.perform(confirm).andExpect(status().isUnauthorized());
        mvc.perform(decline).andExpect(status().isUnauthorized());
        as(LoginUser.consumer("C", "c"), () -> mvc.perform(post("/mp/x/beauty/item-proposal/confirm")
                .contentType("application/json").content("{}")).andExpect(jsonPath("$.code").value(10400)));
        verifyNoInteractions(proposals);
        as(LoginUser.consumer("C", "c"), () -> {
            mvc.perform(confirm).andExpect(status().isOk());
            mvc.perform(decline).andExpect(status().isOk());
        });
        verify(proposals).confirm("C", "P1");
        verify(proposals).decline("C", "P1");
    }
    /** 兑换服务单码：要登录的顾客；码不会出现在日志用的文字里。 */
    @Test void redeemingAPassNeedsAConsumer() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var passes = mock(WorkOrderPassService.class);
        beans.registerSingleton("passes", passes);
        when(passes.redeem("C", "SECRET")).thenReturn(new RedeemedWorkOrderVO("BTWO1", null, "信義店", null));
        var mvc = MockMvcBuilders.standaloneSetup(new MpWorkOrderPassController(
                beans.getBeanProvider(WorkOrderPassService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        var redeem = post("/mp/x/beauty/work-order-pass/redeem").contentType("application/json")
                .content("{\"code\":\"SECRET\"}");
        mvc.perform(redeem).andExpect(status().isUnauthorized());
        verifyNoInteractions(passes);
        as(LoginUser.consumer("C", "c"), () -> {
            mvc.perform(redeem).andExpect(jsonPath("$.workOrderNo").value("BTWO1"))
                    .andExpect(jsonPath("$.storeName").value("信義店"))
                    .andExpect(jsonPath("$.timezone").doesNotExist());
            mvc.perform(post("/mp/x/beauty/work-order-pass/redeem").contentType("application/json").content("{}"))
                    .andExpect(jsonPath("$.code").value(10400));
        });
        assertThat(new RedeemWorkOrderPassReq("SECRET").toString()).doesNotContain("SECRET");
        assertThat(new WorkOrderPassVO("W", "SECRET", null).toString()).doesNotContain("SECRET");
    }
    private interface Steps { void run() throws Exception; }
    private static MockHttpServletRequestBuilder payment(String body) {
        return post("/mp/x/beauty/work-order/pay").contentType("application/json").content(body);
    }
    private void as(LoginUser user, Steps steps) {
        DelegatedIdentityContext.call(identity(user), () -> {
            try { steps.run(); }
            catch (Exception e) { throw new RuntimeException(e); }
            return null;
        });
    }
    @Test void publicAvailabilityRemainsAnonymous() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var availability = mock(AppointmentAvailabilityService.class);
        when(availability.queryPublicAvailability(any())).thenReturn(
                new PublicAvailabilityVO(List.of(), OffsetDateTime.parse("2026-10-22T10:00Z"), false, null));
        beans.registerSingleton("availability", availability);
        var mvc = MockMvcBuilders.standaloneSetup(new MpAvailabilityController(
                beans.getBeanProvider(AppointmentAvailabilityService.class))).build();
        mvc.perform(post("/mp/x/beauty/availability/list").contentType("application/json").content(
                "{\"storeNo\":\"S\",\"items\":[{\"skuNo\":\"SKU\",\"qty\":1}],"
                + "\"from\":\"2026-10-22T10:00:00Z\",\"to\":\"2026-10-22T11:00:00Z\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.complete").value(false));
    }
    @Test void rawHeaderCannotExpandTrustedStoreAndGetNeverRecovers() throws Exception {
        var beans = new DefaultListableBeanFactory();
        var reads = mock(ServiceOperationQueryService.class);
        var recovery = mock(ServiceOperationRecoveryService.class);
        var directory = mock(StoreDirectoryPort.class);
        beans.registerSingleton("reads", reads); beans.registerSingleton("recovery", recovery);
        beans.registerSingleton("directory", directory);
        when(directory.cards(any())).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard(
                "S", "store", "E", null, "ACTIVE", true, "", "", null, null, 0, 0)));
        when(reads.getOperation("E", "S", "U", "O")).thenReturn(new OperationVO("O", "A", "PENDING", "CREATE", null));
        var mvc = MockMvcBuilders.standaloneSetup(new BizServiceOperationController(
                beans.getBeanProvider(ServiceOperationQueryService.class),
                beans.getBeanProvider(ServiceOperationRecoveryService.class),
                        beans.getBeanProvider(StoreDirectoryPort.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("S"), "S", false));
        try {
            DelegatedIdentityContext.call(identity(LoginUser.merchantByUser("U", "u")), () -> {
                try {
                    mvc.perform(get("/biz/x/beauty/operation/get").param("operationNo", "O")
                                    .header("X-Store-No", "FOREIGN"))
                            .andExpect(jsonPath("$.code").value(10403));
                    mvc.perform(get("/biz/x/beauty/operation/get").param("operationNo", "O")
                                    .header("X-Store-No", "S"))
                            .andExpect(jsonPath("$.operationNo").value("O"));
                } catch (Exception e) { throw new RuntimeException(e); }
                return null;
            });
            verifyNoInteractions(recovery);
        } finally { BizContext.clear(); }
    }
    @ParameterizedTest
    @ValueSource(strings = {"appointments", "availability", "operations"})
    void everyBookingBizIngressRejectsRealmRawHeaderAndForeignScopeBeforeDelegating(String ingress) {
        var beans = new DefaultListableBeanFactory();
        var appointments = mock(AppointmentService.class);
        var availability = mock(AppointmentAvailabilityService.class);
        var reads = mock(ServiceOperationQueryService.class);
        var recovery = mock(ServiceOperationRecoveryService.class);
        var directory = mock(StoreDirectoryPort.class);
        beans.registerSingleton("appointments", appointments);
        beans.registerSingleton("availability", availability);
        beans.registerSingleton("reads", reads);
        beans.registerSingleton("recovery", recovery);
        beans.registerSingleton("directory", directory);
        var mvc = MockMvcBuilders.standaloneSetup(
                new BizAppointmentController(beans.getBeanProvider(AppointmentService.class),
                        beans.getBeanProvider(StoreDirectoryPort.class)),
                new BizAvailabilityController(beans.getBeanProvider(AppointmentAvailabilityService.class),
                        beans.getBeanProvider(StoreDirectoryPort.class)),
                new BizServiceOperationController(beans.getBeanProvider(ServiceOperationQueryService.class),
                        beans.getBeanProvider(ServiceOperationRecoveryService.class),
                        beans.getBeanProvider(StoreDirectoryPort.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("S"), "S", false));
        try {
            DelegatedIdentityContext.call(identity(LoginUser.consumer("U", "u")), () -> {
                try { mvc.perform(bookingBizRequest(ingress).header("X-Store-No", "S"))
                        .andExpect(jsonPath("$.code").value(10403)); }
                catch (Exception failure) { throw new RuntimeException(failure); }
                return null;
            });
            verifyNoInteractions(directory, appointments, availability, reads, recovery);
            when(directory.cards(any())).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard(
                    "S", "store", "E", null, "ACTIVE", true, "", "", null, null, 0, 0)));
            DelegatedIdentityContext.call(identity(LoginUser.merchantByUser("U", "u")), () -> {
                try { mvc.perform(bookingBizRequest(ingress).header("X-Store-No", "FOREIGN"))
                        .andExpect(jsonPath("$.code").value(10403)); }
                catch (Exception failure) { throw new RuntimeException(failure); }
                return null;
            });
            verifyNoInteractions(appointments, availability, reads, recovery);
            when(directory.cards(any())).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard(
                    "S", "store", "FOREIGN_ENTITY", null, "ACTIVE", true, "", "", null, null, 0, 0)));
            DelegatedIdentityContext.call(identity(LoginUser.merchant("M", "m")), () -> {
                try { mvc.perform(bookingBizRequest(ingress).header("X-Store-No", "S"))
                        .andExpect(jsonPath("$.code").value(10403)); }
                catch (Exception failure) { throw new RuntimeException(failure); }
                return null;
            });
            verifyNoInteractions(appointments, availability, reads, recovery);
        } finally { BizContext.clear(); }
    }
    private MockHttpServletRequestBuilder bookingBizRequest(String ingress) {
        if (ingress.equals("availability")) {
            return post("/biz/x/beauty/availability/list").contentType("application/json").content(
                    "{\"storeNo\":\"S\",\"items\":[{\"skuNo\":\"SKU\",\"qty\":1}],"
                    + "\"from\":\"2026-10-22T10:00:00Z\",\"to\":\"2026-10-22T11:00:00Z\"}");
        }
        return ingress.equals("operations")
                ? get("/biz/x/beauty/operation/get").param("operationNo", "O")
                : get("/biz/x/beauty/appointment/list");
    }
    private DelegatedIdentity identity(LoginUser u) {
        return new DelegatedIdentity(u.tenantNo(), u.realm().name(), u.subjectKind().name(), u.userNo());
    }
}
