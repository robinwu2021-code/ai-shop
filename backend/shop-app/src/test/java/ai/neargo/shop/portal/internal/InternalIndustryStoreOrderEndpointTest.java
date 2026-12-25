package ai.neargo.shop.portal.internal;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Actor;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Closing;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Receipt;
import ai.neargo.shop.svc.InternalHttp;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 独立部署的餐饮经这里查谁收、谁取消（零售-门店订单收款与取消记录只读接口 §3） */
class InternalIndustryStoreOrderEndpointTest {
    private final IndustryStoreOrderPort orders = mock(IndustryStoreOrderPort.class);
    private final MockMvc mvc =
            MockMvcBuilders.standaloneSetup(new InternalIndustryStoreOrderEndpoint(orders, "wire")).build();

    @Test
    void closingsNeedTheServiceTokenAndKeepTheirShape() throws Exception {
        mvc.perform(closings()).andExpect(status().isUnauthorized());
        verifyNoInteractions(orders);

        var clerk = new Actor(Actor.STAFF, "SF-1");
        when(orders.closings("E1", "S1", List.of("OS1", "OS2"))).thenReturn(List.of(
                new Closing("OS1", Closing.PAID, 2000, clerk, null, List.of(new Receipt("CASH", 100, "TWD", 1000, clerk))),
                new Closing("OS2", Closing.CANCELLED, 3000, new Actor(Actor.SYSTEM, null), "超时", List.of())));
        mvc.perform(closings().header(InternalHttp.TOKEN_HEADER, "wire")).andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"storeOrderNo":"OS1","action":"PAID","occurredAt":2000,"actor":{"kind":"STAFF","no":"SF-1"},
                          "receipts":[{"method":"CASH","amountMinor":100,"currency":"TWD","receivedAt":1000,
                            "actor":{"kind":"STAFF","no":"SF-1"}}]},
                         {"storeOrderNo":"OS2","action":"CANCELLED","occurredAt":3000,"actor":{"kind":"SYSTEM"},
                          "reason":"超时","receipts":[]}]"""));
    }

    private static MockHttpServletRequestBuilder closings() {
        return post("/internal/trade/store-orders/closings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"entityNo\":\"E1\",\"storeNo\":\"S1\",\"storeOrderNos\":[\"OS1\",\"OS2\"]}");
    }
}
