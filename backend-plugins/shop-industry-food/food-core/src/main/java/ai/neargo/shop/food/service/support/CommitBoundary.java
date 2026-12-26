package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.AfterCommit;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 提交后的动作等这次事务的连接还回去再跑。事务刚提交时连接还握在手里，这时又去要第二条，
 * 连接池小、几台设备同时点就会互相等到超时。
 *
 * <p>开事务的最外层入口用 {@link #run} 包住，里面要在提交后做的事用 {@link #after} 登记。
 * 外面已经有事务时不推迟，与直接用 {@link AfterCommit} 相同；那种入口要在更外面再包一层。
 */
public final class CommitBoundary {
    private CommitBoundary() { }

    public static <T> T run(Supplier<T> work) {
        return inTransaction() ? work.get() : AfterCommit.withDeferredActions(work);
    }

    /** 提交后做；失败只记日志，由各自的补做扫描兜底。 */
    public static void after(String label, PlatformTransactionManager manager, Runnable action) {
        AfterCommit.run(label, () -> {
            if (!inTransaction()) {
                action.run();
                return;
            }
            var outside = new TransactionTemplate(manager);
            outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
            outside.executeWithoutResult(status -> action.run());
        });
    }

    private static boolean inTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive();
    }
}
