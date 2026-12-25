package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.config.FoodNoticeWebAutoConfiguration;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallReq;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallVO;
import ai.neargo.shop.food.event.FoodNoticeConsumer;
import ai.neargo.shop.food.foodclient.RemoteFoodNoticeService;
import ai.neargo.shop.food.foodclient.RemoteFoodTableViewService;
import ai.neargo.shop.food.job.FoodNoticeExpiryJob;
import ai.neargo.shop.food.service.FoodNoticeService;
import ai.neargo.shop.food.service.FoodServiceCallService;
import ai.neargo.shop.food.spi.FoodNoticeInternalApi;
import ai.neargo.shop.food.spi.FoodTableViewInternalApi;
import ai.neargo.shop.svc.ConfigServiceLocator;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 餐饮独立部署的门店通知：网关侧收事件、转给餐饮服务，顾客叫人不丢；清理任务与装配条件。 */
class FoodNoticeStandaloneTest {
    private static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();
    private static final OutboxEnvelope CALL = new OutboxEnvelope("EV1", "PLATFORM", "EV1", "FOOD_CALL", "FCAL1",
            "CUSTOMER_CALL", 1, "FOOD:CALL:FCAL1", 1, "{\"entityNo\":\"E\"}", Instant.parse("2026-12-23T04:00:00Z"));

    /** 餐饮服务不通要抛出去让发件箱重试，不能当成送到了；业务拒绝还原成同样的错误码。 */
    @Test
    void outageIsRetriedAndRefusalsKeepTheirCode() {
        var api = mock(FoodNoticeInternalApi.class);
        var remote = new RemoteFoodNoticeService(api);
        var consumer = new FoodNoticeConsumer(remote);
        assertThat(consumer.supports("CUSTOMER_CALL")).isTrue();
        assertThat(consumer.supports("FOOD_CART_CHANGED")).isFalse();
        when(api.ingest(CALL))
                .thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR, ServiceName.FOOD, 503, "down"))
                .thenReturn(new FoodNoticeInternalApi.Count(1));
        assertThatThrownBy(() -> consumer.handle(CALL)).isInstanceOf(ServiceCallException.class);
        assertThat(consumer.handle(CALL)).isNotNull();
        when(api.call(any())).thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR, ServiceName.FOOD, 404, "x"));
        assertThatThrownBy(() -> remote.call(new CartAccess("G1", "secret", null),
                new CallReq("G1", "URGE", "B1", null))).isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    /** 真走 HTTP：事件信封（含发生时刻）与叫人的请求、回执往返不变。 */
    @Test
    void envelopeAndCallRoundTripOverHttp() throws Exception {
        var called = new CallVO("FCAL1", Instant.parse("2026-12-23T04:00:00Z"));
        Map<String, Object> answers = Map.of("/ingest", new FoodNoticeInternalApi.Count(1), "/call", called);
        Map<String, String> bodies = new ConcurrentHashMap<>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(FoodNoticeInternalApi.ROOT, ex -> {
            String op = ex.getRequestURI().getPath().substring(FoodNoticeInternalApi.ROOT.length());
            bodies.put(op, new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var bytes = JSON.writeValueAsString(answers.get(op)).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();
        try {
            new ApplicationContextRunner()
                    .withUserConfiguration(Wire.class)
                    .withPropertyValues("shop.services.internal-token=wire",
                            "shop.services.targets.FOOD=http://127.0.0.1:" + server.getAddress().getPort())
                    .run(c -> {
                        var remote = new RemoteFoodNoticeService(c.getBean(InternalHttp.class)
                                .client(ServiceName.FOOD, FoodNoticeInternalApi.class, Duration.ofSeconds(5)));
                        assertThat(remote.ingest(CALL)).isOne();
                        assertThat(JSON.readValue(bodies.get("/ingest"), OutboxEnvelope.class)).isEqualTo(CALL);
                        var access = new CartAccess("G1", "secret", null);
                        var request = new CallReq("G1", "SERVICE", null, "加水");
                        assertThat(remote.call(access, request)).isEqualTo(called);
                        assertThat(JSON.readValue(bodies.get("/call"), FoodNoticeInternalApi.Call.class))
                                .isEqualTo(new FoodNoticeInternalApi.Call(access, request));
                    });
        } finally {
            server.stop(0);
        }
    }

    /** 先付桌的桌号与在用桌，独立部署也查得到。 */
    @Test
    void prepayTablesAreReadFromTheFoodService() {
        var api = mock(FoodTableViewInternalApi.class);
        var remote = new RemoteFoodTableViewService(api);
        when(api.tableOfBatch(new FoodTableViewInternalApi.Batch("E", "B1")))
                .thenReturn(new FoodTableViewInternalApi.TableOfBatch("T7"));
        when(api.prepayDiningTables(new FoodTableViewInternalApi.Store("E", "A"))).thenReturn(Set.of("T7"));
        assertThat(remote.tableOfBatch("E", "B1")).isEqualTo("T7");
        when(api.fulfillmentOfBatch(new FoodTableViewInternalApi.Batch("E", "B2")))
                .thenReturn(new FoodTableViewInternalApi.FulfillmentOfBatch("PICKUP"));
        assertThat(remote.fulfillmentOfBatch("E", "B2")).isEqualTo("PICKUP");
        assertThat(remote.prepayDiningTables("E", "A")).containsExactly("T7");
    }

    @Test
    void wiringFollowsTheDeploymentAndTheJobReportsWhatItExpired() {
        var runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FoodNoticeWebAutoConfiguration.class))
                .withBean(InternalHttp.class, () -> new InternalHttp(name -> Optional.empty(), "wire"))
                .withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api");
        runner.withPropertyValues("shop.food.deployment=standalone").run(c -> {
            assertThat(c).hasNotFailed().hasSingleBean(FoodNoticeConsumer.class)
                    .doesNotHaveBean(FoodNoticeExpiryJob.class);
            assertThat(c.getBean(FoodNoticeService.class)).isInstanceOf(RemoteFoodNoticeService.class);
            assertThat(c.getBean(FoodServiceCallService.class)).isInstanceOf(RemoteFoodNoticeService.class);
        });
        runner.run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(FoodNoticeConsumer.class));
        var local = mock(FoodNoticeService.class);
        when(local.expire(anyInt())).thenReturn(3).thenThrow(new IllegalStateException("db"));
        runner.withPropertyValues("shop.job.enabled=true").withBean(FoodNoticeService.class, () -> local).run(c -> {
            assertThat(c).hasNotFailed().hasSingleBean(FoodNoticeConsumer.class).hasSingleBean(JobDeclaration.class);
            var job = c.getBean(FoodNoticeExpiryJob.class);
            assertThat(c.getBean(JobDeclaration.class).handlerName()).isEqualTo(job.name());
            var done = job.run(null);
            assertThat(done.status()).isEqualTo(JobStatus.SUCCESS);
            assertThat(done.toString()).contains("expired=3");
            assertThat(job.run(null).status()).isEqualTo(JobStatus.FAILED);
        });
        verify(local, times(2)).expire(1000);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ConfigServiceLocator.class)
    @Import(InternalHttp.class)
    static class Wire {}
}
