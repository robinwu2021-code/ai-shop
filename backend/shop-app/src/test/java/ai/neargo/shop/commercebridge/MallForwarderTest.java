package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ai.neargo.commerce.api.common.*;

import ai.neargo.commerce.starter.http.MallHttpDispatchPort.Call;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import tools.jackson.databind.json.JsonMapper;

class MallForwarderTest {
    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** A store created while platstore was down can reach nothing but the mall, so the mall has to make up the opening. */
    @ParameterizedTest
    @EnumSource(value = StoreStatus.class, names = {"SETUP", "ACTIVE"})
    void opensAnUnfinishedStoreBeforeForwarding(StoreStatus status) {
        var store = new StoreRef("MAIN", "S");
        var actor = new ActorContext("MAIN", SubjectKind.ACCOUNT, "P", "fp", new RawPrincipalIdentity("BIZ", "USR", "U"));
        var authority = mock(ShopMallAuthority.class);
        when(authority.authorize(any(), any(), any())).thenReturn(mock(AuthorizationDecision.class));
        var stores = mock(ShopCommerceStoreAdapter.class);
        when(stores.current(store)).thenReturn(new StoreSnapshot(store, "E", "RETAIL", status, CommerceModel.STORE_V1));
        var client = mock(PlatstoreMallClient.class);
        when(client.send(any(), any(), any(), any(), any())).thenReturn(
                new PlatstoreMallClient.Reply(200, JsonMapper.builder().build().readTree("{\"code\":0}")));
        var malls = mock(PlatstoreStores.class);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(
                new MockHttpServletRequest("GET", "/biz/stores/S/mall/products")));

        var reply = new MallForwarder(authority, stores, client, malls)
                .dispatch(new Call(actor, store, "commerce:mall:browse", null, false, null));

        assertEquals(200, reply.getStatusCode().value());
        var order = inOrder(malls, client);
        order.verify(malls, times(status == StoreStatus.SETUP ? 1 : 0)).created("S");
        order.verify(client).send(any(), any(), any(), any(), any());
    }
}
