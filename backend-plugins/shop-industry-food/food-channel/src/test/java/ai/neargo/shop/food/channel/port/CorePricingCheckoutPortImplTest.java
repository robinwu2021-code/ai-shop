package ai.neargo.shop.food.channel.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.PricingCheckoutInternalApi;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 独立部署的餐饮向零售报价：说得出名字的拒绝原样带回，其余照状态码 */
class CorePricingCheckoutPortImplTest {
    private final PricingCheckoutInternalApi api = mock(PricingCheckoutInternalApi.class);

    @ParameterizedTest
    @CsvSource({"404,MEMBER_ACCOUNT_REQUIRED,MEMBER_ACCOUNT_REQUIRED", "404,NOT_FOUND,NOT_FOUND", "404,,NOT_FOUND",
            "404,SOMETHING_ELSE,NOT_FOUND", "409,CONFLICT,CONFLICT", "503,,PRICING_OWNER_UNSUPPORTED"})
    void refusalsKeepTheirReason(int status, String sent, ErrorCode expected) {
        doThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR, "platform", status, "refused", null, sent, null))
                .when(api).quoteStaff(any());
        assertThatThrownBy(() -> new CorePricingCheckoutPortImpl(() -> api).quoteStaff(new Scope("MAIN", "E", "S"),
                "STAFF", new PricingSourceRef("FOOD", "CART", "C", 4, null, null), null, "KEY"))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
