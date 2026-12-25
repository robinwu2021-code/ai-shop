package ai.neargo.shop.trade.api.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import ai.neargo.shop.trade.service.CollectOutcomeService;
import ai.neargo.shop.trade.service.CollectOutcomeService.OrderNow;
import ai.neargo.shop.trade.service.CollectOutcomeService.Outcome;
import ai.neargo.shop.trade.service.CollectOutcomeService.State;
import ai.neargo.shop.trade.service.OfflineRecordService.Scope;
import ai.neargo.shop.trade.support.CounterOperator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 按收款键查询的端点边界。答什么由 {@code CollectOutcomeTest} 对 SQL 验 */
class BizCollectOutcomeTest {

    private static final String URL = "/biz/offline-record/outcome";

    private final CollectOutcomeService outcomes = mock(CollectOutcomeService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new BizCollectOutcomeController(outcomes, operator()))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    private static CounterOperator operator() {
        var operator = mock(CounterOperator.class);
        when(operator.currentNo()).thenReturn("SF-1");
        return operator;
    }

    @BeforeEach
    void atTheTill() {
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.MCH, "U2", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false,
                Map.of("S1", Set.of("CLERK")), Map.of("S1", Set.of(BizPerms.CASH_RECEIVE))));
    }

    @AfterEach
    void tearDown() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void theKeyIsAskedInTheSelectedStore() throws Exception {
        when(outcomes.outcome(any(), any(), any())).thenReturn(new Outcome(State.NOT_RECORDED, null,
                new OrderNow("SO1", "CANCELLED", "TWD", 1000, 0, 0)));

        mvc.perform(get(URL).param("idempotencyKey", "K1-p2").param("storeOrderNo", "SO1"))
                .andExpect(jsonPath("$.state").value("NOT_RECORDED"))
                .andExpect(jsonPath("$.order.status").value("CANCELLED"));

        verify(outcomes).outcome(new Scope("E1", "S1", "SF-1"), "K1-p2", "SO1");
    }

    /** 注解里的两个码就是能记现金、能登记其他付款的那两个 */
    @Test
    void whoeverCanTakeTheMoneyCanAsk() throws Exception {
        var rule = BizCollectOutcomeController.class.getMethod("outcome", String.class, String.class)
                .getAnnotation(PreAuthorize.class).value();
        assertThat(rule).isEqualTo("@perm.canAnyBiz('" + BizPerms.CASH_RECEIVE + "', '" + BizPerms.PAY_OFFLINE_RECORD + "')");
    }

    /** 在门店准入表里，新模型门店的成员不会被网关挡回 70006 */
    @Test
    void storeMembersAreAdmitted() {
        assertThat(StoreAdmissionRoutes.describe("GET", URL)).isNotNull().doesNotStartWith("DENY");
    }
}
