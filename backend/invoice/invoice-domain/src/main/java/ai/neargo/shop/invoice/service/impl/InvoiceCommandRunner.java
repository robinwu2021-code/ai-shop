package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 带幂等键的发票写操作：同店同键同端点只执行一次，之后原样返回首次结果（发票 P1 第十五节，I-S16）。
 *
 * <p>回执在基础能力库（{@link RequestIdempotencyPort}），业务在发票库，两库没有共同事务。所以顺序是：
 * 先占位 → 在发票事务里执行并提交 → 记结果。业务自己失败时释放占位，让同键重试能补完；
 * 端口自己抛的（别人处理中、内容不同、换了门店）不释放。最坏情况是业务已提交、结果没记上：
 * 同键再来会一直得到「处理中」，换键重试时由各操作按业务状态兜底。
 *
 * <p>调用方不要再加 {@code @Transactional}：外面包一层事务，记结果就会早于业务提交。
 */
@Component
public class InvoiceCommandRunner {

    private final RequestIdempotencyPort idempotency;
    private final TransactionTemplate tx;

    public InvoiceCommandRunner(RequestIdempotencyPort idempotency,
            @Qualifier(ModuleDataSources.INVOICE_TX_MANAGER) PlatformTransactionManager invoiceTx) {
        this.idempotency = idempotency;
        this.tx = new TransactionTemplate(invoiceTx);
    }

    /**
     * @param endpoint    动作，如 {@code invoice.application.SUBMIT}
     * @param key         客户端的幂等键；按「租户|主体|门店|键」摘要后存，门店之间互不影响
     * @param requestHash 请求内容摘要；同键内容不同即 {@code CONFLICT}
     */
    public <T> T once(Scope scope, String endpoint, String key, String requestHash, Class<T> type, Supplier<T> body) {
        if (key == null || key.isBlank()) return tx.execute(status -> body.get());
        var idemKey = PrintHashes.sha256(scope.tenantNo() + "|" + scope.entityNo() + "|" + scope.storeNo() + "|" + key);
        var bodyFailed = new boolean[1];
        try {
            return idempotency.execute(idemKey, endpoint, scope.storeNo(), requestHash, type, () -> {
                try {
                    return tx.execute(status -> body.get());
                } catch (RuntimeException e) {
                    bodyFailed[0] = true;
                    throw e;
                }
            });
        } catch (RequestIdempotencyPort.ConcurrentRequestException inFlight) {
            throw BizException.of(ErrorCode.REQUEST_IN_PROGRESS);
        } catch (RuntimeException e) {
            if (bodyFailed[0]) idempotency.releasePending(idemKey, endpoint, scope.storeNo());
            throw e;
        }
    }
}
