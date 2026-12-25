package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.config.FoodPrintWebAutoConfiguration;
import ai.neargo.shop.food.event.FoodPrintConsumer;
import ai.neargo.shop.food.foodclient.RemoteFoodPrintService;
import ai.neargo.shop.food.port.RemoteFoodPrintSourceFactsPort;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.food.spi.FoodPrepayTableMoved;
import ai.neargo.shop.food.spi.FoodPrintFactsInternalApi;
import ai.neargo.shop.print.api.FrozenJson;
import ai.neargo.shop.print.api.GuardDecision;
import ai.neargo.shop.print.api.PrintExecutionGuard;
import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactCursor;
import ai.neargo.shop.print.api.PrintFactPage;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.Printability;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import ai.neargo.shop.svc.ConfigServiceLocator;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import java.math.BigDecimal;

/** 餐饮独立部署的打印（TDD-餐饮点餐事件与旁路 P2b·K2）：网关侧消费者、远程冻结、远程打印来源端口与装配条件。 */
class FoodPrintStandaloneTest {
    private static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();
    private static final PrintFactRef REF =
            new PrintFactRef("MAIN", "E", "A", "KITCHEN_RELEASE", "FPRT1", "1", "KITCHEN", PrintHashes.sha256("{}"));

    @Test
    void consumerRetriesUntilTheTicketExistsAndOnlyPrintsSettledCheckouts() {
        var prints = mock(FoodPrintService.class);
        var kitchen = mock(KitchenTaskService.class);
        var consumer = new FoodPrintConsumer(prints, () -> kitchen, JSON);
        var accepted = envelope("DINING_ORDER_ACCEPTED", new DiningOrderAccepted("B1", "E", "A", "C1", null, null,
                null, "DINE_IN", Instant.parse("2026-12-21T04:30:00Z")));
        when(prints.freezeKitchen("E", "A", "B1")).thenReturn(false);
        assertThatThrownBy(() -> consumer.handle(accepted)).isInstanceOf(RetryableOutboxException.class);
        when(prints.freezeKitchen("E", "A", "B1"))
                .thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR, ServiceName.FOOD, 503, "down"));
        assertThatThrownBy(() -> consumer.handle(accepted)).isInstanceOf(RetryableOutboxException.class);

        // 出品那边还没建好：先把出品单建完，这一次就冻结，不等重投
        reset(prints, kitchen);
        when(prints.freezeKitchen("E", "A", "B1")).thenReturn(false, true);
        consumer.handle(accepted);
        verify(kitchen).accepted("E", "A", "B1", "EV1");
        // 出品单已经在了，不再碰出品
        when(prints.freezeKitchen("E", "A", "B1")).thenReturn(true);
        consumer.handle(accepted);
        verifyNoMoreInteractions(kitchen);
        // 出品那边正忙（锁冲突），下次再来
        reset(prints, kitchen);
        when(kitchen.accepted("E", "A", "B1", "EV1")).thenThrow(BizException.of(ErrorCode.CONFLICT));
        assertThatThrownBy(() -> consumer.handle(accepted)).isInstanceOf(RetryableOutboxException.class);
        assertThatThrownBy(() -> new FoodPrintConsumer(prints, () -> null, JSON).handle(accepted))
                .isInstanceOf(RetryableOutboxException.class);

        consumer.handle(envelope(DiningSettlementChanged.TYPE,
                new DiningSettlementChanged("E", "A", "C1", "FS1", "SO1", "STARTED")));
        verify(prints, never()).freezeCheckout("E", "A", "FS1");
        consumer.handle(envelope(DiningSettlementChanged.TYPE,
                new DiningSettlementChanged("E", "A", "C1", "FS1", "SO1", "SETTLED")));
        verify(prints).freezeCheckout("E", "A", "FS1");
    }

    /** P2b：后厨退菜、催菜进退菜单、催菜单，别的后厨动作不打；换台进换台单，别的预点单变化不打。 */
    @Test
    void consumerFreezesVoidUrgeAndTransfer() {
        var prints = mock(FoodPrintService.class);
        var kitchen = mock(KitchenTaskService.class);
        var consumer = new FoodPrintConsumer(prints, () -> kitchen, JSON);
        assertThat(consumer.supports("DINING_SERVICE_EVENT")).isTrue();
        assertThat(consumer.supports("FOOD_CHECK_CHANGED")).isTrue();
        var at = Instant.parse("2026-12-21T05:00:00Z");
        for (String action : List.of("VOID", "URGE", "HOLD", "FIRE", "REMAKE", "LOSS", "START"))
            consumer.handle(envelope("DINING_SERVICE_EVENT", new DiningServiceEvent("KE-" + action, "E", "A", "B1",
                    "K1", "TK1", "FL1", null, "ST1", "MAKE", 1, action, BigDecimal.ONE, "R", "U1", at)));
        verify(prints).freezeTaskEvent("E", "A", "KE-VOID", "TK1", "VOID", BigDecimal.ONE, "R");
        for (String action : List.of("URGE", "HOLD", "FIRE", "REMAKE", "LOSS"))
            verify(prints).freezeTaskEvent("E", "A", "KE-" + action, "TK1", action, BigDecimal.ONE, "R");
        // 叫起带着菜单的走叫起单；同一次叫起里其余几条是空的，不再出票
        var fired = List.of(new DiningServiceEvent.Fired("TK1", BigDecimal.ONE),
                new DiningServiceEvent.Fired("TK2", BigDecimal.TWO));
        consumer.handle(envelope("DINING_SERVICE_EVENT", new DiningServiceEvent("KF1", "E", "A", "B1", "K1", "TK1",
                "FL1", null, "ST1", "MAKE", 1, "FIRE", BigDecimal.ONE, null, "U1", at, fired)));
        consumer.handle(envelope("DINING_SERVICE_EVENT", new DiningServiceEvent("KF2", "E", "A", "B1", "K1", "TK2",
                "FL2", null, "ST1", "MAKE", 1, "FIRE", BigDecimal.TWO, null, "U1", at, List.of())));
        verify(prints).freezeFire("E", "A", "KF1", fired);
        verify(prints, never()).freezeFire(any(), any(), eq("KF2"), any());
        verify(prints, never()).freezeTaskEvent(any(), any(), eq("KF2"), any(), any(), any(), any());
        verify(prints, never()).freezeTaskEvent(eq("E"), eq("A"), eq("KE-START"), any(), any(), any(), any());
        var before = new CheckVO("C1", "A", null, "OPEN", "POSTPAY", 2, List.of("T1"), 3);
        var after = new CheckVO("C1", "A", null, "OPEN", "POSTPAY", 2, List.of("T2"), 4);
        consumer.handle(envelope("FOOD_CHECK_CHANGED", new CheckChanged("E", "A", "C1", "TRANSFER", 4, "OP1",
                before, after, null, List.of(), List.of())));
        consumer.handle(envelope("FOOD_CHECK_CHANGED", new CheckChanged("E", "A", "C1", "SET_GUESTS", 5, "OP2",
                after, after, null, List.of(), List.of())));
        verify(prints).freezeTransfer("E", "A", "C1", "OP1", List.of("T1"), List.of("T2"));
        verify(prints, never()).freezeTransfer(eq("E"), eq("A"), eq("C1"), eq("OP2"), any(), any());
        consumer.handle(envelope("FOOD_CHECK_CHANGED", new CheckChanged("E", "A", "C1", "COMBINE_TABLES", 6, "OP3",
                before, after, null, List.of(), List.of())));
        verify(prints).freezeCombine("E", "A", "C1", "OP3", List.of("T1"), List.of("T2"));
        // 一次搬菜两张帐单各发一条，只有搬去的那张带菜，只出一次票
        var moved = new CheckChanged.Moved(List.of("T1"), List.of("T2"),
                List.of(new CheckChanged.Dish("B1", "FL1", BigDecimal.ONE), new CheckChanged.Dish("B2", null, null)));
        consumer.handle(envelope("FOOD_CHECK_CHANGED", new CheckChanged("E", "A", "C1", "CHECK_MERGE", 6, "OP4",
                null, after, null, List.of(), List.of())));
        consumer.handle(envelope("FOOD_CHECK_CHANGED", new CheckChanged("E", "A", "C2", "CHECK_MERGE", 7, "OP4",
                null, after, null, List.of(), List.of(), moved)));
        verify(prints).freezeMoved("E", "A", "CHECK_MERGE", "OP4", moved);
        verify(prints, times(1)).freezeMoved(any(), any(), any(), any(), any());
        assertThat(consumer.supports(FoodPrepayTableMoved.TYPE)).isTrue();
        consumer.handle(envelope(FoodPrepayTableMoved.TYPE,
                new FoodPrepayTableMoved("E", "A", "MV1", List.of("B1", "B2"), "T1", "T2")));
        verify(prints).freezeBatchTransfer("E", "A", List.of("B1", "B2"), "MV1", List.of("T1"), List.of("T2"));
    }

    @Test
    void remoteServiceMapsRefusalsAndKeepsTransportFailuresRetryable() {
        var api = mock(FoodPrintFactsInternalApi.class);
        var remote = new RemoteFoodPrintService(api);
        when(api.kitchen(new FoodPrintFactsInternalApi.Batch("E", "A", "B1")))
                .thenReturn(new FoodPrintFactsInternalApi.Frozen(false));
        assertThat(remote.freezeKitchen("E", "A", "B1")).isFalse();
        when(api.preBill(new FoodPrintFactsInternalApi.Check("E", "A", "C1")))
                .thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR, ServiceName.FOOD, 409, "x"));
        assertThatThrownBy(() -> remote.preBill("E", "A", "C1"))
                .isInstanceOf(BizException.class);
        when(api.checkout(new FoodPrintFactsInternalApi.Settlement("E", "A", "FS1")))
                .thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR, ServiceName.FOOD, 503, "x"));
        assertThatThrownBy(() -> remote.freezeCheckout("E", "A", "FS1")).isInstanceOf(ServiceCallException.class);
    }

    /** 真走 HTTP：打印中心的记录（含冻结文档、时刻、枚举）往返不变，失败键原样还原。 */
    @Test
    void remoteSourcePortRoundTripsPrintRecordsOverHttp() throws Exception {
        var fact = new PrintFact(REF, null, null, "KITCHEN_RELEASED", "B1", Instant.parse("2026-12-21T04:30:00Z"), 1,
                new FrozenJson("{}", PrintHashes.sha256("{}")), Printability.READY, null, List.of());
        var scope = new PrintScope("MAIN", "E", "A");
        var cursor = new PrintFactCursor(scope, "KITCHEN_RELEASE", Instant.parse("2026-12-21T00:00:00Z"),
                Instant.parse("2026-12-22T00:00:00Z"), null, null);
        var next = new PrintFactCursor(scope, "KITCHEN_RELEASE", cursor.from(), cursor.to(),
                Instant.parse("2026-12-21T04:30:00Z"), "FPRT1");
        Map<String, Object> answers = new ConcurrentHashMap<>();
        answers.put("/snapshot", new FoodPrintFactsInternalApi.FactResult(fact, null));
        answers.put("/scan", new FoodPrintFactsInternalApi.PageResult(new PrintFactPage(List.of(REF), next, false),
                null));
        answers.put("/guard", new FoodPrintFactsInternalApi.GuardResult(
                new PrintExecutionGuard(true, GuardDecision.ALLOW_HISTORICAL_RECEIPT, "1", false, "R"), null));
        answers.put("/resolve", new FoodPrintFactsInternalApi.RefResult(null, "print.factNotFound"));
        Map<String, String> bodies = new ConcurrentHashMap<>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(FoodPrintFactsInternalApi.ROOT, ex -> {
            String op = ex.getRequestURI().getPath().substring(FoodPrintFactsInternalApi.ROOT.length());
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
                        var api = c.getBean(InternalHttp.class)
                                .client(ServiceName.FOOD, FoodPrintFactsInternalApi.class, Duration.ofSeconds(5));
                        var port = new RemoteFoodPrintSourceFactsPort(api);
                        assertThat(port.sourceTypes())
                                .containsExactlyInAnyOrder("KITCHEN_RELEASE", "KITCHEN_ADDITION", "FOOD_SETTLEMENT",
                                        "FOOD_BILL", "KITCHEN_VOID", "KITCHEN_URGE", "KITCHEN_HOLD", "KITCHEN_FIRE",
                                        "FOOD_TABLE_TRANSFER", "FOOD_TABLE_COMBINE", "FOOD_CHECK_MERGE",
                                        "FOOD_DISH_MOVE", "FOOD_BATCH_MOVE", "KITCHEN_REMAKE", "KITCHEN_LOSS");
                        assertThat(port.snapshot(REF)).isEqualTo(fact);
                        assertThat(JSON.readValue(bodies.get("/snapshot"), PrintFactRef.class)).isEqualTo(REF);
                        assertThat(port.scan(cursor, 50)).isEqualTo(new PrintFactPage(List.of(REF), next, false));
                        assertThat(JSON.readValue(bodies.get("/scan"), FoodPrintFactsInternalApi.Scan.class))
                                .isEqualTo(new FoodPrintFactsInternalApi.Scan(cursor, 50));
                        assertThat(port.executionGuard(REF).decision())
                                .isEqualTo(GuardDecision.ALLOW_HISTORICAL_RECEIPT);
                        assertThatThrownBy(() -> port.resolveReference(null, scope))
                                .isInstanceOfSatisfying(PrintFailure.class,
                                        f -> assertThat(f.key()).isEqualTo("print.factNotFound"));
                        answers.put("/guard", new FoodPrintFactsInternalApi.GuardResult(null, null));
                        assertThatThrownBy(() -> port.executionGuard(REF))
                                .isInstanceOfSatisfying(PrintFailure.class,
                                        f -> assertThat(f.key()).isEqualTo("print.sourceUnavailable"));
                    });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void wiringFollowsDeploymentAndThePrintSwitch() {
        var runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
                        FoodPrintWebAutoConfiguration.class))
                .withBean(InternalHttp.class, () -> new InternalHttp(name -> Optional.empty(), "wire"))
                .withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api");
        runner.withPropertyValues("shop.food.deployment=standalone").run(c -> {
            assertThat(c).hasNotFailed().doesNotHaveBean(FoodPrintConsumer.class)
                    .doesNotHaveBean(PrintSourceFactsPort.class);
        });
        runner.withPropertyValues("shop.food.deployment=standalone", "shop.print.enabled=true").run(c -> {
            assertThat(c).hasNotFailed().hasSingleBean(FoodPrintConsumer.class);
            assertThat(c.getBean(FoodPrintService.class)).isInstanceOf(RemoteFoodPrintService.class);
            assertThat(c.getBean(PrintSourceFactsPort.class)).isInstanceOf(RemoteFoodPrintSourceFactsPort.class);
        });
        var local = mock(FoodPrintService.class);
        runner.withPropertyValues("shop.print.enabled=true").withBean(FoodPrintService.class, () -> local).run(c -> {
            assertThat(c).hasNotFailed().hasSingleBean(FoodPrintConsumer.class)
                    .doesNotHaveBean(PrintSourceFactsPort.class);
            assertThat(c.getBean(FoodPrintService.class)).isSameAs(local);
        });
    }

    private static OutboxEnvelope envelope(String type, Object payload) {
        return new OutboxEnvelope("EV1", "PLATFORM", "EV1", "FOOD_BATCH", "B1", type, 1, "FOOD:BATCH:B1", 1,
                JSON.writeValueAsString(payload), Instant.now());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ConfigServiceLocator.class)
    @Import(InternalHttp.class)
    static class Wire {}
}
