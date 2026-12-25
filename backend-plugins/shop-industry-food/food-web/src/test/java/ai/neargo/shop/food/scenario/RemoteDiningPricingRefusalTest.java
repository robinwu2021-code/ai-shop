package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.DiningQuoteReq;
import ai.neargo.shop.food.foodclient.RemoteDiningPricingService;
import ai.neargo.shop.food.service.DiningPricingService;
import ai.neargo.shop.food.spi.DiningPricingInternalApi;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 店员报价：会员没有顾客账号要说得出来，与「数据不存在」分开（同进程见 {@code DiningPricingServiceTest}） */
class RemoteDiningPricingRefusalTest {
    @ParameterizedTest
    @CsvSource({"404,MEMBER_ACCOUNT_REQUIRED,40050", "404,NOT_FOUND,10404", "404,,10404", "404,SOMETHING_ELSE,10404",
            "409,CONFLICT,10409"})
    void standaloneKeepsTheReason(int status, String sent, int expected) {
        var api = mock(DiningPricingInternalApi.class);
        doThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR, "food", status, "refused", null, sent, null))
                .when(api).staffQuote(any());
        refused(new RemoteDiningPricingService(api), expected);
    }

    private static void refused(DiningPricingService service, int expected) {
        assertThatThrownBy(() -> service.staffQuote("E", "S", "STAFF", new DiningQuoteReq("C", 4, null), "KEY"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode().code()).isEqualTo(expected));
    }
}
