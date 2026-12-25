package ai.neargo.shop.event;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link AfterCommit#run} 与 {@link AfterCommit#onOutcome} 的四种情形：提交、回滚、没有事务、动作抛异常，以及嵌套事务。 */
class AfterCommitRunTest {

    private final List<String> log = new ArrayList<>();
    private boolean failCommit;
    private final TransactionTemplate tx = new TransactionTemplate(new LocalTransactions());

    @Test
    @DisplayName("提交后按登记顺序执行，此时旧事务的资源还绑在线程上")
    void runsInOrderAfterCommit() {
        tx.executeWithoutResult(status -> {
            AfterCommit.run("first", () -> {
                assertTrue(TransactionSynchronizationManager.hasResource(LocalTransactions.KEY));
                log.add("first");
            });
            AfterCommit.run("second", () -> log.add("second"));
            log.add("body");
        });
        assertEquals(List.of("body", "committed", "first", "second"), log);
    }

    @Test
    @DisplayName("回滚：不执行")
    void rollbackRunsNothing() {
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            AfterCommit.run("never", () -> log.add("never"));
            throw new IllegalStateException("rollback");
        }));
        assertEquals(List.of("rolledBack"), log);
    }

    @Test
    @DisplayName("没有事务：立刻执行，异常同样只记日志")
    void withoutTransactionRunsNow() {
        AfterCommit.run("now", () -> log.add("now"));
        assertDoesNotThrow(() -> AfterCommit.run("broken", () -> { throw new IllegalStateException("down"); }));
        assertEquals(List.of("now"), log);
    }

    @Test
    @DisplayName("动作抛异常：调用方看到成功，后面的动作照样执行")
    void failureIsSwallowedAndTheNextActionStillRuns() {
        assertDoesNotThrow(() -> tx.executeWithoutResult(status -> {
            AfterCommit.run("broken", () -> { throw new IllegalStateException("down"); });
            AfterCommit.run("next", () -> log.add("next"));
        }));
        assertEquals(List.of("committed", "next"), log);
    }

    @Test
    @DisplayName("加入外层事务：等最外层提交；另开的事务：跟自己那一层走")
    void nestedTransactions() {
        var fresh = new TransactionTemplate(tx.getTransactionManager());
        fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(outer -> {
            tx.executeWithoutResult(joined -> AfterCommit.run("joined", () -> log.add("joined")));
            fresh.executeWithoutResult(own -> AfterCommit.run("own", () -> log.add("own")));
            log.add("body");
            throw new IllegalStateException("rollback");
        }));
        assertEquals(List.of("committed", "own", "body", "rolledBack"), log);
    }

    @Test
    @DisplayName("onOutcome：提交与回滚都执行一次，并告知结局")
    void outcomeIsReportedEitherWay() {
        tx.executeWithoutResult(status -> AfterCommit.onOutcome("a", outcome -> log.add("a " + outcome)));
        tx.executeWithoutResult(status -> {
            AfterCommit.onOutcome("b", outcome -> log.add("b " + outcome));
            status.setRollbackOnly();
        });
        assertEquals(List.of("committed", "a COMMITTED", "rolledBack", "b ROLLED_BACK"), log);
    }

    @Test
    @DisplayName("onOutcome：提交时出错、结局不明，报 UNKNOWN")
    void unknownOutcome() {
        failCommit = true;
        assertThrows(TransactionSystemException.class, () -> tx.executeWithoutResult(status ->
                AfterCommit.onOutcome("a", outcome -> log.add("a " + outcome))));
        assertEquals(List.of("a UNKNOWN"), log);
    }

    @Test
    @DisplayName("onOutcome：没有事务时当场按已提交执行；异常不外抛，也不挡后面的")
    void outcomeWithoutTransactionAndFailures() {
        AfterCommit.onOutcome("now", outcome -> log.add("now " + outcome));
        assertDoesNotThrow(() -> AfterCommit.onOutcome("broken", outcome -> { throw new IllegalStateException("down"); }));
        assertDoesNotThrow(() -> tx.executeWithoutResult(status -> {
            AfterCommit.onOutcome("broken", outcome -> { throw new IllegalStateException("down"); });
            AfterCommit.onOutcome("next", outcome -> log.add("next " + outcome));
        }));
        assertEquals(List.of("now COMMITTED", "committed", "next COMMITTED"), log);
    }

    @Test
    @DisplayName("onOutcome：加入外层事务等最外层；在延后边界里也当场执行，不等边界退出")
    void outcomeWhenNestedAndDeferred() {
        AfterCommit.withDeferredActions(() -> {
            tx.executeWithoutResult(outer -> {
                tx.executeWithoutResult(joined -> {
                    AfterCommit.onOutcome("outcome", outcome -> log.add("outcome " + outcome));
                    AfterCommit.run("deferred", () -> log.add("deferred"));
                });
                log.add("body");
            });
            log.add("boundary");
            return null;
        });
        assertEquals(List.of("body", "committed", "outcome COMMITTED", "boundary", "deferred"), log);
    }

    private final class LocalTransactions extends AbstractPlatformTransactionManager {
        static final Object KEY = "local-transaction";

        @Override
        protected Object doGetTransaction() {
            return new boolean[] {TransactionSynchronizationManager.hasResource(KEY)};
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return ((boolean[]) transaction)[0];
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            TransactionSynchronizationManager.bindResource(KEY, new Object());
        }

        @Override
        protected Object doSuspend(Object transaction) {
            return TransactionSynchronizationManager.unbindResource(KEY);
        }

        @Override
        protected void doResume(Object transaction, Object suspended) {
            TransactionSynchronizationManager.bindResource(KEY, suspended);
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            if (failCommit) throw new TransactionSystemException("connection lost");
            log.add("committed");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            log.add("rolledBack");
        }

        @Override
        protected void doSetRollbackOnly(DefaultTransactionStatus status) { }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            TransactionSynchronizationManager.unbindResource(KEY);
        }
    }
}
