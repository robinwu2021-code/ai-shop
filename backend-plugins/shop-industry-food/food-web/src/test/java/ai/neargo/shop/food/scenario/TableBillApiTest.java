package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.mp.MpTableController;
import ai.neargo.shop.food.api.stream.FoodTableStreamTransport;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.TableBillVO;
import ai.neargo.shop.food.foodclient.RemoteFoodTableViewService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.FoodTableViewInternalApi;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 整桌帐单的对外形状与独立部署转发（TDD-餐饮整桌帐单）。 */
class TableBillApiTest {
    private static final TableBillVO BILL = new TableBillVO("OPEN", "TWD", Instant.parse("2026-12-23T04:00:00Z"), true,
            List.of(new TableBillVO.BatchVO("B1", Instant.parse("2026-12-23T03:00:00Z"),
                    List.of(new TableBillVO.LineVO("L1", "牛肉面", List.of("大碗"), BigDecimal.TWO, BigDecimal.ONE, 180, null)))),
            1, 180, 0, 0, 180, 0, 180, null);

    @Test void theSessionInTheBodyAndTheTokenHeaderIdentifyTheTable() throws Exception {
        var views = mock(FoodTableViewService.class);
        when(views.customerBill(any())).thenReturn(BILL);
        var mvc = MockMvcBuilders.standaloneSetup(new MpTableController(views, mock(FoodTableStreamTransport.class))).build();
        mvc.perform(post("/mp/x/food/table/bill/get").header("X-Food-Session", "secret")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"sessionNo\":\"G1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estimated").value(true))
                .andExpect(jsonPath("$.pendingBatches").value(1))
                .andExpect(jsonPath("$.batches[0].lines[0].returnedQty").value(1))
                .andExpect(jsonPath("$.batches[0].lines[0].amountMinor").value(180))
                .andExpect(jsonPath("$.dueMinor").value(180));
        verify(views).customerBill(new CartAccess("G1", "secret", null));
    }

    @Test void theRemoteServiceForwardsTheBillAndRejectsAnEmptyAnswer() {
        var api = mock(FoodTableViewInternalApi.class);
        var access = new CartAccess("G1", "secret", null);
        when(api.bill(access)).thenReturn(BILL).thenReturn(null);
        var remote = new RemoteFoodTableViewService(api);
        assertThat(remote.customerBill(access)).isEqualTo(BILL);
        assertThatThrownBy(() -> remote.customerBill(access)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
}
