package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.portal.internal.InternalIndustryOrderEndpoint;
import ai.neargo.shop.spi.trade.IndustryOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import java.util.List;
import org.junit.jupiter.api.Test;

class InternalDiningRoomOrderEndpointTest {
    @Test void dedicatedOriginalEndpointChecksExistingServiceTokenBeforeInvokingStaffCapability() {
        var orders=mock(IndustryOrderPort.class); var endpoint=new InternalIndustryOrderEndpoint(orders,"wire");
        var command=new IndustryOrderPort.Command(new IndustryOrderPort.Identity("MAIN","E","S","BUYER","STAFF"),
                new PricingSourceRef("FOOD","CART","CART",3,null,null),null,"QUOTE","a".repeat(64),
                IndustryOrderPort.Mode.POSTPAY,null);
        var request=new IndustryOrderInternalApi.Place(command,"ORIGINAL_BATCH");
        assertThat(endpoint.placeForDiningRoom(request,null).getStatusCode().value()).isEqualTo(401);
        verifyNoInteractions(orders);
        when(orders.placeForDiningRoom(command,"ORIGINAL_BATCH")).thenReturn(new IndustryOrderPort.Result("ORDER","SUB",
                "QUOTE","WAIT_PAY","CNY",100L,3,3,List.of(),"POSTPAY","WAIT_FULFILL",true));
        assertThat(endpoint.placeForDiningRoom(request,"wire").getStatusCode().value()).isEqualTo(200);
        verify(orders).placeForDiningRoom(command,"ORIGINAL_BATCH");
    }
    @Test void staffCancellationTokenGateKeepsOriginalKeyAndFulfillment() {
        var orders = mock(IndustryOrderPort.class);
        var endpoint = new InternalIndustryOrderEndpoint(orders, "wire");
        var command = new IndustryOrderPort.Command(
                new IndustryOrderPort.Identity("MAIN", "E", "S", "BUYER", "STAFF"),
                new PricingSourceRef("FOOD", "CART", "CART", 3, null, null), null, "QUOTE", "a".repeat(64),
                IndustryOrderPort.Mode.POSTPAY, null);
        var request = new IndustryOrderInternalApi.StoreCancel(command, "BATCH", "DINE_IN");
        assertThat(endpoint.cancelForStore(request, null).getStatusCode().value()).isEqualTo(401);
        verifyNoInteractions(orders);
        when(orders.cancelForStore(command, "BATCH", "DINE_IN")).thenReturn(new IndustryOrderPort.Result(
                "ORDER", "SUB", "QUOTE", "RELEASED", null, null, 3, 3, List.of(), "POSTPAY", null, false));
        assertThat(endpoint.cancelForStore(request, "wire").getStatusCode().value()).isEqualTo(200);
        verify(orders).cancelForStore(command, "BATCH", "DINE_IN");
    }
    @Test void cancelUnpaidIsTokenGatedForBothTheBuyerAndTheStore() {
        var orders = mock(IndustryOrderPort.class);
        var endpoint = new InternalIndustryOrderEndpoint(orders, "wire");
        var buyer = new IndustryOrderPort.Identity("MAIN", "E", "S", "BUYER", "BUYER");
        var scope = new ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope("MAIN", "E", "S");
        var own = new IndustryOrderInternalApi.CancelUnpaid(buyer, "ORDER", "R");
        var store = new IndustryOrderInternalApi.StoreCancelUnpaid(scope, "STAFF", "ORDER", "R");
        assertThat(endpoint.cancelUnpaid(own, null).getStatusCode().value()).isEqualTo(401);
        assertThat(endpoint.cancelUnpaidForStore(store, null).getStatusCode().value()).isEqualTo(401);
        verifyNoInteractions(orders);
        var receipt = new IndustryOrderPort.Result("ORDER", "SUB", "QUOTE", "CANCELLED", "CNY", 100L, 3, 2,
                List.of(), "PREPAY", null, false);
        when(orders.cancelUnpaid(buyer, "ORDER", "R")).thenReturn(receipt);
        when(orders.cancelUnpaidForStore(scope, "STAFF", "ORDER", "R")).thenReturn(receipt);
        assertThat(endpoint.cancelUnpaid(own, "wire").getStatusCode().value()).isEqualTo(200);
        assertThat(endpoint.cancelUnpaidForStore(store, "wire").getStatusCode().value()).isEqualTo(200);
        verify(orders).cancelUnpaid(buyer, "ORDER", "R");
        verify(orders).cancelUnpaidForStore(scope, "STAFF", "ORDER", "R");
    }
}
