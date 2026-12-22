package ai.neargo.shop.trade.api.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.gateway.core.resource.BizLegacyPolicy;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService.AttemptView;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService.CreateCmd;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService.Scope;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.MethodValidationInterceptor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * 指定终端收款端点的边界（P3 刷卡任务书 S-7）：请求头、入参校验、权限码，以及服务层每个业务码怎么回给 Pocket。
 * 业务错误按本仓库约定一律 HTTP 200 + 信封 {@code code}（{@link GlobalExceptionHandler}）；发起 / 回查 / 撤回的
 * 业务结果在 {@code StoreOrderMysqlTest#terminal*} 对真库验。
 */
class BizStoreOrderTerminalPaymentControllerTest {

    private static final String URL = "/biz/store-orders/OS1/terminal-payments";
    private static final String BODY = "{\"terminalNo\":\"P3-01\",\"amountMinor\":1000,\"currency\":\"TWD\"}";

    private final StoreTerminalPaymentService service = mock(StoreTerminalPaymentService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.USR, "U1", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of()).withStore("S1"));
        // 与正式装配一致：类上 @Validated 由方法校验代理执行（请求头、路径变量的约束）
        // 老板 U1 在主体 E1 的 OWNER 帐号是 MA-OWNER（06 号契约 §6.6：操作人一律记 mch_account_no）
        var proxy = new ProxyFactory(new BizStoreOrderTerminalPaymentController(service,
                (merchantNo, principal, staffSession) -> "E1".equals(merchantNo) && "U1".equals(principal) && !staffSession
                        ? "MA-OWNER" : null));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new MethodValidationInterceptor());
        mvc = MockMvcBuilders.standaloneSetup(proxy.getProxy())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @AfterEach
    void tearDown() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static AttemptView view() {
        return new AttemptView("TPA1", "OS1", "PO1", "P3-01", 1000, "TWD", "PENDING",
                Instant.parse("2026-12-11T00:10:00Z"), null, false, null, null, null, 0, "CARD", null, "MA1");
    }

    @Test
    void createTakesTheStoreFromContextAndTheKeyFromTheHeaderIgnoringProductCode() throws Exception {
        when(service.create(any(), any(), any())).thenReturn(view());
        mvc.perform(post(URL).header("Idempotency-Key", "K1").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("}", ",\"productCode\":\"NEWEBPAY_CARD\",\"storeNo\":\"S9\"}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.payOrderNo").value("PO1"))
                .andExpect(jsonPath("$.storeOrderNo").value("OS1"))
                .andExpect(jsonPath("$.orderNo").doesNotExist()).andExpect(jsonPath("$.subOrderNo").doesNotExist())
                .andExpect(jsonPath("$.refundedMinor").value(0))
                .andExpect(jsonPath("$.operatorNo").value("MA1"));
        verify(service).create(new Scope("E1", "S1", "MA-OWNER"), "OS1", new CreateCmd("K1", "P3-01", 1000L, "TWD"));
    }

    /** TDD-餐饮分账收款：份额号原样交给服务，格式不对在进服务前拒绝 */
    @Test
    void createPassesTheSplitShareThrough() throws Exception {
        when(service.create(any(), any(), any())).thenReturn(view());
        mvc.perform(post(URL).header("Idempotency-Key", "K1").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("}", ",\"splitShareNo\":\"SPS1\"}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.payOrderNo").value("PO1"));
        verify(service).create(new Scope("E1", "S1", "MA-OWNER"), "OS1",
                new CreateCmd("K1", "P3-01", 1000L, "TWD", null, "SPS1"));
        mvc.perform(post(URL).header("Idempotency-Key", "K2").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("}", ",\"splitShareNo\":\"a b\"}")))
                .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
    }

    /** 06 号契约 §7.2：method 缺省 CARD，WALLET_QR 原样交给服务，其余取值在进服务前拒绝 */
    @Test
    void createPassesTheMethodThroughAndRejectsUnknownOnes() throws Exception {
        when(service.create(any(), any(), any())).thenReturn(view());
        mvc.perform(post(URL).header("Idempotency-Key", "K1").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("}", ",\"method\":\"WALLET_QR\"}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.method").value("CARD"));
        verify(service).create(new Scope("E1", "S1", "MA-OWNER"), "OS1",
                new CreateCmd("K1", "P3-01", 1000L, "TWD", "WALLET_QR"));
        mvc.perform(post(URL).header("Idempotency-Key", "K2").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("}", ",\"method\":\"TWQR\"}")))
                .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
    }

    @Test
    void idempotencyKeyIsRequiredAndAtMost64() throws Exception {
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        mvc.perform(post(URL).header("Idempotency-Key", "K".repeat(65)).contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        mvc.perform(post(URL).header("Idempotency-Key", " ").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        verifyNoInteractions(service);
    }

    @Test
    void bodyIsValidatedBeforeTheService() throws Exception {
        for (String bad : List.of(BODY.replace("P3-01", "P3 01"), BODY.replace("1000", "0"),
                BODY.replace("1000", "-5"), BODY.replace("TWD", "twd"), BODY.replace(",\"currency\":\"TWD\"", ""),
                BODY.replace("\"terminalNo\":\"P3-01\",", ""))) {
            mvc.perform(post(URL).header("Idempotency-Key", "K1").contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        }
        verifyNoInteractions(service);
    }

    /** TDD §错误码：服务层抛出的每个码原样回到信封，HTTP 200，Pocket 按 code 分支 */
    @Test
    void everyServiceErrorCodeReachesTheEnvelope() throws Exception {
        for (ErrorCode code : List.of(ErrorCode.NOT_FOUND, ErrorCode.STORE_ORDER_STATE_INVALID,
                ErrorCode.STORE_ORDER_CURRENCY_MISMATCH, ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE,
                ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, ErrorCode.STORE_ORDER_TERMINAL_UNAVAILABLE,
                ErrorCode.CONFLICT, ErrorCode.PAY_CHANNEL_UNAVAILABLE, ErrorCode.PAY_OPERATOR_REQUIRED)) {
            when(service.create(any(), eq("OS1"), any())).thenThrow(new BizException(code));
            mvc.perform(post(URL).header("Idempotency-Key", "K1").contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code.code()));
            when(service.cancel(any(), eq("OS1"), eq("TPA1"))).thenThrow(new BizException(code));
            mvc.perform(post(URL + "/TPA1/cancel"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code.code()));
        }
    }

    /** 四个端点都要收款权限 mch:pay:collect（J-3）；端点表另由 BizEndpointPermTest 守 */
    @Test
    void everyEndpointRequiresPayCollect() {
        List<Method> endpoints = Arrays.stream(BizStoreOrderTerminalPaymentController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class) || m.isAnnotationPresent(PostMapping.class))
                .toList();
        assertThat(endpoints).hasSize(4);
        assertThat(endpoints).allSatisfy(m -> assertThat(m.getAnnotation(PreAuthorize.class).value())
                .isEqualTo("@apiActionGuard.check()"));
        for (var method : endpoints) {
            var get = method.getAnnotation(GetMapping.class);
            String path = get != null ? get.value()[0] : method.getAnnotation(PostMapping.class).value()[0];
            var rule = BizLegacyPolicy.find(get == null ? "POST" : "GET",
                    path, BizStoreOrderTerminalPaymentController.class.getName() + "#" + method.getName());
            assertThat(rule.orElseThrow().codes()).containsExactly(BizPerms.PAY_COLLECT);
        }
        assertThat(BizPerms.PAY_COLLECT).isEqualTo("mch:pay:collect");
    }
}
