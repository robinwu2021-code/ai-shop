package ai.neargo.shop.channel.ai.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.product.GoodsVisionPort;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

/** 有的网关出错时会把请求原样发回来，所以失败日志只留状态码、长度与追踪号。 */
@DisplayName("商品识别失败日志不带对方响应")
class GoodsVisionLogPrivacyTest {

    private static final String ECHO = "ECHOED-REQUEST";

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(GoodsVisionGateway.class);
    private HttpServer server;
    private volatile int status;
    private volatile String body;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("X-Trace-Id", "TRACE-1");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stop() {
        logger.detachAppender(logs);
        server.stop(0);
    }

    private List<String> logsOfEveryEntry() {
        var gateway = new GoodsVisionGateway("http://127.0.0.1:" + server.getAddress().getPort(), "m", "", 5, true,
                new MockEnvironment());
        logs.list.clear();
        gateway.recognize("https://img.example/a.png", Map.of());
        gateway.extractText("文字");
        gateway.mapZip("标题", "", List.of(new GoodsVisionPort.ZipFile("主图/1.jpg", 1, 1)), "");
        gateway.describe("https://img.example/a.png", "标题", "", "", List.of());
        gateway.suggestParams("https://img.example/a.png", "标题", "", "", Map.of("颜色", List.of("红")));
        gateway.extractScope("只送本市");
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    @DisplayName("★★★ HTTP 失败：六个入口都只写状态码、长度、追踪号")
    void httpFailuresLogOnlySafeFacts() {
        status = 400;
        body = ECHO;
        assertThat(logsOfEveryEntry()).hasSize(6).noneMatch(l -> l.contains(ECHO))
                .allMatch(l -> l.contains("400") && l.contains(String.valueOf(ECHO.length())) && l.contains("TRACE-1"));
    }

    @Test
    @DisplayName("★★★ 响应不是 JSON、模型内容解析不了：同样不写原文")
    void unparsableContentIsNotLogged() {
        status = 200;
        for (String reply : List.of(ECHO,
                "{\"choices\":[{\"message\":{\"content\":\"" + ECHO + "\"}}]}",
                "{\"choices\":[{\"message\":{\"content\":\"{" + ECHO + "}\"}}]}")) {
            body = reply;
            assertThat(logsOfEveryEntry()).as(reply).isNotEmpty().noneMatch(l -> l.contains(ECHO));
        }
    }
}
