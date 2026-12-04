package ai.neargo.shop.commercebridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import ai.neargo.commerce.api.access.AccessDenied;
import ai.neargo.commerce.api.access.AccessStatus;
import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.starter.http.MallHttpContextPort.Buyer;
import ai.neargo.svc.context.SignedContext;
import ai.neargo.svc.context.SignedContextCodec;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import ai.neargo.shop.common.ApiResponseWrapper;
import ai.neargo.shop.portal.biz.StorePreviewController;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import tools.jackson.databind.json.JsonMapper;
import java.util.concurrent.atomic.AtomicInteger;

class StorePreviewControllerTest {
    @Test void deniedBuyersCannotReachPlatstore() {
        var authority = mock(ShopMallAuthority.class);
        var stores = mock(ShopCommerceStoreAdapter.class);
        var remote = mock(PlatstoreMallClient.class);
        var controller = new StorePreviewController(new StorePreviewReader("S1", authority, stores, remote));
        when(authority.buyer("S1", "commerce:mall:browse")).thenThrow(new AccessDenied(AccessStatus.FORBIDDEN));
        assertThatThrownBy(controller::products).isInstanceOf(AccessDenied.class);
        verifyNoInteractions(stores, remote);
    }

    @Test void signsOnlyBrowseAndPreservesSnapshotWithoutAnActiveCatalogVersion() throws Exception {
        var status = new AtomicInteger(200);
        var json = JsonMapper.builder().build();
        var received = new AtomicReference<SignedContext>();
        String path = "/biz/stores/S1/mall/products";
        var reply = new AtomicReference<>("""
                {"code":0,"msg":"success","data":{"store":{"tenantNo":"MAIN","storeNo":"S1"},"previewMode":"PUBLISHED_SKU_SNAPSHOT",
                 "catalogVersion":null,"canProcure":false,"products":[]}}
                """);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            var headers = exchange.getRequestHeaders();
            String context = headers.getFirst(SignedContextCodec.HEADER_CONTEXT);
            if (SignedContextCodec.signatureMatches(context, "test-key", headers.getFirst(SignedContextCodec.HEADER_SIGNATURE)))
                received.set(SignedContextCodec.decode(context).orElseThrow());
            var bytes = reply.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), bytes.length);
            try(var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            var authority = mock(ShopMallAuthority.class);
            var stores = mock(ShopCommerceStoreAdapter.class);
            var ref = new StoreRef("MAIN", "S1");
            var actor = new ActorContext("MAIN", SubjectKind.ACCOUNT, "U1", "hash", new RawPrincipalIdentity("MERCHANT","USR","U1"));
            when(authority.buyer("S1","commerce:mall:browse")).thenReturn(new Buyer(actor,ref));
            when(stores.current(ref)).thenReturn(new StoreSnapshot(ref,"E1","RETAIL",StoreStatus.ACTIVE,CommerceModel.STORE_V1));
            var remote = new PlatstoreMallClient(name -> Optional.of("http://127.0.0.1:" + server.getAddress().getPort()), "test-key");
            var controller = new StorePreviewController(new StorePreviewReader("S1", authority, stores, remote));
            var mvc = MockMvcBuilders.standaloneSetup(controller)
                    .addPlaceholderValue("shop.commerce.preview.store", "S1")
                    .setControllerAdvice(new ApiResponseWrapper()).build();
            var wire = mvc.perform(get(path)).andReturn().getResponse();
            assertThat(wire.getStatus()).isEqualTo(200);
            assertThat(json.readTree(wire.getContentAsByteArray())).isEqualTo(json.readTree(reply.get()));
            var response = controller.products();
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody().toString()).contains("\"catalogVersion\":null");
            var signed = received.get();
            assertThat(signed.path()).isEqualTo(path);
            assertThat(signed.method()).isEqualTo("GET");
            assertThat(signed.merchantNo()).isEqualTo("E1");
            assertThat(signed.points()).isEqualTo(List.of("commerce:mall:browse"));
            assertThat(signed.actions()).containsExactly("MALL_SESSION:hash","MALL_SUBJECT_KIND:USR","MALL_SUBJECT_NO:U1");
            reply.set(reply.get().replace("S1","S2"));
            assertThat(controller.products().getStatusCode().value()).isEqualTo(503);
            for (int http : List.of(403, 503)) {
                status.set(http);
                reply.set("{\"code\":"+(10000+http)+",\"msg\":\"DENIED_OR_UNAVAILABLE\",\"data\":{\"reason\":\"CHECK\"}}");
                var rejected = mvc.perform(get(path)).andReturn().getResponse();
                assertThat(rejected.getStatus()).isEqualTo(http);
                assertThat(json.readTree(rejected.getContentAsByteArray())).isEqualTo(json.readTree(reply.get()));
            }
            status.set(401);
            reply.set("{\"status\":401,\"error\":\"Unauthorized\"}");
            var unauthorized = mvc.perform(get(path)).andReturn().getResponse();
            assertThat(unauthorized.getStatus()).isEqualTo(401);
            var error = json.readTree(unauthorized.getContentAsByteArray());
            assertThat(error.path("code").asInt()).isEqualTo(10401);
            assertThat(error.path("data").isNull()).isTrue();
        } finally { server.stop(0); }
    }
}
