package ai.neargo.shop.food.scenario;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureAdvice;
import ai.neargo.shop.food.server.api.InternalBusinessCloseController;
import ai.neargo.shop.food.service.BusinessCloseService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 餐饮独立部署时的结转：提的人自己来批有自己的状态码，调用方靠它认出原因。 */
class InternalCloseCarryApiTest {
    @Test
    void tellsTheSamePersonApart() throws Exception {
        var service = mock(BusinessCloseService.class);
        when(service.approveCarry(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(BizException.of(ErrorCode.FOOD_CARRY_SAME_PERSON));
        MockMvcBuilders.standaloneSetup(new InternalBusinessCloseController(service))
                .setControllerAdvice(new InternalFailureAdvice()).build()
                .perform(post("/internal/food/business-close/approve-carry").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"entity":"E","store":"S","actor":"A","closeNo":"C","exceptionNo":"X",
                                 "request":{"version":1},"key":"K"}"""))
                .andExpect(status().is(424));
    }
}
