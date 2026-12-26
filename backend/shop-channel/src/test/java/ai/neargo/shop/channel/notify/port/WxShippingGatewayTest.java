package ai.neargo.shop.channel.notify.port;

import ai.neargo.shop.common.wx.WxAccessTokens;
import ai.neargo.shop.spi.trade.WxShippingPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** Actual local HTTP verifies full split-shipping payload and prevents false mapped-source acknowledgment. */
class WxShippingGatewayTest {
    @Test
    void fullSplitRequestContainsBothCurrentPackages() throws Exception {
        try (Endpoint e = new Endpoint(0)) {
            assertThat(e.gateway.upload(command(List.of(item("A"), item("B")), true)).success()).isTrue();
            JsonNode body = e.body();
            assertThat(body.path("delivery_mode").asInt()).isEqualTo(2);
            assertThat(body.path("is_all_delivered").asBoolean()).isTrue();
            assertThat(body.path("shipping_list").size()).isEqualTo(2);
            assertThat(body.path("shipping_list").get(0).path("tracking_no").asText()).isEqualTo("STO-A12345");
            assertThat(body.path("shipping_list").get(1).path("tracking_no").asText()).isEqualTo("STO-B12345");
            assertThat(body.toString()).doesNotContain("SOURCE-A", "SOURCE-B");
        }
    }

    @Test
    void lineBreakInGoodsTitleStillProducesValidJson() throws Exception {
        try (Endpoint e = new Endpoint(0)) {
            var item = new WxShippingPort.ShippingItem("SUB", "SOURCE", 0L, "STO-A12345", "STO", "礼盒\n\"大\"\t🍜");
            e.gateway.upload(command(List.of(item), true));
            assertThat(e.body().path("shipping_list").get(0).path("item_desc").asText())
                    .isEqualTo("礼盒\n\"大\"\t🍜");
        }
    }

    @Test
    void tokenRequestBodyStaysTheSameForOrdinaryCredentials() throws Exception {
        try (Endpoint e = new Endpoint(0)) {
            e.gateway.upload(command(List.of(item("A")), true));
            assertThat(e.tokenBodies).containsExactly("{\"grant_type\":\"client_credential\","
                    + "\"appid\":\"LOCAL-APP\",\"secret\":\"LOCAL-SECRET\"}");
        }
    }

    @Test
    void tokenRequestBodyIsValidJsonWhateverTheCredentialsContain() throws Exception {
        try (Endpoint e = new Endpoint(0, "APP\"1", "SE\\CRET\"")) {
            e.gateway.upload(command(List.of(item("A")), true));
            JsonNode body = new ObjectMapper().readTree(e.tokenBodies.getFirst());
            assertThat(body.path("appid").asText()).isEqualTo("APP\"1");
            assertThat(body.path("secret").asText()).isEqualTo("SE\\CRET\"");
        }
    }

    @Test
    void partialStoreDispatchDoesNotClaimWholePaymentDelivered() throws Exception {
        try (Endpoint e = new Endpoint(0)) {
            e.gateway.upload(command(List.of(item("A")), false));
            assertThat(e.body().path("delivery_mode").asInt()).isEqualTo(2);
            assertThat(e.body().path("is_all_delivered").asBoolean(true)).isFalse();
        }
    }

    @Test
    void mappedAlreadyFinishedCannotProveCurrentBodyWasUploaded() throws Exception {
        try (Endpoint e = new Endpoint(10060002)) {
            WxShippingPort.Result result = e.gateway.upload(command(List.of(item("A")), true));
            assertThat(result.success()).isFalse();
            assertThat(result.retryable()).isFalse();
            assertThat(result.code()).isEqualTo(10060002);
        }
    }

    @Test
    void oldScalarRequestRetainsItsIsolatedCompatibility() throws Exception {
        try (Endpoint e = new Endpoint(10060002)) {
            assertThat(e.gateway.upload(new WxShippingPort.Command("PAY", 1, "商品", "STO-A12345", "STO", "OPEN"))
                    .success()).isTrue();
            assertThat(e.body().path("delivery_mode").asInt()).isEqualTo(1);
            assertThat(e.body().path("shipping_list").size()).isEqualTo(1);
        }
    }

    @Test
    void moreThanFifteenPackagesFailsVisiblyWithoutTruncationOrNetwork() throws Exception {
        try (Endpoint e = new Endpoint(0)) {
            List<WxShippingPort.ShippingItem> items = IntStream.range(0, 16)
                    .mapToObj(i -> item("" + i)).toList();
            assertThat(e.gateway.upload(command(items, true)).success()).isFalse();
            assertThat(e.bodies).isEmpty();
        }
    }

    /** 微信临时答不上来的几种样子。errcode=-1 是微信自己的「系统繁忙，稍候再试」 */
    private static final List<Reply> TEMPORARY = List.of(
            new Reply(503, "<html>Service Unavailable</html>"), new Reply(500, "{\"errcode\":47001}"),
            new Reply(429, ""), new Reply(200, "<html>网关错误页</html>"), new Reply(200, ""),
            new Reply(200, "{\"errcode\":-1,\"errmsg\":\"system error\"}"),
            new Reply(200, "{\"errcode\":45011,\"errmsg\":\"api minute-quota reach limit\"}"));

    @Test
    void temporaryAnswersAreRetryableOnBothPaths() throws Exception {
        for (Reply reply : TEMPORARY) {
            try (Endpoint e = new Endpoint(reply)) {
                assertThat(e.gateway.upload(command(List.of(item("A")), true)).retryable())
                        .as("上报 %s", reply).isTrue();
                assertThat(e.gateway.notifyConfirmReceive(new WxShippingPort.ConfirmCmd("PAY", 1_791_500_000L))
                        .retryable()).as("确认收货提醒 %s", reply).isTrue();
            }
        }
    }

    @Test
    void parameterErrorsStayFatalOnBothPaths() throws Exception {
        try (Endpoint e = new Endpoint(47001)) {
            var upload = e.gateway.upload(command(List.of(item("A")), true));
            var confirm = e.gateway.notifyConfirmReceive(new WxShippingPort.ConfirmCmd("PAY", 1_791_500_000L));
            assertThat(upload.retryable()).isFalse();
            assertThat(upload.code()).isEqualTo(47001);
            assertThat(confirm.retryable()).isFalse();
            assertThat(confirm.code()).isEqualTo(47001);
        }
    }

    @Test
    void localRejectionIsFatalAndNotConfusedWithWechatBusy() throws Exception {
        try (Endpoint e = new Endpoint(0)) {
            for (var r : List.of(e.gateway.upload(new WxShippingPort.Command("", 1, "商品", "STO-A1", "STO", "OPEN")),
                    e.gateway.notifyConfirmReceive(new WxShippingPort.ConfirmCmd("PAY", 0)))) {
                assertThat(r.success()).isFalse();
                assertThat(r.retryable()).isFalse();
                assertThat(r.code()).as("-1 是微信的「系统繁忙」，本地校验不能占用").isNotEqualTo(-1);
            }
            assertThat(e.bodies).isEmpty();
        }
    }

    private record Reply(int status, String body) { }

    private static WxShippingPort.ShippingItem item(String suffix) {
        return new WxShippingPort.ShippingItem("SUB-" + suffix, "SOURCE-" + suffix, 0L,
                "STO-" + suffix + "12345", "STO", "门店" + suffix + "商品");
    }
    private static WxShippingPort.Command command(List<WxShippingPort.ShippingItem> items, boolean all) {
        return new WxShippingPort.Command("PAY", 1, "商品", items.getFirst().trackingNo(), "STO", "OPEN",
                items, 2, all, true);
    }
    private static final class Endpoint implements AutoCloseable {
        final HttpServer server;
        final WxShippingGateway gateway;
        final List<String> bodies = new CopyOnWriteArrayList<>();
        final List<String> tokenBodies = new CopyOnWriteArrayList<>();
        Endpoint(int code) throws Exception { this(code, "LOCAL-APP", "LOCAL-SECRET"); }
        Endpoint(int code, String appid, String secret) throws Exception {
            this(new Reply(200, "{\"errcode\":" + code + ",\"errmsg\":\"local response\"}"), appid, secret);
        }
        Endpoint(Reply reply) throws Exception { this(reply, "LOCAL-APP", "LOCAL-SECRET"); }
        Endpoint(Reply reply, String appid, String secret) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/cgi-bin/stable_token", exchange -> {
                tokenBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] response = "{\"access_token\":\"LOCAL-TOKEN\",\"expires_in\":7200}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                try (var output = exchange.getResponseBody()) { output.write(response); }
            });
            for (String path : List.of("/wxa/sec/order/upload_shipping_info", "/wxa/sec/order/notify_confirm_receive")) {
                server.createContext(path, exchange -> {
                    bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    byte[] response = reply.body().getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(reply.status(), response.length == 0 ? -1 : response.length);
                    try (var output = exchange.getResponseBody()) { output.write(response); }
                });
            }
            server.start();
            gateway = new WxShippingGateway("http://127.0.0.1:" + server.getAddress().getPort(),
                    appid, secret, "LOCAL-MCH", new WxAccessTokens());
        }
        JsonNode body() throws Exception { return new ObjectMapper().readTree(bodies.getFirst()); }
        @Override public void close() { server.stop(0); }
    }
}
