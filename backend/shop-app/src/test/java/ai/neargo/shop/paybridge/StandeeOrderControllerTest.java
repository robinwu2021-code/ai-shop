package ai.neargo.shop.paybridge;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.ApiResponseWrapper;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.common.ratelimit.RateLimiter;
import ai.neargo.shop.portal.pub.StandeeOrderController;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 立牌建单接口：付款页靠 HTTP 状态分辨「码失效」和「单已结束」；按 IP、按码限流 */
class StandeeOrderControllerTest {

    private final StandeeOrderService standees = mock(StandeeOrderService.class);
    private final RateLimiter limiter = mock(RateLimiter.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new StandeeOrderController(standees, limiter))
            .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseWrapper()).build();

    @BeforeEach
    void open() {
        when(limiter.tryAcquire(any(), any())).thenReturn(RateLimiter.Decision.ok());
    }

    private ResultActions order(String body) throws Exception {
        return mvc.perform(post("https://pay.example.com/public/standee/order").contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static final String BODY = "{\"code\":\"CODE1\",\"amountMinor\":45600,\"requestNo\":\"qr-00000001\",\"note\":\"三號桌\"}";

    @Test
    void takesTheHostFromTheRequestAndReturnsTheSession() throws Exception {
        when(standees.order("CODE1", "pay.example.com", 45600, "qr-00000001", "三號桌"))
                .thenReturn(new StandeeOrderService.Issued("PO1", "tok", 9L));
        order(BODY).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.payOrderNo").value("PO1")).andExpect(jsonPath("$.data.token").value("tok"))
                .andExpect(jsonPath("$.data.expireAt").value(9));
    }

    @Test
    void refusalsCarryAStatusThePageUnderstands() throws Exception {
        for (var e : java.util.Map.of(ErrorCode.NOT_FOUND, 404, ErrorCode.PAY_CHECKOUT_EXPIRED, 410,
                ErrorCode.PAY_CHECKOUT_LIMIT, 400).entrySet()) {
            org.mockito.Mockito.reset(standees);
            when(standees.order(any(), any(), anyLong(), any(), any())).thenThrow(BizException.of(e.getKey()));
            order(BODY).andExpect(status().is(e.getValue())).andExpect(jsonPath("$.code").value(e.getKey().code()));
        }
        order("{\"code\":\"CODE1\",\"amountMinor\":45600,\"requestNo\":\"x\"}").andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
    }

    @Test
    void floodingIsRefusedPerIpAndPerCode() throws Exception {
        for (String key : new String[] {"standee:ip:", "standee:code:CODE1"}) {
            when(limiter.tryAcquire(any(), any())).thenReturn(RateLimiter.Decision.ok());
            when(limiter.tryAcquire(startsWith(key), any())).thenReturn(RateLimiter.Decision.denied(Duration.ofSeconds(5)));
            order(BODY).andExpect(status().is(429));
        }
        verify(standees, never()).order(any(), any(), anyLong(), any(), any());
    }

    private ResultActions legacyOrder() throws Exception {
        return mvc.perform(post("https://pay.example.com/public/standee/CODE1/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amountMinor\":45600,\"requestNo\":\"qr-00000001\",\"note\":\"三號桌\"}"));
    }

    @Test
    void legacyAndBodyCodeUseTheSameHostAndRequestNumber() throws Exception {
        when(standees.order("CODE1", "pay.example.com", 45600, "qr-00000001", "三號桌"))
                .thenReturn(new StandeeOrderService.Issued("PO1", "tok", 9L));
        legacyOrder().andExpect(status().isOk()).andExpect(jsonPath("$.data.payOrderNo").value("PO1"));
        order(BODY).andExpect(status().isOk()).andExpect(jsonPath("$.data.payOrderNo").value("PO1"));
    }

    @Test
    void bothEntriesApplyTheSameCodeLimit() throws Exception {
        order(BODY.replace("CODE1", "bad/code")).andExpect(jsonPath("$.code").value(ErrorCode.BAD_REQUEST.code()));
        when(limiter.tryAcquire(startsWith("standee:code:CODE1"), any()))
                .thenReturn(RateLimiter.Decision.denied(Duration.ofSeconds(5)));
        legacyOrder().andExpect(status().is(429));
        order(BODY).andExpect(status().is(429));
        verify(standees, never()).order(any(), any(), anyLong(), any(), any());
    }
}
