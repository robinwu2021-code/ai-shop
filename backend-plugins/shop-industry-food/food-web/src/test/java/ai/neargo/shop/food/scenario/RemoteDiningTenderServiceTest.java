package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.biz.BizSettlementController;
import ai.neargo.shop.food.api.biz.BizTenderController;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.food.spi.DiningTenderInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

class RemoteDiningTenderServiceTest {
    @Test void bizEndpointsUseOrderViewAndCheckoutCreatesOrder() throws Exception {
        var view = BizTenderController.class.getMethod("tender", String.class, jakarta.servlet.http.HttpServletRequest.class);
        assertThat(view.getAnnotation(GetMapping.class).value()).containsExactly("/biz/x/food/checks/{checkNo}/tender");
        assertThat(view.getAnnotation(PreAuthorize.class).value()).contains(BizPerms.ORDER_VIEW);
        // 订单改造 V2：整桌当面收款已删，结帐建门店订单（编号在请求体），收款走通用门店订单收款
        assertThat(BizTenderController.class.getDeclaredMethods()).extracting(java.lang.reflect.Method::getName)
                .doesNotContain("collect");
        var checkout = BizSettlementController.class.getMethod("checkout", BizSettlementController.CheckoutBody.class,
                String.class, jakarta.servlet.http.HttpServletRequest.class);
        assertThat(checkout.getAnnotation(PostMapping.class).value()).containsExactly("/biz/x/food/checks/checkout");
        assertThat(checkout.getAnnotation(PreAuthorize.class).value()).contains(BizPerms.ORDER_CREATE);
    }

    @Test void standaloneCallsReachInternalPathsAndMapConflicts() throws Exception {
        var calls = new ArrayList<String>(); var conflict = new AtomicBoolean();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        for (String path : List.of(DiningTenderInternalApi.VIEW_PATH))
            server.createContext(path, ex -> {
                calls.add(path + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                assertThat(ex.getRequestHeaders().getFirst(InternalHttp.TOKEN_HEADER)).isEqualTo("wire");
                String response = "{\"checkNo\":\"C1\",\"currency\":\"CNY\",\"dueMinor\":5800,\"paidMinor\":0,\"allPaid\":false,"
                        + "\"orders\":[{\"batchNo\":\"B2\",\"orderNo\":\"O2\",\"subOrderNo\":\"S2\",\"status\":\"WAIT_PAY\",\"currency\":\"CNY\",\"dueMinor\":5800}]}";
                byte[] body = response.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(conflict.get() ? 409 : 200, body.length); ex.getResponseBody().write(body); ex.close();
            });
        server.start();
        try {
            var http = new InternalHttp(name -> Optional.of("http://127.0.0.1:" + server.getAddress().getPort()), "wire");
            new WebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class, FoodWebAutoConfiguration.class))
                    .withBean(InternalHttp.class, () -> http)
                    .withPropertyValues("shop.food.enabled=true", "shop.food.deployment=standalone", "spring.profiles.active=api")
                    .run(c -> {
                        var s = c.getBean(DiningTenderService.class);
                        var tender = s.staffTender("E", "A", "staff", "C1");
                        assertThat(tender.dueMinor()).isEqualTo(5800);
                        assertThat(tender.orders()).extracting(o -> o.orderNo()).containsExactly("O2");
                        conflict.set(true);
                        assertThatThrownBy(() -> s.staffTender("E", "A", "staff", "C1"))
                                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
                    });
            assertThat(calls).hasSize(2);
            assertThat(calls.get(0)).contains("\"actor\":\"staff\"", "\"checkNo\":\"C1\"");
        } finally { server.stop(0); }
    }
}
