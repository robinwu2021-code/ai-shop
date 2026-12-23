package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.food.scope.FoodScopeTestSigning;
import ai.neargo.shop.food.server.api.InternalBatchCollectionController;
import ai.neargo.shop.food.server.config.FoodInternalSecurityConfiguration;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionInternalApi;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.svc.InternalHttp;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;

class InternalBatchCollectionApiTest {
    @Test void retailReadsEachTablesShareAndNeedsTheServiceToken() {
        new WebApplicationContextRunner().withUserConfiguration(Host.class).withPropertyValues("shop.food.enabled=true",
                "shop.services.internal-token=wire", FoodScopeTestSigning.KEY_PROPERTY).run(c -> {
            var mvc = MockMvcBuilders.webAppContextSetup(c).addFilters(c.getBean(FilterChainProxy.class)).build();
            String request = "{\"entityNo\":\"E\",\"storeNo\":\"A\",\"batchNos\":[\"B1\"]}";
            mvc.perform(post(IndustryBatchCollectionInternalApi.LIST).header(InternalHttp.TOKEN_HEADER, "wire")
                            .with(FoodScopeTestSigning.system()).contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].batchNo").value("B1"))
                    .andExpect(jsonPath("$[0].shares[0].status").value("SETTLED"))
                    .andExpect(jsonPath("$[0].shares[0].storeOrderNo").value("SO1"))
                    .andExpect(jsonPath("$[0].shares[0].amountMinor").value(980))
                    .andExpect(jsonPath("$[0].shares[1].status").value("OPEN"));
            mvc.perform(post(IndustryBatchCollectionInternalApi.LIST).contentType(MediaType.APPLICATION_JSON)
                    .content(request)).andExpect(status().isUnauthorized());
        });
    }

    @Configuration(proxyBeanMethods = false) @EnableWebMvc
    @Import({FoodInternalSecurityConfiguration.class, InternalBatchCollectionController.class})
    static class Host {
        @Bean IndustryBatchCollectionPort collections() {
            return (entity, store, batches) -> {
                assertThat(List.of(entity, store)).containsExactly("E", "A");
                assertThat(batches).containsExactly("B1");
                return List.of(new IndustryBatchCollectionPort.Batch("B1", List.of(
                        new IndustryBatchCollectionPort.Share("C1", IndustryBatchCollectionPort.Status.SETTLED, "SO1", 980, "TWD"),
                        new IndustryBatchCollectionPort.Share("C2", IndustryBatchCollectionPort.Status.OPEN, null, 0, null))));
            };
        }
    }
}
