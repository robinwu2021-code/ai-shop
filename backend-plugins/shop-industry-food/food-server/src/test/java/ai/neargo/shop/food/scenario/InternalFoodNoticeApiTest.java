package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.scope.FoodScopeTestSigning;
import ai.neargo.shop.food.server.api.InternalFoodNoticeController;
import ai.neargo.shop.food.server.config.FoodInternalSecurityConfiguration;
import ai.neargo.shop.food.service.FoodNoticeService;
import ai.neargo.shop.food.service.FoodServiceCallService;
import ai.neargo.shop.food.spi.FoodNoticeInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;

/** 门店通知与顾客叫人的内部接口：要服务令牌，业务拒绝按状态码带回。 */
class InternalFoodNoticeApiTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(Host.class)
            .withPropertyValues("shop.food.enabled=true", "shop.services.internal-token=wire",
                    FoodScopeTestSigning.KEY_PROPERTY);

    @Test
    void routesNeedTheTokenAndPassTheCommandThrough() {
        runner.run(c -> {
            assertThat(c).hasNotFailed();
            var mvc = mvc(c);
            var notices = c.getBean(FoodNoticeService.class);
            var calls = c.getBean(FoodServiceCallService.class);
            var called = new OutboxEnvelope("EV1", "PLATFORM", "EV1", "FOOD_CALL", "FCAL1", "CUSTOMER_CALL", 1,
                    "FOOD:CALL:FCAL1", 1, "{}", Instant.parse("2026-12-23T04:00:00Z"));
            String event = JsonMapper.builder().build().writeValueAsString(called);
            mvc.perform(post(FoodNoticeInternalApi.ROOT + "/ingest").contentType(MediaType.APPLICATION_JSON)
                    .content(event)).andExpect(status().isUnauthorized());
            when(notices.ingest(called)).thenReturn(1);
            perform(mvc, "/ingest", event).andExpect(status().isOk()).andExpect(jsonPath("$.count").value(1));
            when(notices.expire(1000)).thenReturn(7);
            perform(mvc, "/expire", "{\"limit\":1000}").andExpect(jsonPath("$.count").value(7));
            perform(mvc, "/claim", "{\"entityNo\":\"E\",\"storeNo\":\"A\",\"actor\":\"U1\",\"deviceNo\":\"D1\"}")
                    .andExpect(status().isOk());
            verify(notices).claim("E", "A", "U1", "D1");
            perform(mvc, "/rules", "{\"entityNo\":\"E\",\"storeNo\":\"A\"}").andExpect(status().isOk());
            verify(notices).rules("E", "A");
            when(calls.call(any(), any())).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
            perform(mvc, "/call", "{\"access\":{\"sessionNo\":\"G1\",\"accessToken\":\"t\"},"
                    + "\"request\":{\"sessionNo\":\"G1\",\"kind\":\"SERVICE\"}}")
                    .andExpect(status().isNotFound());
        });
    }

    private static ResultActions perform(MockMvc mvc, String op, String body)
            throws Exception {
        return mvc.perform(post(FoodNoticeInternalApi.ROOT + op).header(InternalHttp.TOKEN_HEADER, "wire")
                .with(FoodScopeTestSigning.system()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static MockMvc mvc(WebApplicationContext c) {
        return MockMvcBuilders.webAppContextSetup(c).addFilters(c.getBean(FilterChainProxy.class)).build();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({FoodInternalSecurityConfiguration.class, InternalFoodNoticeController.class})
    static class Host {
        @Bean
        FoodNoticeService notices() {
            return mock(FoodNoticeService.class);
        }

        @Bean
        FoodServiceCallService calls() {
            return mock(FoodServiceCallService.class);
        }
    }
}
