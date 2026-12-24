package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Result;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** Internal source-bound commands, never a public API accepting a caller-supplied buyer. */
public interface IndustryOrderInternalApi {
    String ROOT = "/internal/trade/industry-orders";
    @PostExchange(ROOT + "/accept-unpaid") Result acceptUnpaid(@RequestBody Get request);
    @PostExchange(ROOT + "/store/dining-room/place") Result placeForDiningRoom(@RequestBody Place request);
    @PostExchange(ROOT + "/store/place") Result placeForStore(@RequestBody Place request);
    @PostExchange(ROOT + "/store/query") Result queryForStore(@RequestBody Query request);
    @PostExchange(ROOT + "/service/place") Result placeForService(@RequestBody ServicePlace request);
    @PostExchange(ROOT + "/place") Result place(@RequestBody Place request);
    @PostExchange(ROOT + "/query") Result query(@RequestBody Query request);
    @PostExchange(ROOT + "/get") Result get(@RequestBody Get request);
    @PostExchange(ROOT + "/cancel") Result cancel(@RequestBody Place request);
    @PostExchange(ROOT + "/store/get") Result getForStore(@RequestBody StoreGet request);
    @PostExchange(ROOT + "/store/cancel") Result cancelForStore(@RequestBody StoreCancel request);
    @PostExchange(ROOT + "/cancel-unpaid") Result cancelUnpaid(@RequestBody CancelUnpaid request);
    @PostExchange(ROOT + "/store/cancel-unpaid") Result cancelUnpaidForStore(@RequestBody StoreCancelUnpaid request);
    @PostExchange(ROOT + "/statuses") Map<String, String> statuses(@RequestBody Statuses request);
    record Statuses(String tenantNo, String buyerNo, List<String> orderNos) { }
    record CancelUnpaid(Identity identity, String orderNo, String reason) { }
    record StoreCancelUnpaid(Scope scope, String actorNo, String orderNo, String reason) { }
    record ServicePlace(Command command, String key, String fulfillment, boolean staff) {
        @Override public String toString() { return "IndustryServicePlace[REDACTED]"; }
    }
    record StoreCancel(Command command, String key, String fulfillment) {
        @Override public String toString() { return "IndustryStoreCancel[REDACTED]"; }
    }
    record StoreGet(Scope scope, String actorNo, String orderNo) { }
    record Place(Command command, String key) {
        @Override public String toString() { return "IndustryOrderPlace[REDACTED]"; }
    }
    record Query(Identity identity, String key) { }
    record Get(Identity identity, String orderNo) { }
}
