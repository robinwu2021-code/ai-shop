package ai.neargo.shop.food.server.api;

import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.spi.FoodPrintFactsInternalApi;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.function.Supplier;

/**
 * 餐饮打印的内部接口（TDD-餐饮点餐事件与旁路 P2b·K2）：独立部署时网关侧的打印消费者、预结单端点与打印中心调过来。
 * 打印来源端口的失败键（{@code PrintFailure}）放进结果里带回去，不靠状态码。
 */
@RestController
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class InternalFoodPrintController {
    private final FoodPrintService prints;
    private final PrintSourceFactsPort facts;
    private final String token;

    public InternalFoodPrintController(FoodPrintService prints, PrintSourceFactsPort facts,
            @Value("${shop.services.internal-token:}") String token) {
        this.prints = prints;
        this.facts = facts;
        this.token = token;
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/kitchen")
    public ResponseEntity<?> kitchen(@RequestBody FoodPrintFactsInternalApi.Batch c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> new FoodPrintFactsInternalApi.Frozen(
                prints.freezeKitchen(c.entityNo(), c.storeNo(), c.batchNo())));
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/checkout")
    public ResponseEntity<?> checkout(@RequestBody FoodPrintFactsInternalApi.Settlement c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            prints.freezeCheckout(c.entityNo(), c.storeNo(), c.settlementNo());
            return new FoodPrintFactsInternalApi.Frozen(true);
        });
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/task-event")
    public ResponseEntity<?> taskEvent(@RequestBody FoodPrintFactsInternalApi.TaskEvent c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            prints.freezeTaskEvent(c.entityNo(), c.storeNo(), c.eventNo(), c.taskNo(), c.action(), c.qty(),
                    c.reason());
            return new FoodPrintFactsInternalApi.Frozen(true);
        });
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/fire")
    public ResponseEntity<?> fire(@RequestBody FoodPrintFactsInternalApi.Fire c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            prints.freezeFire(c.entityNo(), c.storeNo(), c.eventNo(), c.fired());
            return new FoodPrintFactsInternalApi.Frozen(true);
        });
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/transfer")
    public ResponseEntity<?> transfer(@RequestBody FoodPrintFactsInternalApi.Transfer c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            prints.freezeTransfer(c.entityNo(), c.storeNo(), c.checkNo(), c.transferNo(), c.fromTableNos(),
                    c.toTableNos());
            return new FoodPrintFactsInternalApi.Frozen(true);
        });
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/combine")
    public ResponseEntity<?> combine(@RequestBody FoodPrintFactsInternalApi.Transfer c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            prints.freezeCombine(c.entityNo(), c.storeNo(), c.checkNo(), c.transferNo(), c.fromTableNos(),
                    c.toTableNos());
            return new FoodPrintFactsInternalApi.Frozen(true);
        });
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/moved")
    public ResponseEntity<?> moved(@RequestBody FoodPrintFactsInternalApi.Moved c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            prints.freezeMoved(c.entityNo(), c.storeNo(), c.action(), c.operationNo(), c.moved());
            return new FoodPrintFactsInternalApi.Frozen(true);
        });
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/transfer-batches")
    public ResponseEntity<?> transferBatches(@RequestBody FoodPrintFactsInternalApi.BatchTransfer c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            prints.freezeBatchTransfer(c.entityNo(), c.storeNo(), c.batchNos(), c.transferNo(), c.fromTableNos(),
                    c.toTableNos());
            return new FoodPrintFactsInternalApi.Frozen(true);
        });
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/pre-bill")
    public ResponseEntity<?> preBill(@RequestBody FoodPrintFactsInternalApi.Check c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> prints.preBill(c.entityNo(), c.storeNo(), c.checkNo()));
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/resolve")
    public ResponseEntity<?> resolve(@RequestBody FoodPrintFactsInternalApi.Resolve c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> guarded(
                () -> facts.resolveReference(c.reference(), c.scope()),
                FoodPrintFactsInternalApi.RefResult::new));
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/snapshot")
    public ResponseEntity<?> snapshot(@RequestBody PrintFactRef ref,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> guarded(() -> facts.snapshot(ref), FoodPrintFactsInternalApi.FactResult::new));
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/scan")
    public ResponseEntity<?> scan(@RequestBody FoodPrintFactsInternalApi.Scan c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> guarded(() -> facts.scan(c.cursor(), c.limit()), FoodPrintFactsInternalApi.PageResult::new));
    }

    @PostMapping(FoodPrintFactsInternalApi.ROOT + "/guard")
    public ResponseEntity<?> guard(@RequestBody PrintFactRef ref,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> guarded(() -> facts.executionGuard(ref), FoodPrintFactsInternalApi.GuardResult::new));
    }

    private interface Result<T, R> {
        R of(T value, String failure);
    }

    private static <T, R> R guarded(Supplier<T> read, Result<T, R> result) {
        try {
            return result.of(read.get(), null);
        } catch (PrintFailure failure) {
            return result.of(null, failure.key());
        }
    }
}
