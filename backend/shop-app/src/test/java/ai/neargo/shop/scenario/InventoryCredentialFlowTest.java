package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.inventory.integration.InventoryErrors;
import ai.neargo.shop.support.TestLogin;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/** 库存服务不认商城的系统凭证：登录着的店员不能收到 10401，App 会拿它当登录失效把人登出。 */
@SpringBootTest
@ActiveProfiles("test")
class InventoryCredentialFlowTest {
    private static final String BALANCES = "/biz/inventory/balances";
    private static final String APP_KEY = "stale-app-key";
    private static final String APP_SECRET = "stale-app-secret";
    private static final HttpServer INVENTORY = rejecting();

    @Autowired private OtpStore otpStore;
    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;

    private MockMvc mvc;

    @DynamicPropertySource
    static void inventoryService(DynamicPropertyRegistry registry) {
        registry.add("shop.inventory.service.base-url",
                () -> "http://127.0.0.1:" + INVENTORY.getAddress().getPort());
        registry.add("shop.inventory.service.app-key", () -> APP_KEY);
        registry.add("shop.inventory.service.app-secret", () -> APP_SECRET);
        registry.add("spring.datasource.url",
                () -> "jdbc:h2:mem:shopinvcredential;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
    }

    @AfterAll
    static void stop() {
        INVENTORY.stop(0);
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @Test
    @DisplayName("★★★ 登录着的人查库存、库存服务回 401：回服务暂不可用，日志写明是库存服务的凭证，不写凭证内容")
    void rejectedServiceCredentialIsNotALoginProblem() throws Exception {
        String owner = TestLogin.merchantOwner(mvc, json, otpStore, "19600168201");
        assertThat(code(post("/biz/merchant/quick-start").header("Authorization", "Bearer " + owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"storeName\":\"库存凭证失效\"}"))).isZero();
        var logger = (Logger) LoggerFactory.getLogger(InventoryErrors.class);
        var logs = new ListAppender<ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThat(code(get(BALANCES).header("Authorization", "Bearer " + owner)))
                    .isEqualTo(ErrorCode.INTERNAL_ERROR.code());
        } finally {
            logger.detachAppender(logs);
        }
        assertThat(logs.list).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.ERROR);
            assertThat(line.getFormattedMessage()).contains("库存服务", "shop.inventory.service")
                    .doesNotContain(APP_KEY, APP_SECRET);
        });
    }

    @Test
    @DisplayName("★★★ 真的没登录：仍回 10401")
    void missingLoginIsStillUnauthorized() throws Exception {
        assertThat(code(get(BALANCES))).isEqualTo(ErrorCode.UNAUTHORIZED.code());
    }

    private int code(MockHttpServletRequestBuilder request) throws Exception {
        String body = mvc.perform(request).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return json.readTree(body).get("code").asInt();
    }

    /** 与库存服务的入口守卫同样的 401 */
    private static HttpServer rejecting() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            byte[] body = "{\"code\":\"inventory.unauthorized\",\"message\":\"UNAUTHORIZED\",\"data\":{\"args\":[]}}"
                    .getBytes(StandardCharsets.UTF_8);
            server.createContext("/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(401, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
