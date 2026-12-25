package ai.neargo.shop.trade.api.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LivePermResolver;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.PermChecker;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.commercebridge.StoreAdmissionRoutes;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.SaleAmounts;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.support.CounterOperator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;

/** 按端上单号查单的端点边界。查得到谁由 {@code StoreOrderByClientNoTest} 对 SQL 验 */
class BizStoreOrderOutcomeTest {

    private static final String URL = "/biz/store-order/outcome";

    private final StoreOrderService orders = mock(StoreOrderService.class);
    private final CounterOperator operator = mock(CounterOperator.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(validated(secured(new BizStoreOrderController(orders, operator, "ALLOW"))))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    /** 类上标了 {@code @Validated}，入参由代理校验；独立 MockMvc 不带代理，补上才与应用里一致 */
    private static Object validated(Object controller) {
        var validation = new MethodValidationPostProcessor();
        validation.setProxyTargetClass(true);
        validation.afterPropertiesSet();
        return validation.postProcessAfterInitialization(controller, "controller");
    }

    /** 让 {@code @PreAuthorize} 真的执行，{@code @perm} 就是应用里那个 */
    private static Object secured(Object controller) {
        var context = new GenericApplicationContext();
        context.registerBean("perm", PermChecker.class,
                () -> new PermChecker(context.getBeanProvider(LivePermResolver.class)));
        context.refresh();
        var expressions = new DefaultMethodSecurityExpressionHandler();
        expressions.setApplicationContext(context);
        var rule = new PreAuthorizeAuthorizationManager();
        rule.setExpressionHandler(expressions);
        var proxy = new ProxyFactory(controller);
        proxy.setProxyTargetClass(true);
        proxy.addAdvisor(AuthorizationManagerBeforeMethodInterceptor.preAuthorize(rule));
        return proxy.getProxy();
    }

    @BeforeEach
    void atTheTill() {
        when(operator.currentNo()).thenReturn("SF-1");
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.MCH, "U2", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        holding(BizPerms.ORDER_VIEW);
    }

    private static void holding(String perm) {
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false,
                Map.of("S1", Set.of("CLERK")), Map.of("S1", Set.of(perm))));
    }

    @AfterEach
    void tearDown() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void theOrderIsAskedInTheSelectedStore() throws Exception {
        when(orders.byClientOrderNo(any(), any())).thenReturn(Optional.of(new SaleAmounts("E1", "S1", "SO1", "POS-1",
                "AWAITING_PAYMENT", "TWD", 1000, 0, 0, 1000L)));

        mvc.perform(get(URL).param("clientOrderNo", "POS-1"))
                .andExpect(jsonPath("$.state").value("CREATED"))
                .andExpect(jsonPath("$.order.storeOrderNo").value("SO1"))
                .andExpect(jsonPath("$.order.status").value("AWAITING_PAYMENT"))
                .andExpect(jsonPath("$.order.paidMinor").value(0));

        verify(orders).byClientOrderNo(eq(new Scope("E1", "S1", "SF-1", false, false)), eq("POS-1"));
    }

    @Test
    void notCreatedIsAnAnswerNotAnError() throws Exception {
        when(orders.byClientOrderNo(any(), any())).thenReturn(Optional.empty());

        mvc.perform(get(URL).param("clientOrderNo", "POS-9"))
                .andExpect(jsonPath("$.state").value("NOT_CREATED"))
                .andExpect(jsonPath("$.order").isEmpty());
    }

    @Test
    void theNumberHasTheSameShapeAsWhenCreating() throws Exception {
        for (String bad : List.of("", "有 空格", "x".repeat(65))) {
            mvc.perform(get(URL).param("clientOrderNo", bad)).andExpect(jsonPath("$.code").value(10400));
        }
    }

    /** 预置「收银员」只有建单权限 */
    @Test
    void whoeverMayCreateOrdersMayAsk() throws Exception {
        holding(BizPerms.ORDER_CREATE);
        when(orders.byClientOrderNo(any(), any())).thenReturn(Optional.empty());

        mvc.perform(get(URL).param("clientOrderNo", "POS-1")).andExpect(jsonPath("$.state").value("NOT_CREATED"));
    }

    @Test
    void withNeitherPermissionItIsRefused() throws Exception {
        holding(BizPerms.CASH_RECEIVE);

        mvc.perform(get(URL).param("clientOrderNo", "POS-1")).andExpect(jsonPath("$.code").value(70006));

        verifyNoInteractions(orders);
    }

    /** 在门店准入表里，新模型门店的成员不会被网关挡回 70006 */
    @Test
    void storeMembersAreAdmitted() {
        assertThat(StoreAdmissionRoutes.describe("GET", URL)).isNotNull().doesNotStartWith("DENY");
    }
}
