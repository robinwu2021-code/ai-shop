package ai.neargo.shop.portal.biz;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementQueryService;
import ai.neargo.shop.merchant.brand.ManagementScopeService;
import ai.neargo.shop.merchant.brand.PaymentMerchantScopeService;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchant.organization.OperatingEntityService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 编号不进路径（09-API设计 §0.6）：新路径与 pocket/ai-shop-bapp 的弃用旧路径走同一个服务调用
 * （10-pocket接口对照表；旧路径在对方切换后删除）。
 */
class BizNoIdPathAliasTest {
    private static final Actor ACTOR = new Actor("MAIN", "USER:U1");
    private final ManagementAccess access = mock(ManagementAccess.class);

    private MockMvc mvc(Object controller) {
        when(access.actor()).thenReturn(ACTOR);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void operatingEntityDetailAndCreateResultAnswerOnBothPaths() throws Exception {
        var service = mock(OperatingEntityService.class);
        var mvc = mvc(new BizAppOperatingEntityController(access, service));
        mvc.perform(get("/biz/app/operating-entity").param("id", "OE1")).andExpect(status().isOk());
        mvc.perform(get("/biz/app/operating-entities/OE1")).andExpect(status().isOk());
        verify(service, times(2)).get(ACTOR, "OE1");
        mvc.perform(get("/biz/app/operating-entities/create-result").param("key", "K1")).andExpect(status().isOk());
        mvc.perform(get("/biz/app/operating-entities/create-results/K1")).andExpect(status().isOk());
        verify(service, times(2)).result(ACTOR, "K1");
    }

    @Test
    void grantOptionsAndGrantCommandAnswerOnBothPaths() throws Exception {
        var scopes = mock(ManagementScopeService.class);
        var queries = mock(ManagementQueryService.class);
        var resolver = mock(ChainScopeResolver.class);
        when(resolver.group(ACTOR, "M1")).thenReturn("M1");
        var mvc = mvc(new BizManagementController(access, scopes, queries, mock(PaymentMerchantScopeService.class), resolver));
        mvc.perform(get("/biz/space/grant-options").param("managementNo", "M1").param("brandNo", "B1"))
                .andExpect(status().isOk());
        mvc.perform(get("/biz/management/spaces/M1/grant-options").param("brandNo", "B1")).andExpect(status().isOk());
        verify(queries, times(2)).grantOptions(ACTOR, "M1", "B1", null, 20);
        mvc.perform(get("/biz/space/grant-command").param("managementNo", "M1").param("action", "GRANT")
                .param("operationId", "OP1")).andExpect(status().isOk());
        mvc.perform(get("/biz/management/spaces/M1/grant-commands/GRANT").param("operationId", "OP1"))
                .andExpect(status().isOk());
        verify(scopes, times(2)).grantResult(ACTOR, "M1", "GRANT", "OP1");
    }
}
