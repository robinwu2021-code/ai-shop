package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import ai.neargo.shop.beauty.client.RemoteServiceCatalogQueryService;
import ai.neargo.shop.beauty.dto.PublicServiceBriefVO;
import ai.neargo.shop.beauty.port.RemoteServiceCatalogFactsPort;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.spi.BeautyCatalogInternalApi;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.product.ServiceCatalogFactsInternalApi;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceLocator;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Actual transport, credentials and error preservation; this is not a live catalog authority acceptance test. */
class BeautyCatalogTransportTest {
    private HttpServer server;
    private final AtomicInteger status = new AtomicInteger(200);
    private ServiceCatalogQueryService client() throws Exception {
        Class<?> api = assertDoesNotThrow(() -> Class.forName("ai.neargo.shop.beauty.spi.BeautyCatalogInternalApi"));
        Class<?> remote = assertDoesNotThrow(() ->
                Class.forName("ai.neargo.shop.beauty.client.RemoteServiceCatalogQueryService"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/beauty/catalog", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).isEqualTo("catalog-test-key");
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(request).contains("S").doesNotContain("actorNo");
            byte[] body = "{\"storeNo\":\"S\",\"name\":\"store\",\"status\":\"ACTIVE\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        ServiceLocator locator = service -> Optional.of("http://127.0.0.1:" + server.getAddress().getPort());
        var http = new InternalHttp(locator, "catalog-test-key");
        return (ServiceCatalogQueryService) remote.getConstructor(api)
                .newInstance(http.client("BEAUTY", api, Duration.ofSeconds(2)));
    }
    @AfterEach
    void close() { if (server != null) { server.stop(0); } }
    @Test
    void transportsPublicLookupWithoutInventingAnActor() throws Exception {
        assertThat(client().getPublicStore("S").storeNo()).isEqualTo("S");
    }
    /** 美业独立部署时，清单要过两段：宿主问美业、美业问商品域；空的规格与分组原样带回。 */
    @Test
    void listsServicesAcrossBothHops() throws Exception {
        answer(BeautyCatalogInternalApi.PUBLIC_SERVICES_PATH, "{\"store\":{\"storeNo\":\"S\",\"status\":\"ACTIVE\","
                + "\"currency\":\"TWD\",\"timezone\":\"Asia/Taipei\"},\"services\":[{\"skuNo\":\"SKU\",\"goodsNo\":\"G\","
                + "\"title\":\"T\",\"priceMinor\":9900,\"durationMin\":60,"
                + "\"windows\":[{\"daysMask\":\"1111100\",\"startMin\":600,\"endMin\":720}]}]}");
        var listed = new RemoteServiceCatalogQueryService(http().client("BEAUTY", BeautyCatalogInternalApi.class,
                Duration.ofSeconds(2))).listPublicServices("S");
        assertThat(listed.store().timezone()).isEqualTo("Asia/Taipei");
        assertThat(listed.services()).containsExactly(
                new PublicServiceBriefVO("SKU", "G", "T", null, null, 9900, 60, null,
                        List.of(new StoreSalesCatalogPort.Window("1111100", 600, 720))));
        close();

        answer(ServiceCatalogFactsInternalApi.SERVICES_PATH, "{\"store\":{\"entityNo\":\"E\",\"storeNo\":\"S\","
                + "\"status\":\"ACTIVE\"},\"services\":[{\"skuNo\":\"SKU\",\"goodsNo\":\"G\",\"title\":\"T\","
                + "\"spec\":\"60 min\",\"priceMinor\":9900}]}");
        var facts = new RemoteServiceCatalogFactsPort(http().client("PLATFORM", ServiceCatalogFactsInternalApi.class,
                Duration.ofSeconds(2)));
        assertThat(facts.services("S").services()).containsExactly(
                new ServiceCatalogFactsPort.ServiceItem("SKU", "G", "T", "60 min", null, 9900));
        assertThatThrownBy(() -> facts.services("OTHER")).isInstanceOf(IllegalStateException.class);
    }
    private void answer(String path, String json) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }
    private InternalHttp http() {
        return new InternalHttp(service -> Optional.of("http://127.0.0.1:" + server.getAddress().getPort()),
                "catalog-test-key");
    }
    @Test
    void preservesNotFoundInsteadOfReturningAnEmptyPublicStore() throws Exception {
        var client = client();
        status.set(404);
        assertThatThrownBy(() -> client.getPublicStore("S")).isInstanceOf(BizException.class);
    }
}
