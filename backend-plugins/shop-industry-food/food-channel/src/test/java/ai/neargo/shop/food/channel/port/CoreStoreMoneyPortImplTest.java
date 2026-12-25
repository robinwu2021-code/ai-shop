package ai.neargo.shop.food.channel.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.channel.config.FoodPricingClientConfiguration;
import ai.neargo.shop.spi.trade.StoreMoneyInternalApi;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.svc.InternalHttp;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 独立部署问核心：时刻、排除的行业原样带过去；查不了要抛出来，不能变成 0 */
class CoreStoreMoneyPortImplTest {
    @Test
    void asksTheCoreAndNeverTurnsAFailureIntoZero() throws Exception {
        var status = new AtomicInteger(200);
        var body = new AtomicReference<>("{\"orderCount\":2,\"collectedMinor\":6000,\"refundedMinor\":500}");
        var asked = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(StoreMoneyInternalApi.SUMMARY, exchange -> {
            asked.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            assertThat(exchange.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).isEqualTo("wire");
            byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var http = new InternalHttp(
                    name -> Optional.of("http://127.0.0.1:" + server.getAddress().getPort()), "wire");
            new ApplicationContextRunner().withUserConfiguration(FoodPricingClientConfiguration.class)
                    .withBean(InternalHttp.class, () -> http).run(context -> {
                        var port = context.getBean(StoreMoneyPort.class);
                        var query = new StoreMoneyPort.Query("E", "S", "TWD", Instant.parse("2026-12-24T20:00:00Z"),
                                Instant.parse("2026-12-25T20:00:00Z"), Set.of("FOOD"));
                        assertThat(port.summary(query)).isEqualTo(new StoreMoneyPort.Money(2, 6000, 500));
                        assertThat(asked.get()).contains("2026-12-24T20:00:00Z", "2026-12-25T20:00:00Z", "[\"FOOD\"]");
                        status.set(404);
                        assertThatThrownBy(() -> port.summary(query)).isInstanceOfSatisfying(BizException.class,
                                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
                        status.set(500);
                        assertThatThrownBy(() -> port.summary(query)).isInstanceOf(RuntimeException.class);
                    });
        } finally {
            server.stop(0);
        }
    }
}
