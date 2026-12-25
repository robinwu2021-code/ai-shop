package ai.neargo.shop.commerce.api.internal;

import ai.neargo.shop.commerce.policy.CatalogSourceTransportPolicy;
import ai.neargo.shop.food.scope.FoodScopeCredentials;
import ai.neargo.shop.spi.commerce.ChannelFulfillmentTriggerInternalApi;
import ai.neargo.shop.spi.commerce.ChannelFulfillmentTriggerPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.SystemScopedInternalCalls;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/**
 * Original service authentication and signed SYSTEM body precede a scoped import lookup; ACK means
 * durable intent only.
 */
@RestController
public class InternalChannelFulfillmentTriggerController {
    private final SystemScopedInternalCalls calls;
    private final ChannelFulfillmentTriggerPort trigger;
    private final ObjectMapper json;

    public InternalChannelFulfillmentTriggerController(
            String token,
            String current,
            String previous,
            ChannelFulfillmentTriggerPort trigger,
            ObjectMapper json,
            Clock clock) {
        this.calls = new SystemScopedInternalCalls(token, current, previous, clock);
        this.trigger = trigger;
        this.json = json;
    }

    @PostMapping(ChannelFulfillmentTriggerInternalApi.PATH)
    public ResponseEntity<?> record(
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String token,
            @RequestHeader(value = FoodScopeCredentials.HEADER, required = false) String scope,
            @RequestBody byte[] body) {
        return calls.invoke(
                token,
                scope,
                ChannelFulfillmentTriggerInternalApi.PATH,
                body,
                () ->
                        trigger.record(
                                CatalogSourceTransportPolicy.read(
                                        json, body, ChannelFulfillmentTriggerPort.Request.class)));
    }
}
