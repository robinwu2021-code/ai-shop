package ai.neargo.shop.food.spi;

import ai.neargo.shop.food.dto.PrintFactVO;
import ai.neargo.shop.print.api.PrintExecutionGuard;
import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactCursor;
import ai.neargo.shop.print.api.PrintFactPage;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceReference;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningServiceEvent;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;
import java.math.BigDecimal;
import java.util.List;

/**
 * 餐饮打印的内部接口（TDD-餐饮点餐事件与旁路 P2b·K2）。独立部署时打印中心与打印消费者在网关进程，
 * 打印事实表在餐饮服务：网关侧经这里让餐饮服务冻结单据，打印中心经这里回拉快照、扫描、出纸前校验。
 *
 * <p>打印来源端口用 {@code PrintFailure(key)} 表达「找不到」「来源不对」等，HTTP 状态码装不下这个键，
 * 所以读的四个操作都包一层：成功带值，失败带打印中心的失败键，远程端口原样还原成 {@code PrintFailure}。
 */
public interface FoodPrintFactsInternalApi {
    String ROOT = "/internal/food/print";

    record Batch(String entityNo, String storeNo, String batchNo) {}

    record Settlement(String entityNo, String storeNo, String settlementNo) {}

    record Check(String entityNo, String storeNo, String checkNo) {}

    record TaskEvent(String entityNo, String storeNo, String eventNo, String taskNo, String action, BigDecimal qty,
            String reason) {}

    record Fire(String entityNo, String storeNo, String eventNo, List<DiningServiceEvent.Fired> fired) {}

    record Transfer(String entityNo, String storeNo, String checkNo, String transferNo, List<String> fromTableNos,
            List<String> toTableNos) {}

    record Moved(String entityNo, String storeNo, String action, String operationNo, CheckChanged.Moved moved) {}

    record BatchTransfer(String entityNo, String storeNo, List<String> batchNos, String transferNo,
            List<String> fromTableNos, List<String> toTableNos) {}

    record Frozen(boolean ready) {}

    record Resolve(PrintSourceReference reference, PrintScope scope) {}

    record Scan(PrintFactCursor cursor, int limit) {}

    record RefResult(PrintFactRef ref, String failure) {}

    record FactResult(PrintFact fact, String failure) {}

    record PageResult(PrintFactPage page, String failure) {}

    record GuardResult(PrintExecutionGuard guard, String failure) {}

    @PostExchange(ROOT + "/kitchen")
    Frozen kitchen(@RequestBody Batch request);

    @PostExchange(ROOT + "/checkout")
    Frozen checkout(@RequestBody Settlement request);

    @PostExchange(ROOT + "/task-event")
    Frozen taskEvent(@RequestBody TaskEvent request);

    @PostExchange(ROOT + "/fire")
    Frozen fire(@RequestBody Fire request);

    @PostExchange(ROOT + "/transfer")
    Frozen transfer(@RequestBody Transfer request);

    @PostExchange(ROOT + "/combine")
    Frozen combine(@RequestBody Transfer request);

    @PostExchange(ROOT + "/moved")
    Frozen moved(@RequestBody Moved request);

    @PostExchange(ROOT + "/transfer-batches")
    Frozen transferBatches(@RequestBody BatchTransfer request);

    @PostExchange(ROOT + "/pre-bill")
    PrintFactVO preBill(@RequestBody Check request);

    @PostExchange(ROOT + "/resolve")
    RefResult resolve(@RequestBody Resolve request);

    @PostExchange(ROOT + "/snapshot")
    FactResult snapshot(@RequestBody PrintFactRef ref);

    @PostExchange(ROOT + "/scan")
    PageResult scan(@RequestBody Scan request);

    @PostExchange(ROOT + "/guard")
    GuardResult guard(@RequestBody PrintFactRef ref);
}
