package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.api.biz.BizCheckGiftController;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.Item;
import ai.neargo.shop.food.service.CheckGiftService;
import ai.neargo.shop.food.spi.CheckGiftInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import com.sun.net.httpserver.HttpServer;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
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

/** 赠菜的路径、权限与独立部署转发（TDD-餐饮赠菜合并与按份拆 §3.4）。 */
class CheckGiftApiTest {
    @Test void pathsAreFixedAndEachNeedsItsOwnPermission() {
        var perms = Arrays.stream(BizCheckGiftController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PostMapping.class))
                .collect(Collectors.toMap(m -> m.getAnnotation(PostMapping.class).value()[0],
                        m -> m.getAnnotation(PreAuthorize.class).value()));
        assertThat(perms).isEqualTo(Map.of(
                "/biz/x/food/check/gift/create", "@perm.canBiz('" + BizPerms.VERIFY + "')",
                "/biz/x/food/check/gift/revoke", "@perm.canBiz('" + BizPerms.VERIFY + "')",
                "/biz/x/food/gift/list", "@perm.canBiz('" + BizPerms.ORDER_VIEW + "')"));
    }

    /** 查询带姓名：老板没填的显示「店主」由 FoodStaffNames 管；没有批准人的不带，查不到的不带 */
    @Test void recordsCarryStaffNames() {
        var row = new GiftVO("G", "C1", "B1", "L1", "P1", "烧鹅", BigDecimal.ONE, 1000, "HKD", "熟客", "S1", "S2",
                Instant.EPOCH, "REVOKED", "S3", Instant.EPOCH, "点错了", null, null, List.of("T1"), null, null, null, "S2",
                null);
        var named = row.withNames(Map.of("S1", "阿明", "S2", "店主"));
        assertThat(named.operatorName()).isEqualTo("阿明");
        assertThat(named.approverName()).isEqualTo("店主");
        assertThat(named.revokedByName()).isNull();
        assertThat(named.revokeApproverName()).isEqualTo("店主");
        assertThat(named.tableNos()).containsExactly("T1");
    }

    /** 餐饮侧拒绝的原因要原样到店员手上，不能都变成「数据变了」 */
    @Test void standaloneKeepsTheReasonOfARefusal() throws Exception {
        var refusal = new AtomicReference<String>();
        var sent = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(CheckGiftInternalApi.GIFT_PATH, ex -> {
            sent.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "{\"operationNo\":\"OP\",\"checkNo\":\"C1\",\"checkVersion\":3,\"gifts\":[]}"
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
                        var service = c.getBean(CheckGiftService.class);
                        var req = new GiftReq("C1", 2L, List.of(new Item("L1", null, BigDecimal.ONE)), "等太久", "G1");
                        assertThat(service.gift("E", "S", "U1", req, "N1", "key").checkVersion()).isEqualTo(3);
                        assertThat(sent.get()).contains("\"requesterNo\":\"N1\"", "\"grantNo\":\"G1\"");
                        for (var code : List.of(ErrorCode.FOOD_LINE_GIFTED, ErrorCode.FOOD_PORTION_QTY_INVALID,
                                ErrorCode.MANAGER_GRANT_INVALID)) {
                            refusal.set(code.name());
                            assertThatThrownBy(() -> service.gift("E", "S", "U1", req, "N1", "key"))
                                    .isInstanceOfSatisfying(BizException.class,
                                            e -> assertThat(e.errorCode()).isEqualTo(code));
                        }
                    });
        } finally { server.stop(0); }
    }
}
