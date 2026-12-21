package ai.neargo.shop.food.port;

import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.spi.FoodPrintFactsInternalApi;
import ai.neargo.shop.print.api.PrintExecutionGuard;
import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactCursor;
import ai.neargo.shop.print.api.PrintFactPage;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceReference;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 独立部署时打印中心读餐饮打印事实的来源端口（TDD-餐饮点餐事件与旁路 P2b·K2）：打印中心在网关进程，
 * 事实表在餐饮服务，读快照、扫描、出纸前校验都经内部接口回拉。餐饮服务那边的 {@code PrintFailure} 键原样还原。
 */
public class RemoteFoodPrintSourceFactsPort implements PrintSourceFactsPort {
    private final FoodPrintFactsInternalApi api;

    public RemoteFoodPrintSourceFactsPort(FoodPrintFactsInternalApi api) {
        this.api = api;
    }

    @Override
    public Set<String> sourceTypes() {
        return FoodPrintService.SCENE_OF.keySet();
    }

    @Override
    public Set<String> scenes() {
        return new HashSet<>(FoodPrintService.SCENE_OF.values());
    }

    @Override
    public PrintFactRef resolveReference(PrintSourceReference reference, PrintScope scope) {
        var result = call(() -> api.resolve(new FoodPrintFactsInternalApi.Resolve(reference, scope)));
        return value(result, FoodPrintFactsInternalApi.RefResult::failure, FoodPrintFactsInternalApi.RefResult::ref);
    }

    @Override
    public PrintFact snapshot(PrintFactRef ref) {
        var result = call(() -> api.snapshot(ref));
        return value(result, FoodPrintFactsInternalApi.FactResult::failure,
                FoodPrintFactsInternalApi.FactResult::fact);
    }

    @Override
    public PrintFactPage scan(PrintFactCursor cursor, int limit) {
        var result = call(() -> api.scan(new FoodPrintFactsInternalApi.Scan(cursor, limit)));
        return value(result, FoodPrintFactsInternalApi.PageResult::failure,
                FoodPrintFactsInternalApi.PageResult::page);
    }

    @Override
    public PrintExecutionGuard executionGuard(PrintFactRef ref) {
        var result = call(() -> api.guard(ref));
        return value(result, FoodPrintFactsInternalApi.GuardResult::failure,
                FoodPrintFactsInternalApi.GuardResult::guard);
    }

    private static <T> T call(Supplier<T> request) {
        return ServiceCalls.call(ServiceName.FOOD, request);
    }

    /** 带失败键的还原成同一个 {@code PrintFailure}；既没值也没键说明对端坏了，按来源不可用处理。 */
    private static <R, T> T value(R result, Function<R, String> failure, Function<R, T> value) {
        if (result == null) throw new PrintFailure("print.sourceUnavailable");
        String key = failure.apply(result);
        if (key != null) throw new PrintFailure(key);
        T found = value.apply(result);
        if (found == null) throw new PrintFailure("print.sourceUnavailable");
        return found;
    }
}
