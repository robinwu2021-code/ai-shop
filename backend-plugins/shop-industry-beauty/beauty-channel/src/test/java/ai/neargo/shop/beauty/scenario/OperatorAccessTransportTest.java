package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.port.RemoteMerchantOperatorAccessPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.user.MerchantOperatorAccessInternalApi;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.svc.InternalHttp;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 独立部署的美业向平台问操作人权限：带机器凭证，失败不能变成「有」或「无」权限。 */
class OperatorAccessTransportTest {
    @Test
    void operatorReadUsesPlatformCredentialsAndNeverTurnsFailureIntoAnAnswer() throws Exception {
        var status = new AtomicInteger(200);
        var count = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(MerchantOperatorAccessInternalApi.ACCESS_PATH, exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).isEqualTo("facts-key");
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(request).contains("entityNo", "E", "storeNo", "S", "operatorNo", "ACTOR", "MERCHANT", "MCH");
            count.incrementAndGet();
            byte[] bytes = "true".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var http = new InternalHttp(service -> Optional.of("http://127.0.0.1:" + server.getAddress().getPort()),
                    "facts-key");
            var access = new RemoteMerchantOperatorAccessPort(
                    http.client("PLATFORM", MerchantOperatorAccessInternalApi.class, Duration.ofSeconds(2)));
            var query = new MerchantOperatorAccessPort.Query("MAIN", "E", "S", "ACTOR", "MERCHANT", "MCH",
                    "biz:order:view");
            assertThat(access.allowed(query)).isTrue();
            for (int error : new int[] {403, 409, 503}) {
                status.set(error);
                assertThatThrownBy(() -> access.allowed(query))
                        .isInstanceOf(error == 503 ? RuntimeException.class : BizException.class);
            }
            assertThat(count.get()).isEqualTo(4);
        } finally { server.stop(0); }
    }
}
