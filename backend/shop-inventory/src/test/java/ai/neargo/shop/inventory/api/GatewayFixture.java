package ai.neargo.shop.inventory.api;

import ai.neargo.inventory.client.CircuitBreaker;
import ai.neargo.inventory.client.InventoryConsole;
import ai.neargo.inventory.client.InventoryConsoleApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.shop.inventory.integration.InventoryGateway;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** 控制器测试用：{@link InventoryGateway} 把回调交给一个走假 HTTP 的真 {@link InventoryConsole}，断言落到服务上的请求 */
public final class GatewayFixture {

    private GatewayFixture() {
    }

    public static InventoryReservationClient client(InventoryConsoleApi api) {
        return InventoryReservationClient.of(null, null, api, new CircuitBreaker(5, Duration.ofSeconds(10), Clock.systemUTC()));
    }

    /** 当前商家 E100、门店 S-01 */
    @SuppressWarnings("unchecked")
    public static InventoryGateway gateway(InventoryConsoleApi api) {
        InventoryReservationClient client = client(api);
        InventoryConsole console = client.console("E100", "U1");
        InventoryGateway gateway = Mockito.mock(InventoryGateway.class);
        when(gateway.store()).thenReturn("S-01");
        when(gateway.console(any())).thenAnswer(inv -> ((Function<InventoryConsole, Object>) inv.getArgument(0)).apply(console));
        Mockito.doAnswer(inv -> {
            ((Consumer<InventoryConsole>) inv.getArgument(0)).accept(console);
            return null;
        }).when(gateway).consoleRun(any());
        when(gateway.consoleFor(anyString(), anyString(), any())).thenAnswer(inv -> ((Function<InventoryConsole, Object>)
                inv.getArgument(2)).apply(client.console(inv.getArgument(0), inv.getArgument(1))));
        return gateway;
    }

    /** 只记录不回数的假 HTTP；{@code reply} 按路径给响应体 */
    public static InventoryConsoleApi recording(java.util.List<String> sent, Function<String, String> reply) {
        return new InventoryConsoleApi() {
            public String get(java.net.URI uri, String owner, String actor) {
                sent.add("GET " + path(uri) + " as " + owner);
                return reply.apply(uri.getRawPath());
            }

            public String post(java.net.URI uri, String owner, String key, String actor, Object body) {
                sent.add("POST " + path(uri) + " as " + owner + " by " + actor);
                return reply.apply(uri.getRawPath());
            }

            public String put(java.net.URI uri, String owner, String key, String actor, Object body) {
                sent.add("PUT " + uri.getRawPath());
                return "";
            }

            public String delete(java.net.URI uri, String owner, String key, String actor) {
                sent.add("DELETE " + uri.getRawPath());
                return "";
            }
        };
    }

    private static String path(java.net.URI uri) {
        return uri.getRawQuery() == null ? uri.getRawPath() : uri.getRawPath() + "?" + uri.getRawQuery();
    }
}
