package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.ApiResponseWrapper;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.food.api.mp.MpBusinessReturnController;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerApplyReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerLine;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundVO;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.policy.BusinessReturnFailures;
import ai.neargo.shop.food.service.BusinessReturnService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 顾客凭扫码会话申请退菜的三个接口（TDD-餐饮付款后退菜退款）：会话取请求体与请求头，不登录也能用。 */
class MpBusinessReturnApiTest {
    private static final String BODY = "{\"sessionNo\":\"SES1\",\"batchNo\":\"B1\",\"reason\":\"太咸\","
            + "\"lines\":[{\"sourceLineRef\":\"SRC\",\"quantity\":1}]}";
    private static final CartAccess TABLE = new CartAccess("SES1", "TOKEN", null);
    private final BusinessReturnService service = mock(BusinessReturnService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new MpBusinessReturnController(service))
            .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseWrapper()).build();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anonymousDinerUsesTheTableSession() throws Exception {
        var ask = new CustomerApplyReq("SES1", "B1", List.of(new CustomerLine("SRC", BigDecimal.ONE)), "太咸");
        var made = new CustomerReturnVO("R1", "B1", "BUSINESS_REQUESTED", "太咸", ask.lines(),
                new RefundVO("SO1", "WAIT_APPROVAL", 1200L, 0L, "CNY", null, List.of()));
        when(service.customerApply(TABLE, ask, "k1")).thenReturn(made);
        when(service.customerGet(TABLE, "R1")).thenReturn(made);
        mvc.perform(post("/mp/x/food/return/apply").header("X-Food-Session", "TOKEN").header("Idempotency-Key", "k1")
                        .contentType("application/json").content(BODY))
                .andExpect(jsonPath("$.data.returnNo").value("R1"))
                .andExpect(jsonPath("$.data.refund.amountMinor").value(1200));
        String one = "{\"sessionNo\":\"SES1\",\"returnNo\":\"R1\"}";
        mvc.perform(post("/mp/x/food/return/get").header("X-Food-Session", "TOKEN").contentType("application/json")
                .content(one)).andExpect(jsonPath("$.data.status").value("BUSINESS_REQUESTED"));
        mvc.perform(post("/mp/x/food/return/cancel").header("X-Food-Session", "TOKEN").header("Idempotency-Key", "k2")
                .contentType("application/json").content(one)).andExpect(jsonPath("$.code").value(0));
        verify(service).customerCancel(TABLE, "R1", "k2");
    }

    @Test
    void loggedInBuyerIsTakenFromTheLogin() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                LoginUser.consumer("BUYER", "Buyer"), null, List.of()));
        mvc.perform(post("/mp/x/food/return/get").contentType("application/json").content("{\"returnNo\":\"R1\"}"));
        verify(service).customerGet(new CartAccess(null, null, "BUYER"), "R1");
    }

    @Test
    void missingKeyQueryStringAndBadLinesNeverReachTheService() throws Exception {
        var request = post("/mp/x/food/return/apply").contentType("application/json");
        mvc.perform(request.content(BODY)).andExpect(jsonPath("$.code").value(10400));
        mvc.perform(post("/mp/x/food/return/apply").param("sessionNo", "OTHER").header("Idempotency-Key", "k1")
                .contentType("application/json").content(BODY)).andExpect(jsonPath("$.code").value(10400));
        for (String bad : List.of(BODY.replace("\"quantity\":1", "\"quantity\":0"),
                BODY.replace("[{\"sourceLineRef\":\"SRC\",\"quantity\":1}]", "[]"), BODY.replace("太咸", ""))) {
            mvc.perform(post("/mp/x/food/return/apply").header("Idempotency-Key", "k1")
                    .contentType("application/json").content(bad)).andExpect(jsonPath("$.code").value(10400));
        }
        verifyNoInteractions(service);
    }

    @Test
    void standaloneDeploymentKeepsTheSameErrorCodes() {
        for (var code : List.of(ErrorCode.BAD_REQUEST, ErrorCode.FORBIDDEN, ErrorCode.NOT_FOUND, ErrorCode.CONFLICT,
                ErrorCode.PRICING_OWNER_UNSUPPORTED, ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE,
                ErrorCode.FOOD_RETURN_COMPONENT_SETTLED, ErrorCode.FOOD_RETURN_REFUND_EXCEEDS)) {
            assertThat(BusinessReturnFailures.error(BusinessReturnFailures.status(code)).errorCode()).isEqualTo(code);
        }
        assertThat(BusinessReturnFailures.error(500)).isNull();
    }
}
