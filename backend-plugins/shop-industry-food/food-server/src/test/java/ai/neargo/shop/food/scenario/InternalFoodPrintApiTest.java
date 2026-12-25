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
import ai.neargo.shop.food.scope.FoodScopeTestSigning;
import ai.neargo.shop.food.server.api.InternalFoodPrintController;
import ai.neargo.shop.food.server.config.FoodInternalSecurityConfiguration;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.spi.FoodPrintFactsInternalApi;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.spi.food.DiningServiceEvent.Fired;
import java.math.BigDecimal;
import java.util.List;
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

/** 餐饮打印的内部接口（TDD-餐饮点餐事件与旁路 P2b·K2）：要服务令牌、只在开了打印时有、失败键放进结果带回。 */
class InternalFoodPrintApiTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(Host.class)
            .withPropertyValues("shop.food.enabled=true", "shop.services.internal-token=wire",
                    FoodScopeTestSigning.KEY_PROPERTY);
    private static final String REF = "{\"tenantNo\":\"MAIN\",\"entityNo\":\"E\",\"storeNo\":\"A\","
            + "\"sourceType\":\"KITCHEN_RELEASE\",\"factNo\":\"F1\",\"bizRevision\":\"1\",\"scene\":\"KITCHEN\","
            + "\"snapshotHash\":\"h\"}";

    @Test
    void freezeAndReadRoutesNeedTheTokenAndCarryPrintFailureKeys() {
        runner.withPropertyValues("shop.print.enabled=true").run(c -> {
            assertThat(c).hasNotFailed();
            var mvc = mvc(c);
            var prints = c.getBean(FoodPrintService.class);
            var facts = c.getBean(PrintSourceFactsPort.class);
            mvc.perform(post(FoodPrintFactsInternalApi.ROOT + "/kitchen").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"entityNo\":\"E\",\"storeNo\":\"A\",\"batchNo\":\"B1\"}"))
                    .andExpect(status().isUnauthorized());
            when(prints.freezeKitchen("E", "A", "B1")).thenReturn(false);
            perform(mvc, "/kitchen", "{\"entityNo\":\"E\",\"storeNo\":\"A\",\"batchNo\":\"B1\"}")
                    .andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(false));
            perform(mvc, "/checkout", "{\"entityNo\":\"E\",\"storeNo\":\"A\",\"settlementNo\":\"FS1\"}")
                    .andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(true));
            verify(prints).freezeCheckout("E", "A", "FS1");
            perform(mvc, "/fire", "{\"entityNo\":\"E\",\"storeNo\":\"A\",\"eventNo\":\"KE1\","
                    + "\"fired\":[{\"taskNo\":\"TK1\",\"qty\":2}]}")
                    .andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(true));
            verify(prints).freezeFire("E", "A", "KE1", List.of(new Fired("TK1", BigDecimal.TWO)));
            when(prints.preBill("E", "A", "C1")).thenThrow(BizException.of(ErrorCode.CONFLICT));
            perform(mvc, "/pre-bill", "{\"entityNo\":\"E\",\"storeNo\":\"A\",\"checkNo\":\"C1\"}")
                    .andExpect(status().isConflict());
            when(facts.snapshot(any(PrintFactRef.class))).thenThrow(new PrintFailure("print.factNotFound"));
            perform(mvc, "/snapshot", REF).andExpect(status().isOk())
                    .andExpect(jsonPath("$.failure").value("print.factNotFound"))
                    .andExpect(jsonPath("$.fact").doesNotExist());
        });
    }

    @Test
    void routesAreAbsentWithoutPrinting() {
        runner.run(c -> assertThat(c).doesNotHaveBean(InternalFoodPrintController.class));
    }

    private static ResultActions perform(MockMvc mvc, String op, String body)
            throws Exception {
        return mvc.perform(post(FoodPrintFactsInternalApi.ROOT + op).header(InternalHttp.TOKEN_HEADER, "wire")
                .with(FoodScopeTestSigning.system()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static MockMvc mvc(WebApplicationContext c) {
        return MockMvcBuilders.webAppContextSetup(c).addFilters(c.getBean(FilterChainProxy.class)).build();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({FoodInternalSecurityConfiguration.class, InternalFoodPrintController.class})
    static class Host {
        @Bean
        FoodPrintService prints() {
            return mock(FoodPrintService.class);
        }

        @Bean
        PrintSourceFactsPort facts() {
            return mock(PrintSourceFactsPort.class);
        }
    }
}
