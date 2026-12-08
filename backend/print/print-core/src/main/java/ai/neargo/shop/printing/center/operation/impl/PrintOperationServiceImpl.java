package ai.neargo.shop.printing.center.operation.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.platform.AuditLogPort;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;
import java.util.function.Supplier;

/**
 * B 端写操作的统一入口（Pocket《05-打印模块需求与设计》第十五节 R1、R2、R4）。
 *
 * <p>不再有操作台账和门店锁：带 {@code expectedRevision} 的改动靠版本防重；新建类操作走公共请求防重
 * （回执在平台库 {@code sys_idempotent}，与打印库不同库：业务失败时释放本人的占位）；
 * 人的操作写统一审计 {@code sys_audit_log}，动作码 {@code PRINT_<操作类型>}。业务在打印库短事务里执行。
 */
@Service
public class PrintOperationServiceImpl implements PrintOperationService {
    private static final Logger log = LoggerFactory.getLogger(PrintOperationServiceImpl.class);

    /** 新建类：重复提交会多出一台打印机、一张小票，按请求键防重。其余操作都带版本号。 */
    static final Set<String> CREATES =
            Set.of(
                    "CREATE_PRINTER",
                    "CREATE_AGENT",
                    "CREATE_ROUTE",
                    "REPRINT",
                    "EXTRA_COPIES",
                    "BATCH_REPRINT",
                    "TEST_PRINT",
                    "CREATE_SIMULATION",
                    "CREATE_EXPORT",
                    "SUBMIT_PRINT");

    private final RequestIdempotencyPort idempotency;
    private final AuditLogPort audit;
    private final TransactionTemplate tx;

    public PrintOperationServiceImpl(
            RequestIdempotencyPort idempotency,
            AuditLogPort audit,
            @Qualifier(ModuleDataSources.PRINT_TX_MANAGER) PlatformTransactionManager manager) {
        this.idempotency = idempotency;
        this.audit = audit;
        tx = new TransactionTemplate(manager);
    }

    public PrintOperation execute(
            PrintActor actor, String type, String hash, Supplier<PrintOperation> action) {
        PrintOperation result;
        if (CREATES.contains(type)) {
            String endpoint = "print:" + type;
            boolean[] ran = {false};
            try {
                result =
                        idempotency.execute(
                                actor.idempotencyKey(),
                                endpoint,
                                actor.actorNo(),
                                hash,
                                PrintOperation.class,
                                () -> {
                                    ran[0] = true;
                                    return tx.execute(status -> action.get());
                                });
            } catch (RuntimeException e) {
                // 业务自己失败才释放占位；端口抛的（别人处理中、内容不同、换了人）不动
                if (ran[0])
                    idempotency.releasePending(actor.idempotencyKey(), endpoint, actor.actorNo());
                throw e;
            }
        } else {
            result = tx.execute(status -> action.get());
        }
        record(actor, type, result);
        return result;
    }

    /** 审计失败不让业务失败（{@link AuditLogPort} 的约定）。 */
    private void record(PrintActor actor, String type, PrintOperation result) {
        try {
            audit.record(
                    "PRINT_" + type,
                    result.targetType() + ":" + result.targetNo(),
                    actor.actorType()
                            + " "
                            + actor.actorNo()
                            + " @ "
                            + actor.storeNo()
                            + " → "
                            + result.status().name());
        } catch (RuntimeException e) {
            log.warn("print audit failed type={} target={}", type, result.targetNo(), e);
        }
    }
}
