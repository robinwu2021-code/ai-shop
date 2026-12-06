package ai.neargo.shop.invoice.legacy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 发票在提交之后才做的主库写入（目前只有打印事实的发件箱事件）。
 * 开票申请事件、邮件投递已并入统一审计与通知表（发票 P1 第十五节，I-S16），不再在主库。
 *
 * <p>发票的业务表在自己的数据源上（ADR-066），和主库没有共同事务。{@link #afterCommit(String, Runnable)}：
 * 发票事务提交之后再在主库事务里写。放在提交之前，发票回滚时主库已经留下一条「发生过」的记录；
 * 放在之后最坏是少一条，业务状态仍然是对的。
 */
@Component
public class InvoiceHistory {

    private static final Logger log = LoggerFactory.getLogger(InvoiceHistory.class);

    private final TransactionTemplate primary;

    public InvoiceHistory(@Qualifier("transactionManager") PlatformTransactionManager manager) {
        this.primary = new TransactionTemplate(manager);
    }

    /**
     * 当前事务提交后在主库事务里执行 {@code write}；当前没有事务就立刻执行。
     *
     * <p>这里捕获数据访问异常是有业务目的的：业务已经提交，历史写不进去不能让调用方以为业务失败了。
     */
    public void afterCommit(String event, Runnable write) {
        Runnable guarded = () -> {
            try {
                primary.executeWithoutResult(status -> write.run());
            } catch (DataAccessException e) {
                log.warn("invoice.history.lost event={} error={}", event, e.getClass().getSimpleName());
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            guarded.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                guarded.run();
            }
        });
    }
}
