package ai.neargo.shop.portal.internal;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.svc.InternalHttp;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 独立部署的餐饮经这里查门店收款合计（TDD-门店收款合计只读查询 §2.1） */
class InternalStoreMoneyEndpointTest {
    private static final StoreMoneyPort.Query QUERY = new StoreMoneyPort.Query("E1", "S1", "TWD",
            Instant.parse("2026-12-24T20:00:00Z"), Instant.parse("2026-12-25T20:00:00Z"), Set.of("FOOD"));

    private final StoreMoneyPort money = mock(StoreMoneyPort.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new InternalStoreMoneyEndpoint(money, "wire")).build();

    @Test
    void needsTheServiceTokenAndKeepsItsShape() throws Exception {
        mvc.perform(summary()).andExpect(status().isUnauthorized());
        verifyNoInteractions(money);

        when(money.summary(QUERY)).thenReturn(new StoreMoneyPort.Money(2, 6000, 100));
        mvc.perform(summary().header(InternalHttp.TOKEN_HEADER, "wire")).andExpect(status().isOk())
                .andExpect(content().json("{\"orderCount\":2,\"collectedMinor\":6000,\"refundedMinor\":100}"));
    }

    @Test
    void aRefusalKeepsItsStatus() throws Exception {
        when(money.summary(QUERY)).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
        mvc.perform(summary().header(InternalHttp.TOKEN_HEADER, "wire")).andExpect(status().isNotFound());
    }

    private static MockHttpServletRequestBuilder summary() {
        return post("/internal/trade/store-money/summary").contentType(MediaType.APPLICATION_JSON).content("""
                {"entityNo":"E1","storeNo":"S1","currency":"TWD","from":"2026-12-24T20:00:00Z",
                 "to":"2026-12-25T20:00:00Z","excludedCallers":["FOOD"]}""");
    }
}
