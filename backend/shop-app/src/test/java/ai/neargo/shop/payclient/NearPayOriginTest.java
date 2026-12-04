package ai.neargo.shop.payclient;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.shop.pay.client.BizOnboardingForwarder;
import ai.neargo.shop.pay.client.NearPayOrigin;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * D5（TDD-主应用对接near-pay-v2 §2.3）：两个转发器带的是用户令牌。地址改为跟 {@code PAY} 走，
 * 内网明文 http 只在显式打开 {@code shop.pay.forwarders.allow-private-http} 时放行。
 */
class NearPayOriginTest {

    @Test
    void privateHttpNeedsTheSwitchAndPublicHttpNeverPasses() {
        assertEquals("https://pay.example.com", NearPayOrigin.check("https://pay.example.com/", false));
        assertEquals("http://127.0.0.1:18083", NearPayOrigin.check("http://127.0.0.1:18083", false));
        for (String inner : List.of("http://192.168.3.166:18083", "http://10.0.0.8", "http://172.20.1.2:80")) {
            assertThrows(IllegalArgumentException.class, () -> NearPayOrigin.check(inner, false), inner);
            assertEquals(inner, NearPayOrigin.check(inner, true));
        }
        // 域名不解析、公网地址与非私网段一律不放行明文
        for (String outer : List.of("http://pay.example.com", "http://8.8.8.8", "http://172.32.0.1", "http://192.169.0.1"))
            assertThrows(IllegalArgumentException.class, () -> NearPayOrigin.check(outer, true), outer);
        for (String bad : List.of("https://u@pay.example.com", "https://pay.example.com/x", "https://pay.example.com?q=1", "ftp://127.0.0.1"))
            assertThrows(IllegalArgumentException.class, () -> NearPayOrigin.check(bad, true), bad);
    }

    @Test
    void originIsResolvedOnEveryCallAndMissingAddressFailsTheCallNotTheStartup() throws Exception {
        var seen = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            seen.set(ex.getRequestURI().getPath());
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        server.start();
        try {
            var address = new AtomicReference<Optional<String>>(Optional.empty());
            var forwarder = new BizOnboardingForwarder(NearPayOrigin.resolving(address::get, false));
            assertThrows(java.io.IOException.class,
                    () -> forwarder.forward("GET", "/biz/pay/v2/memberships", Map.of(), new byte[0]));
            address.set(Optional.of("http://127.0.0.1:" + server.getAddress().getPort()));
            assertEquals(204, forwarder.forward("GET", "/biz/pay/v2/memberships", Map.of(), new byte[0]).status());
            assertEquals("/biz/pay/v2/memberships", seen.get());

            var claims = new PayChannelAccountClaimForwarder(NearPayOrigin.resolving(address::get, false));
            assertEquals(204, claims.forward("GET", PayChannelAccountClaimForwarder.BASE, Map.of(), new byte[0]).status());
            address.set(Optional.of("http://192.168.3.166:18083"));
            assertThrows(java.io.IOException.class,
                    () -> claims.forward("GET", PayChannelAccountClaimForwarder.BASE, Map.of(), new byte[0]));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void fixedOriginStillFailsFastAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new BizOnboardingForwarder(URI.create("http://192.168.3.166:18083")));
        assertThrows(IllegalArgumentException.class, () -> new PayChannelAccountClaimForwarder(URI.create("http://192.168.3.166:18083")));
    }
}
