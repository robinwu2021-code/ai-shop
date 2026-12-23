package ai.neargo.shop.food.service.support;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 调用方事务里产生的行业写入放在哪做（TDD-餐饮点餐表换行业库）：
 *
 * <ul>
 *   <li>调用方已在行业事务里：直接并进去，一起提交、一起回滚。
 *   <li>调用方在别的库的事务里：等它提交后再写；已经先写了的，它回滚时做补偿。
 *   <li>调用方不在事务里：立即写。
 * </ul>
 *
 * <p>提交后与回滚后的写入另开行业事务：那时旧事务还挂在线程上，直接写会接到已经结束的那个上面。
 * 写入必须按业务键可重复；这里不重试，漏掉的由各自的扫描补做。
 */
public final class IndustryFollowUp {
    private final TransactionTemplate current;
    private final TransactionTemplate fresh;

    public IndustryFollowUp(PlatformTransactionManager industryManager) {
        current = new TransactionTemplate(industryManager);
        current.setPropagationBehavior(TransactionDefinition.PROPAGATION_SUPPORTS);
        fresh = new TransactionTemplate(industryManager);
        fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        fresh.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public void afterCallerCommit(Runnable write) {
        if (!inForeignTransaction()) {
            write.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        fresh.executeWithoutResult(status -> write.run());
                    }
                });
    }

    /** 行业写入已先提交、调用方随后回滚时做反向操作；调用方就在行业事务里时写入已随它回滚，不用登记。 */
    public void compensateOnRollback(Runnable compensation) {
        if (!inForeignTransaction()) return;
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) fresh.executeWithoutResult(tx -> compensation.run());
                    }
                });
    }

    /** 调用方是否在别的库的事务里。 */
    public boolean inForeignTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && !Boolean.TRUE.equals(current.execute(status -> status.hasTransaction()));
    }
}
