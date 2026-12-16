package ai.neargo.commerce.starter.http;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.common.StoreRef;

import org.springframework.http.ResponseEntity;

/** Hands the current request, already authorized for {@code capability}, to the mall service. */
public interface MallHttpDispatchPort {
    /**
     * @param store null for tenant-wide catalog maintenance
     * @param body the request body as received; null when there is none
     * @param approvalChecked the host has run its approval gate for this exact body
     */
    record Call(ActorContext actor, StoreRef store, String capability, byte[] body,
                boolean approvalChecked, String approvalNo) {}

    ResponseEntity<Object> dispatch(Call call);
}
