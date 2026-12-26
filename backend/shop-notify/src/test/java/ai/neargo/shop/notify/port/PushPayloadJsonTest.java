package ai.neargo.shop.notify.port;

import ai.neargo.shop.common.wx.WxAccessTokens;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 推送请求体必须是合法 JSON，且标题、正文、深链原样到达。
 *
 * <p>正文带换行时曾拼出非法 JSON，渠道整条拒收。请求只发到本机。
 */
class PushPayloadJsonTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TITLE = "新订单 \"加急\"";
    private static final String LINK = "/pages/order?no=1&q=\"a\\b\"";

    private final Map<String, String> requests = new ConcurrentHashMap<>();
    private HttpServer server;
    private String host;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.put(exchange.getRequestURI().getPath(),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] reply = ("{\"code\":0,\"errcode\":0,\"token\":\"T\",\"access_token\":\"T\","
                    + "\"expires_in\":7200,\"task_id\":\"1\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
        host = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"第一行\n第二行", "引号\"", "反斜杠\\n", "制表\t符\r", "表情🍜", "中文，普通文本", "\u0001"})
    void getui(String body) {
        new GetuiPushGateway(host, "app", "key", "secret").push("CID", TITLE, body, LINK, "RING");

        JsonNode notification = JSON.readTree(requests.get("/v2/app/push/single/cid"))
                .path("push_message").path("notification");
        assertThat(notification.path("title").asString()).isEqualTo(TITLE);
        assertThat(notification.path("body").asString()).isEqualTo(body);
        // payload 是 JSON 里再嵌一层 JSON：外层解一次，内层还得是合法 JSON
        assertThat(JSON.readTree(notification.path("payload").asString()).path("link").asString()).isEqualTo(LINK);
    }

    @Test
    void getuiNestedLinkKeepsLineBreak() {
        new GetuiPushGateway(host, "app", "key", "secret").push("CID", TITLE, "正文", LINK + "\n\t", "NORMAL");

        String payload = JSON.readTree(requests.get("/v2/app/push/single/cid"))
                .path("push_message").path("notification").path("payload").asString();
        assertThat(JSON.readTree(payload).path("link").asString()).isEqualTo(LINK + "\n\t");
    }

    @ParameterizedTest
    @ValueSource(strings = {"第一行\n第二行", "引号\"", "反斜杠\\n", "制表\t符\r", "表情🍜", "中文，普通文本", "\u0001"})
    void apns(String body) throws Exception {
        var keys = KeyPairGenerator.getInstance("EC");
        keys.initialize(256);
        String pem = Base64.getEncoder().encodeToString(keys.generateKeyPair().getPrivate().getEncoded());
        new ApnsPushGateway(host, "team", "kid", pem, "topic").push("DEVICE", TITLE, body, LINK, "RING");

        JsonNode sent = JSON.readTree(requests.get("/3/device/DEVICE"));
        assertThat(sent.path("aps").path("alert").path("title").asString()).isEqualTo(TITLE);
        assertThat(sent.path("aps").path("alert").path("body").asString()).isEqualTo(body);
        assertThat(sent.path("link").asString()).isEqualTo(LINK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"第一行\n第二行", "引号\"", "反斜杠\\n", "制表\t符\r", "表情🍜", "中文，普通文本", "\u0001"})
    void fcm(String body) {
        JsonNode message = JSON.readTree(FcmPushGateway.requestBody("CID", TITLE, body, LINK, true)).path("message");
        assertThat(message.path("notification").path("title").asString()).isEqualTo(TITLE);
        assertThat(message.path("notification").path("body").asString()).isEqualTo(body);
        assertThat(message.path("data").path("link").asString()).isEqualTo(LINK);
    }

    @Test
    @DisplayName("普通文本的请求体逐字节不变")
    void plainTextBodyUnchanged() {
        assertThat(FcmPushGateway.requestBody("CID", "新订单", "桌号 A1，共 3 件 🍜", "/pages/order?no=1", false))
                .isEqualTo("{\"message\":{\"token\":\"CID\",\"notification\":{\"title\":\"新订单\","
                        + "\"body\":\"桌号 A1，共 3 件 🍜\"},\"data\":{\"link\":\"/pages/order?no=1\"},"
                        + "\"android\":{\"priority\":\"normal\"}}}");
    }

    @Test
    void wechatSubscribeKeepsLineBreak() {
        new WxSubscribeGateway(host, "app", "secret", "arrived", "", "", "formal", false,
                new WxAccessTokens())
                .sendOrderArrived("OPENID", 2, "pages/index", "甲店\n\"二楼\"自提");

        JsonNode data = JSON.readTree(requests.get("/cgi-bin/message/subscribe/send")).path("data");
        assertThat(data.path("thing2").path("value").asString()).isEqualTo("甲店\n\"二楼\"自提");
    }
}
