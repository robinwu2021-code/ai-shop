package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.mall.StorefrontFacade;
import ai.neargo.commerce.api.mall.reporting.PurchaseOrderQueryPort;
import ai.neargo.commerce.api.port.MallStoreWriter;
import ai.neargo.commerce.api.port.MallStoreWriter.*;
import ai.neargo.commerce.starter.http.*;
import ai.neargo.svc.context.SignedContextCodec;
import ai.neargo.svc.guard.SignedContextVerifier;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class MallProviderRouterTest {
    @Test void entityRefundUsesTheOrderOwnerWhenOrdinaryOrderReportingExcludesIt() {
        var entity=mock(EntityPlanMallRoute.class);
        var remote=mock(PlatstoreMallClient.class);
        var store=new StoreRef("MAIN","S");
        var writers=mock(MallStoreWriter.class);
        when(writers.resolve(store,Provider.EMBEDDED)).thenReturn(new Owner(Provider.PLATSTORE,9,State.ACTIVE));
        when(entity.find("MAIN","O")).thenReturn(Optional.of(new EntityPlanMallRoute.Scope("E","S")));
        var path="/internal/platform-mall/v1/stores/S/orders/O/refund-result";
        var json=tools.jackson.databind.json.JsonMapper.builder().build();
        when(remote.send(argThat(c->"SERVICE".equals(c.realm()) && "E".equals(c.entity())
                && "S".equals(c.store()) && c.actions().contains("MALL_WRITER_EPOCH_9")),
                eq("POST"),eq(path),eq("application/json"),any()))
                .thenReturn(new PlatstoreMallClient.Reply(200,json.readTree("{\"acknowledged\":true}")));
        var router=new MallProviderRouter(new MallRoutingProperties(null,null),writers,mock(ShopMallAuthority.class),
                mock(ShopCommerceStoreAdapter.class),remote,mock(PurchaseOrderQueryPort.class),entity);
        assertTrue(router.deliver("MAIN","O","P","R",()->{throw new AssertionError("wrong embedded writer");}));

    }

    @Test void entityStageSendsItsBoundEpochAndPropagatesFreezeWithoutTryingTheOldWriter() {
        var remote=mock(PlatstoreMallClient.class);
        var writers=mock(MallStoreWriter.class);
        var json=tools.jackson.databind.json.JsonMapper.builder().build();
        var store=new StoreRef("MAIN","S");
        when(writers.resolve(store,Provider.EMBEDDED)).thenReturn(new Owner(Provider.PLATSTORE,7,State.PAUSED));
        var route=new EntityPlanMallRoute(mock(org.springframework.jdbc.core.JdbcTemplate.class),json,writers,
                new MallRoutingProperties(null,null),remote,mock(ShopMallAuthority.class));
        when(remote.send(argThat(c->"SERVICE".equals(c.realm()) && "ai-shop".equals(c.operator())
                && "E".equals(c.entity()) && c.points().equals(List.of("platstore:entity-plan:fulfill"))
                && c.actions().contains("MALL_WRITER_EPOCH_7")),eq("POST"),
                eq("/internal/platform-mall/v1/stores/S/entity-plan/fulfill"),eq("application/json"),any()))
                .thenReturn(new PlatstoreMallClient.Reply(503,json.readTree("{\"msg\":\"MALL_WRITER_DRAINING\"}")));
        var failure=assertThrows(ai.neargo.commerce.api.mall.MallException.class,()->route.run(
                new EntityPlanMallRoute.Scope("E","S"),null,"fulfill",Map.of("orderNo","O"),Boolean.class,
                ()->{throw new AssertionError("stale local writer");}));
        assertEquals("MALL_WRITER_DRAINING",failure.code());
    }

    @Test void ordinaryStorefrontRouteUsesOriginalPrincipalAndPreservesRemoteResponseStatus() throws Exception {
        var result = new AtomicReference<SignedContextVerifier.Result>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String key = UUID.randomUUID().toString();
        String path = "/biz/stores/A/mall/products";
        server.createContext(path,exchange -> {
            var h=exchange.getRequestHeaders();
            result.set(new SignedContextVerifier(key).verify(h.getFirst(SignedContextCodec.HEADER_CONTEXT),
                    h.getFirst(SignedContextCodec.HEADER_SIGNATURE),"GET",path,new byte[0],System.currentTimeMillis()));
            byte[] bytes="{\"code\":10409,\"msg\":\"VERSION_CONFLICT\",\"data\":null}".getBytes();
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(409,bytes.length);
            try(var out=exchange.getResponseBody()){out.write(bytes);}
        });
        server.start();
        try {
            var store = new StoreRef("MAIN","A");
            var actor = new ActorContext("MAIN",SubjectKind.ACCOUNT,"USR:buyer","fp",new RawPrincipalIdentity("MERCHANT","USR","buyer"));
            var authority = mock(ShopMallAuthority.class);
            var stores = mock(ShopCommerceStoreAdapter.class);
            when(stores.current(store)).thenReturn(new StoreSnapshot(store,"entity","RETAIL",StoreStatus.ACTIVE,CommerceModel.STORE_V1));
            when(authority.buyer("A","commerce:mall:browse")).thenReturn(new MallHttpContextPort.Buyer(actor,store));
            when(authority.authorize(eq(actor),eq(store),anyString())).thenReturn(new AuthorizationDecision(true,"OWNER",Optional.empty()));
            var writers=mock(MallStoreWriter.class);
            when(writers.resolve(store,Provider.EMBEDDED)).thenReturn(new Owner(Provider.PLATSTORE,2,State.ACTIVE));
            var local=mock(StorefrontFacade.class);
            var controller=new CommerceStorefrontHttpController(local,authority,new ShopMallEnvelope());
            var client=new PlatstoreMallClient(service -> Optional.of("http://127.0.0.1:"+server.getAddress().getPort()),key);
            var router=new MallProviderRouter(new MallRoutingProperties(null,null),writers,authority,stores,client,mock(PurchaseOrderQueryPort.class),mock(EntityPlanMallRoute.class));
            ReflectionTestUtils.invokeMethod(controller,"dispatchWith",router);
            MockMvcBuilders.standaloneSetup(controller).build().perform(get(path))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.msg").value("VERSION_CONFLICT"));
            var signed=result.get().context().orElseThrow();
            assertEquals("A",signed.storeNo());
            assertEquals("entity",signed.merchantNo());
            assertEquals(actor.principalNo(),signed.operator());
            assertTrue(signed.hasAction("MALL_WRITER_EPOCH_2"));
            assertTrue(signed.hasAction("MALL_SESSION:fp"));
            assertTrue(signed.hasPoint("commerce:mall:purchase"));
            verifyNoInteractions(local);
        } finally { server.stop(0); }
    }
}
