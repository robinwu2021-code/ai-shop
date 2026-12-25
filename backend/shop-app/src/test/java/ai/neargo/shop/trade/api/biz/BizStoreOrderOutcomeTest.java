package ai.neargo.shop.trade.api.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.MethodValidationPostProcessor;

/** 按端上单号查单的端点边界。查得到谁由 {@code StoreOrderByClientNoTest} 对 SQL 验 */
class BizStoreOrderOutcomeTest {

    private static final String URL = "/biz/store-order/outcome";

    private final StoreOrderService orders = mock(StoreOrderService.class);
    private final CounterOperator operator = mock(CounterOperator.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(validated(new BizStoreOrderController(orders, operator, "ALLOW")))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    /** 类上标了 {@code @Validated}，入参由代理校验；独立 MockMvc 不带代理，补上才与应用里一致 */
    private static Object validated(Object controller) {
        var validation = new MethodValidationPostProcessor();
        validation.setProxyTargetClass(true);
        validation.afterPropertiesSet();
        return validation.postProcessAfterInitialization(controller, "controller");
    }

    @BeforeEach
    void atTheTill() {
        when(operator.currentNo()).thenReturn("SF-1");
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.MCH, "U2", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false,
                Map.of("S1", Set.of("CLERK")), Map.of("S1", Set.of(BizPerms.ORDER_VIEW))));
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

    @Test
    void whoeverMaySeeOrdersMayAsk() throws Exception {
        assertThat(BizStoreOrderController.class.getMethod("outcome", String.class).getAnnotation(PreAuthorize.class)
                .value()).isEqualTo("@perm.canBiz('" + BizPerms.ORDER_VIEW + "')");
        assertThat(StoreAdmissionRoutes.describe("GET", URL)).isNotNull().doesNotStartWith("DENY");
    }
}
