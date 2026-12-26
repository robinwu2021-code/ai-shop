package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.biz.BizCheckRegroupController;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.CheckVersion;
import ai.neargo.shop.food.dto.CheckRegroupContracts.MergeReq;
import ai.neargo.shop.food.service.CheckRegroupService;
import ai.neargo.shop.food.spi.CheckRegroupInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;

/** 合并的路径、权限与独立部署转发（TDD-餐饮赠菜合并与按份拆 §3.4）。 */
class CheckRegroupApiTest {
    @Test void regroupingNeedsTheMergePermission() {
        var perms = Arrays.stream(BizCheckRegroupController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PostMapping.class))
                .collect(Collectors.toMap(m -> m.getAnnotation(PostMapping.class).value()[0],
                        m -> m.getAnnotation(PreAuthorize.class).value()));
        assertThat(perms).isEqualTo(Map.of(
                "/biz/x/food/check/merge", "@perm.canBiz('" + BizPerms.POS_DINE_MERGE + "')",
                "/biz/x/food/check/line/split", "@perm.canBiz('" + BizPerms.POS_DINE_MERGE + "')"));
    }

    /** 餐饮侧拒绝的原因要原样到店员手上，不能都变成「数据变了」 */
    @Test void standaloneKeepsTheReasonOfARefusal() throws Exception {
        var refusal = new AtomicReference<String>();
        var sent = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(CheckRegroupInternalApi.MERGE_PATH, ex -> {
            sent.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = ("{\"operationNo\":\"OP\",\"sourceCheckNo\":\"C2\",\"targetCheckNo\":\"C1\","
                    + "\"targetVersion\":3,\"partySize\":5,\"status\":\"SUCCEEDED\"}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            if (refusal.get() != null)
                ex.getResponseHeaders().add(InternalServiceResponses.ERROR_CODE_HEADER, refusal.get());
            ex.sendResponseHeaders(refusal.get() == null ? 200 : 409, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        try {
            var http = new InternalHttp(name -> Optional.of("http://127.0.0.1:" + server.getAddress().getPort()), "wire");
            new WebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class, FoodWebAutoConfiguration.class))
                    .withBean(InternalHttp.class, () -> http)
                    .withPropertyValues("shop.food.enabled=true", "shop.food.deployment=standalone",
                            "spring.profiles.active=api")
                    .run(c -> {
                        var service = c.getBean(CheckRegroupService.class);
                        var req = new MergeReq(new CheckVersion("C2", 1), new CheckVersion("C1", 2), "拼桌");
                        assertThat(service.merge("E", "S", "U1", req, "key").targetVersion()).isEqualTo(3);
                        assertThat(sent.get()).contains("\"actorNo\":\"U1\"", "\"key\":\"key\"", "\"checkNo\":\"C2\"");
                        for (var code : List.of(ErrorCode.FOOD_CHECK_NOT_MERGEABLE, ErrorCode.FOOD_RETURN_PENDING)) {
                            refusal.set(code.name());
                            assertThatThrownBy(() -> service.merge("E", "S", "U1", req, "key"))
                                    .isInstanceOfSatisfying(BizException.class,
                                            e -> assertThat(e.errorCode()).isEqualTo(code));
                        }
                    });
        } finally { server.stop(0); }
    }
}
