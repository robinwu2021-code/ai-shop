package ai.neargo.shop.trade.api.biz;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.trade.order.DirectRefundGuard;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.CreateCmd;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.RefundView;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.ReturnCmd;
import ai.neargo.shop.trade.service.StoreTerminalRefundService.Scope;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.MethodValidationInterceptor;

/**
 * 终端退款申请端点的边界（TDD-POS统一登录与角色权限 S-7，06 号契约 §6.1）：申请人员工号、是否有退款权限、
 * 入参校验、错误码回到信封。业务结果在 {@code StoreOrderMysqlTest#terminalRefund*} 对真库验。
 */
class BizStoreOrderTerminalRefundControllerTest {

    private static final String URL = "/biz/store-orders/OS1/terminal-refunds";
    private static final String BODY =
            "{\"payOrderNo\":\"PO1\",\"amountMinor\":400,\"kind\":\"AUTO\",\"reason\":\"退货\",\"grantNo\":\"MGA1\"}";

    private final StoreTerminalRefundService service = mock(StoreTerminalRefundService.class);
    private final DirectRefundGuard guard = mock(DirectRefundGuard.class);
    private MockMvc mvc;

    /** 店员 U2（员工会话）在 S1 只有给定的权限码；员工号 MA-CLK */
    private void as(String... perms) {
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.MCH, "U2", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false,
                Map.of("S1", Set.of("CLERK")), Map.of("S1", Set.of(perms))));
    }

    @BeforeEach
    void setUp() {
        var proxy = new ProxyFactory(new BizStoreOrderTerminalRefundController(service,
                (merchantNo, principal, staffSession) -> "E1".equals(merchantNo) && "U2".equals(principal) && staffSession
                        ? "MA-CLK" : null, guard));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new MethodValidationInterceptor());
        mvc = MockMvcBuilders.standaloneSetup(proxy.getProxy())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    /** 交接清单 X2：行业不让退的单，两个直接退款入口都不受理 */
    @Test
    void refundsTheIndustryRefusesNeverStart() throws Exception {
        as(BizPerms.PAY_REFUND);
        doThrow(BizException.of(ErrorCode.CONFLICT)).when(guard).check("E1", "S1", "OS1");
        mvc.perform(post(URL).header("Idempotency-Key", "K-GUARD").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(jsonPath("$.code").value(ErrorCode.CONFLICT.code()));
        verifyNoInteractions(service);

        var refunds = mock(StoreOrderRefundService.class);
        MockMvcBuilders.standaloneSetup(new BizStoreOrderRefundController(refunds, (m, p, s) -> "MA-CLK", guard))
                .setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(post("/biz/store-orders/refunds").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeOrderNo\":\"OS1\",\"requestKey\":\"K-GUARD-1\"}"))
                .andExpect(jsonPath("$.code").value(ErrorCode.CONFLICT.code()));
        verifyNoInteractions(refunds);
    }

    @AfterEach
    void tearDown() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static RefundView view() {
        return new RefundView("TRA1", "OS1", "PO1", "RF1", "RF1", "REFUND", true, 400, "TWD", "PREPARED",
                Instant.parse("2026-12-13T00:30:00Z"), null, "MA-CLK", "MA-MGR", false);
    }

    @Test
    void createCarriesStaffNoAndWhetherTheCallerMayRefundOnItsOwn() throws Exception {
        as(BizPerms.PAY_COLLECT);
        when(service.create(any(), any(), any())).thenReturn(view());
        mvc.perform(post(URL).header("Idempotency-Key", "K1").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.refundAttemptNo").value("TRA1"))
                .andExpect(jsonPath("$.refundNo").value("RF1")).andExpect(jsonPath("$.requestNo").value("RF1"))
                .andExpect(jsonPath("$.needCard").value(true)).andExpect(jsonPath("$.approverNo").value("MA-MGR"));
        verify(service).create(new Scope("E1", "S1", "MA-CLK", false), "OS1",
                new CreateCmd("K1", "PO1", 400, "AUTO", "退货", "MGA1"));

        as(BizPerms.PAY_REFUND);
        mvc.perform(post(URL).header("Idempotency-Key", "K2").contentType(MediaType.APPLICATION_JSON).content(BODY));
        verify(service).create(new Scope("E1", "S1", "MA-CLK", true), "OS1",
                new CreateCmd("K2", "PO1", 400, "AUTO", "退货", "MGA1"));
    }

    @Test
    void headerAndBodyAreValidatedBeforeTheService() throws Exception {
        as(BizPerms.PAY_REFUND);
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        for (String bad : List.of(BODY.replace("AUTO", "PARTIAL"), BODY.replace("400", "0"),
                BODY.replace("\"amountMinor\":400,", ""), BODY.replace("\"payOrderNo\":\"PO1\",", ""),
                BODY.replace("MGA1", "MGA 1"))) {
            mvc.perform(post(URL).header("Idempotency-Key", "K1").contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        }
        verifyNoInteractions(service);
    }

    @Test
    void serviceErrorCodesReachTheEnvelope() throws Exception {
        as(BizPerms.PAY_COLLECT);
        for (ErrorCode code : List.of(ErrorCode.BIZ_ROLE_FORBIDDEN, ErrorCode.MANAGER_GRANT_INVALID,
                ErrorCode.PAY_ORDER_STATE, ErrorCode.PAY_REFUND_EXCEEDS, ErrorCode.PAY_APP_REFUND_LIMIT,
                ErrorCode.CONFLICT, ErrorCode.NOT_FOUND)) {
            when(service.create(any(), eq("OS1"), any())).thenThrow(new BizException(code));
            mvc.perform(post(URL).header("Idempotency-Key", "K1").contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code.code()));
        }
    }

    @Test
    void readingNeedsRefundOrCollectPermission() throws Exception {
        when(service.get(any(), eq("OS1"), eq("TRA1"), anyBoolean())).thenReturn(view());
        as(BizPerms.PAY_COLLECT);
        mvc.perform(get(URL + "/TRA1").param("refresh", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PREPARED"));
        verify(service).get(new Scope("E1", "S1", "MA-CLK", false), "OS1", "TRA1", true);

        as(BizPerms.ORDER_VIEW);
        mvc.perform(get(URL + "/TRA1"))
                .andExpect(jsonPath("$.code").value(ErrorCode.BIZ_ROLE_FORBIDDEN.code()));
    }

    /** P3 review B5：退回异常收款不收金额；Idempotency-Key 必填、授权单号同格式；服务错误码回信封 */
    @Test
    void returnTakesNoAmountAndCarriesTheSameScope() throws Exception {
        String url = "/biz/store-orders/OS1/terminal-payments/TPA1/return";
        as(BizPerms.PAY_COLLECT);
        when(service.returnException(any(), any(), any(), any())).thenReturn(view());
        mvc.perform(post(url).header("Idempotency-Key", "K9").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"核对不过\",\"grantNo\":\"MGA1\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.refundAttemptNo").value("TRA1"));
        verify(service).returnException(new Scope("E1", "S1", "MA-CLK", false), "OS1", "TPA1",
                new ReturnCmd("K9", "核对不过", "MGA1"));

        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        mvc.perform(post(url).header("Idempotency-Key", "K9").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"grantNo\":\"MGA 1\"}"))
                .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        when(service.returnException(any(), eq("OS1"), eq("TPA2"), any()))
                .thenThrow(new BizException(ErrorCode.PAY_ORDER_STATE));
        mvc.perform(post("/biz/store-orders/OS1/terminal-payments/TPA2/return").header("Idempotency-Key", "K8")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(jsonPath("$.code").value(ErrorCode.PAY_ORDER_STATE.code()));
    }
}
