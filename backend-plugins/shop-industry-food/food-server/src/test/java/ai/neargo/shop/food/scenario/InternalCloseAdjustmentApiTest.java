package ai.neargo.shop.food.scenario;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureAdvice;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentVO;
import ai.neargo.shop.food.server.api.InternalBusinessCloseController;
import ai.neargo.shop.food.service.BusinessCloseService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 餐饮独立部署时的补记：清单照样带得回，找不到单有自己的状态码（调用方靠它认出原因）。 */
class InternalCloseAdjustmentApiTest {
    private static final String BASE = "/internal/food/business-close/";
    private static final String SCOPE = "\"entity\":\"E\",\"store\":\"S\",\"actor\":\"A\"";

    @Test
    void listsAdjustmentsAndTellsAMissingOrderApart() throws Exception {
        var service = mock(BusinessCloseService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new InternalBusinessCloseController(service))
                .setControllerAdvice(new InternalFailureAdvice()).build();
        when(service.adjustments("E", "S", "A", "C")).thenReturn(List.of(new AdjustmentVO("F", "C", "D", "S1", "原因",
                "A", null, "SF2", null, "CHOSEN_BY_PROPOSER", Instant.EPOCH)));
        mvc.perform(post(BASE + "adjustments").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + SCOPE + ",\"closeNo\":\"C\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].approverNo").value("SF2"))
                .andExpect(jsonPath("$[0].approvalKind").value("CHOSEN_BY_PROPOSER"));
        when(service.adjust(any(), any(), any(), any(), any()))
                .thenThrow(BizException.of(ErrorCode.FOOD_ADJUST_ORDER_MISSING));
        mvc.perform(post(BASE + "adjust").contentType(MediaType.APPLICATION_JSON).content("{" + SCOPE
                        + ",\"key\":\"K\",\"request\":{\"originalCloseNo\":\"C\",\"currentDayNo\":\"D\","
                        + "\"coreReference\":\"S9\",\"reason\":\"原因\",\"approverNo\":\"SF2\"}}"))
                .andExpect(status().is(422));
    }
}
