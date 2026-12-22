package ai.neargo.shop.food.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.channel.port.CoreIndustryOrderPortImpl;
import ai.neargo.shop.spi.trade.IndustryOrderInternalApi;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CoreDiningRoomOrderPortTest {
    @Test void diningRoomPlacementUsesExplicitOriginalCapabilityAndSamePersistedBatchKey() {
        var api=mock(IndustryOrderInternalApi.class);
        var command=new IndustryOrderPort.Command(new IndustryOrderPort.Identity("MAIN","E","S","BUYER","STAFF"),
                new PricingSourceRef("FOOD","CART","CART",3,null,null),null,"QUOTE","a".repeat(64),
                IndustryOrderPort.Mode.POSTPAY,null);
        var receipt=new IndustryOrderPort.Result("ORDER","SUB","QUOTE","WAIT_PAY","CNY",100L,3,3,List.of(),
                "POSTPAY","WAIT_FULFILL",true);
        when(api.placeForDiningRoom(any())).thenReturn(receipt);
        assertThat(new CoreIndustryOrderPortImpl(() -> api).placeForDiningRoom(command,"ORIGINAL_BATCH")).isEqualTo(receipt);
        verify(api).placeForDiningRoom(new IndustryOrderInternalApi.Place(command,"ORIGINAL_BATCH"));
        verify(api,never()).placeForStore(any()); verify(api,never()).place(any());
    }
    @Test void cancellationKeepsOriginalFulfillmentAndDoesNotCallConsumerCancellation() {
        var api = mock(IndustryOrderInternalApi.class);
        var command = new IndustryOrderPort.Command(
                new IndustryOrderPort.Identity("MAIN", "E", "S", "BUYER", "STAFF"),
                new PricingSourceRef("FOOD", "CART", "CART", 3, null, null), null, "QUOTE", "a".repeat(64),
                IndustryOrderPort.Mode.POSTPAY, null);
        var receipt = new IndustryOrderPort.Result("ORDER", "SUB", "QUOTE", "RELEASED", null, null,
                3, 3, List.of(), "POSTPAY", null, false);
        when(api.cancelForStore(any())).thenReturn(receipt);
        assertThat(new CoreIndustryOrderPortImpl(() -> api).cancelForStore(command, "BATCH", "DINE_IN"))
                .isEqualTo(receipt);
        verify(api).cancelForStore(new IndustryOrderInternalApi.StoreCancel(command, "BATCH", "DINE_IN"));
        verify(api, never()).cancel(any());
    }
    @Test void buyerOrderStatusesAreReadInOneCall() {
        var api = mock(IndustryOrderInternalApi.class);
        var asked = new IndustryOrderInternalApi.Statuses("MAIN", "BUYER", List.of("O1", "O2"));
        when(api.statuses(asked)).thenReturn(Map.of("O1", "PAID"));
        assertThat(new CoreIndustryOrderPortImpl(() -> api).statuses("MAIN", "BUYER", List.of("O1", "O2")))
                .containsOnly(Map.entry("O1", "PAID"));
    }
    @Test void cancelUnpaidReachesRetailWhenFoodIsDeployedAlone() {
        var api = mock(IndustryOrderInternalApi.class);
        var buyer = new IndustryOrderPort.Identity("MAIN", "E", "S", "BUYER", "BUYER");
        var scope = new ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope("MAIN", "E", "S");
        var receipt = new IndustryOrderPort.Result("ORDER", "SUB", "QUOTE", "CANCELLED", "CNY", 100L,
                3, 2, List.of(), "PREPAY", null, false);
        when(api.cancelUnpaid(new IndustryOrderInternalApi.CancelUnpaid(buyer, "ORDER", "R"))).thenReturn(receipt);
        when(api.cancelUnpaidForStore(new IndustryOrderInternalApi.StoreCancelUnpaid(scope, "STAFF", "ORDER", "R")))
                .thenReturn(receipt);
        var port = new CoreIndustryOrderPortImpl(() -> api);
        assertThat(port.cancelUnpaid(buyer, "ORDER", "R")).isEqualTo(receipt);
        assertThat(port.cancelUnpaidForStore(scope, "STAFF", "ORDER", "R")).isEqualTo(receipt);
    }
}
