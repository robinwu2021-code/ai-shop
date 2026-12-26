package ai.neargo.shop.trade;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.trade.api.biz.BizOrderController;
import ai.neargo.shop.trade.service.MerchantOrderService;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 商家订单的日期筛选：写错了要说是哪个参数，不能报系统错误，也不能当成没筛。 */
class BizOrderDayParamTest {

    private final MerchantOrderService orders = mock(MerchantOrderService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new BizOrderController(orders, null, null, null))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @BeforeEach
    void owner() {
        PricingAccessPolicyTest.login(LoginUser.merchantByUser("MLG-1", "店主"));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false, Map.of(),
                Map.of("S1", Set.of())));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        BizContext.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/biz/order?from=2026-13-01", "/biz/order?orderChannel=STORE&from=2026-13-01",
            "/biz/order/summary?orderChannel=STORE&from=2026-13-01", "/biz/order/money-summary?from=2026-13-01"})
    @DisplayName("★ 日期填错回「请求参数有误」并指出是哪个参数")
    void unreadableDayNamesTheParameter(String url) throws Exception {
        mvc.perform(get(url)).andExpect(jsonPath("$.code").value(10400))
                .andExpect(jsonPath("$.msg").value(containsString("from")));
    }

    @Test
    @DisplayName("写对的照传，留空等于没填")
    void readableDayIsPassedOn() throws Exception {
        mvc.perform(get("/biz/order?from=2026-12-01&to="));
        verify(orders).list(eq("E1"), any(), any(), any(), eq(LocalDate.of(2026, 12, 1)), eq(null), any(),
                anyLong(), anyLong());
    }
}
