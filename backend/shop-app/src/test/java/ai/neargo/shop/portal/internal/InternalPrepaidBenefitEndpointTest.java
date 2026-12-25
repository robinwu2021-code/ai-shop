package ai.neargo.shop.portal.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort;
import ai.neargo.shop.spi.trade.IndustryOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingCheckoutInternalApi;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.svc.InternalServiceResponses;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

/** 先付单的报价、复核与下单被拒时带上错误码名，状态码不变（零售-先付单用活动券与整单折扣 §3） */
class InternalPrepaidBenefitEndpointTest {
    private final PricingCheckoutPort pricing = mock(PricingCheckoutPort.class);
    private final IndustryOrderPort orders = mock(IndustryOrderPort.class);

    /** 柜台已收过钱、不能再线上付：行业应用要能告诉顾客原因，状态码与原来的冲突一样 */
    @Test
    void paymentSaysTheCounterAlreadyTookMoney() {
        var checkout = mock(IndustryCheckoutPort.class);
        when(checkout.pay(any())).thenThrow(BizException.of(ErrorCode.ORDER_PAY_AT_COUNTER));
        var response = new InternalIndustryCheckoutEndpoint(checkout, "wire").pay(null, "wire");
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getHeaders().getFirst(InternalServiceResponses.ERROR_CODE_HEADER))
                .isEqualTo("ORDER_PAY_AT_COUNTER");
    }

    @Test
    void quotesRevalidationsAndPlacementsSayWhyTheyRefused() {
        var refusal = BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
        when(pricing.quoteStaff(any(), any(), any(), any(), any())).thenThrow(refusal);
        when(pricing.quoteCustomer(any(), any(), any(), any())).thenThrow(refusal);
        when(pricing.revalidateStaff(any(), any(), any(), any(), any())).thenThrow(refusal);
        when(pricing.revalidateCustomer(any(), any(), any(), any())).thenThrow(refusal);
        when(orders.place(any(), any())).thenThrow(refusal);
        when(orders.placeForStore(any(), any())).thenThrow(refusal);
        when(orders.placeForDiningRoom(any(), any())).thenThrow(refusal);
        when(orders.placeForService(any(), any(), any(), anyBoolean())).thenThrow(refusal);
        var quote = new InternalPricingCheckoutEndpoint(pricing, "wire");
        var place = new InternalIndustryOrderEndpoint(orders, "wire");

        for (ResponseEntity<?> response : List.<ResponseEntity<?>>of(
                quote.quoteStaff(new PricingCheckoutInternalApi.StaffQuote(null, null, null, null, null), "wire"),
                quote.quoteCustomer(new PricingCheckoutInternalApi.CustomerQuote(null, null, null, null), "wire"),
                quote.revalidateStaff(new PricingCheckoutInternalApi.StaffRead(null, null, null, null, null), "wire"),
                quote.revalidateCustomer(new PricingCheckoutInternalApi.CustomerRead(null, null, null, null), "wire"),
                place.place(new IndustryOrderInternalApi.Place(null, null), "wire"),
                place.placeForStore(new IndustryOrderInternalApi.Place(null, null), "wire"),
                place.placeForDiningRoom(new IndustryOrderInternalApi.Place(null, null), "wire"),
                place.placeForService(new IndustryOrderInternalApi.ServicePlace(null, null, null, true), "wire"))) {
            assertThat(response.getStatusCode().value()).isEqualTo(500);
            assertThat(response.getHeaders().getFirst(InternalServiceResponses.ERROR_CODE_HEADER))
                    .isEqualTo("COUPON_NOT_APPLICABLE");
        }
    }
}
