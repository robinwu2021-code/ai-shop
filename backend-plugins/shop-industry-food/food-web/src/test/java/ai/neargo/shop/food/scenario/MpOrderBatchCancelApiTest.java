package ai.neargo.shop.food.scenario;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.ApiResponseWrapper;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.api.mp.MpOrderBatchController;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CustomerBatchVO;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.service.DiningBatchQueryService;
import ai.neargo.shop.food.service.DiningOrderService;
import java.time.Instant;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 顾客撤掉自己没付的先付堂食单（TDD-餐饮先付堂食 第 3b 步）：买家只取自登录，批次号在请求体。 */
class MpOrderBatchCancelApiTest {
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private static MockMvc mvc(DiningOrderService service) {
        return MockMvcBuilders.standaloneSetup(new MpOrderBatchController(service, mock(DiningBatchQueryService.class)))
                .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseWrapper()).build();
    }

    @Test void buyerComesFromLoginAndTheBatchFromTheBody() throws Exception {
        var service = mock(DiningOrderService.class);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                LoginUser.consumer("BUYER", "Buyer"), null, List.of()));
        when(service.customerCancel(new CartAccess(null, null, "BUYER"), "B1")).thenReturn(
                new DiningOrderBatchVO("B1", "A", null, "CART1", 7, "Q1", "CANCELLED", "PREPAY",
                        LocalDate.of(2026, 12, 21), "O1", "SO1", "CANCELLED", "CNY", 101L, 3));
        mvc(service).perform(post("/mp/x/food/batch/cancel").contentType("application/json")
                        .content("{\"batchNo\":\"B1\"}"))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        verify(service).customerCancel(new CartAccess(null, null, "BUYER"), "B1");
    }

    @Test void myOrdersNeedALoginAndABoundedPage() throws Exception {
        var queries = mock(DiningBatchQueryService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new MpOrderBatchController(mock(DiningOrderService.class), queries))
                .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseWrapper()).build();
        mvc.perform(post("/mp/x/food/batch/mine/list").contentType("application/json").content("{}"))
                .andExpect(jsonPath("$.code").value(10403));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                LoginUser.consumer("BUYER", "Buyer"), null, List.of()));
        when(queries.listMine("BUYER", 1, 20)).thenReturn(PageData.of(List.of(new CustomerBatchVO("B1", "A", "Store",
                "T1", "DINE_IN", "ACCEPTED", "PAID", 100L, "TWD", Instant.EPOCH, null)), 1, 1, 20));
        mvc.perform(post("/mp/x/food/batch/mine/list").contentType("application/json").content("{}"))
                .andExpect(jsonPath("$.data.records[0].coreStatus").value("PAID"));
        for (String bad : List.of("{\"page\":0}", "{\"size\":51}"))
            mvc.perform(post("/mp/x/food/batch/mine/list").contentType("application/json").content(bad))
                    .andExpect(jsonPath("$.code").value(10400));
        mvc.perform(post("/mp/x/food/batch/mine/list").param("buyerNo", "OTHER").contentType("application/json")
                        .content("{}")).andExpect(jsonPath("$.code").value(10400));
    }

    @Test void anonymousQueryStringAndUnknownFieldsNeverReachTheService() throws Exception {
        var service = mock(DiningOrderService.class);
        var mvc = mvc(service);
        mvc.perform(post("/mp/x/food/batch/cancel").contentType("application/json").content("{\"batchNo\":\"B1\"}"))
                .andExpect(jsonPath("$.code").value(10403));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                LoginUser.consumer("BUYER", "Buyer"), null, List.of()));
        mvc.perform(post("/mp/x/food/batch/cancel").param("buyerNo", "OTHER").contentType("application/json")
                        .content("{\"batchNo\":\"B1\"}"))
                .andExpect(jsonPath("$.code").value(10400));
        mvc.perform(post("/mp/x/food/batch/cancel").contentType("application/json").content("{}"))
                .andExpect(jsonPath("$.code").value(10400));
        verifyNoInteractions(service);
    }
}
