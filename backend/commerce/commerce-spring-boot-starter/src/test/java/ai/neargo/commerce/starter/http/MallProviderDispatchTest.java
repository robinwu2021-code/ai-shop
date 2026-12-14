package ai.neargo.commerce.starter.http;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.common.SubjectKind;
import ai.neargo.commerce.api.mall.StorefrontFacade;

import org.junit.jupiter.api.Test;

class MallProviderDispatchTest {
    @Test
    void authorizedStoreAndCapabilityReachRemoteWithoutExecutingLocalCatalog() {
        var actor = new ActorContext("MAIN", SubjectKind.ACCOUNT, "buyer", "session");
        var store = new StoreRef("MAIN", "A");
        var context =
                new MallHttpContextPort() {
                    public ActorContext operator(String cap) {
                        throw new AssertionError();
                    }

                    public Buyer buyer(String no, String cap) {
                        assertEquals(store.storeNo(), no);
                        assertEquals("commerce:mall:browse", cap);
                        return new Buyer(actor, store);
                    }

                    public String payerReference(String channel, String method) {
                        throw new AssertionError();
                    }
                };
        StorefrontFacade embedded =
                (a, s) -> {
                    throw new AssertionError("unexpected local execution");
                };
        var controller = new CommerceStorefrontHttpController(embedded, context, null);
        controller.dispatchWith(
                (call, local) -> {
                    assertEquals(actor, call.actor());
                    assertEquals(store, call.store());
                    assertEquals("commerce:mall:browse", call.capability());
                    return "remote";
                });
        assertEquals("remote", controller.products("A"));
    }
}
