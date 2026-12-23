package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 配置命令（餐牌、菜品、选项、工位、停售、配方、套餐、加料、渠道绑定、发布）的操作记录，写行业库
 * {@code fnb_operation_receipt}（TDD-餐饮点餐表换行业库 §10）。
 *
 * <p>业务就在行业事务里时一起提交。业务在别的库时先提交记录，业务回滚再删掉；进程中断会留下一条没有做成的记录，
 * 同一请求重试时换掉它。每个命令对同一对象的同名动作只写一次。
 */
public final class ConfigReceipts {
    private final OperationReceiptMapper receipts;
    private final IndustryFollowUp followUp;
    private final TransactionTemplate write;

    public ConfigReceipts(OperationReceiptMapper receipts, PlatformTransactionManager industryManager) {
        this.receipts = receipts;
        this.followUp = new IndustryFollowUp(industryManager);
        this.write = new TransactionTemplate(industryManager);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public void record(FnbOperationReceipt row) {
        boolean foreign = followUp.inForeignTransaction();
        write.executeWithoutResult(tx -> {
            if (foreign) receipts.discardRequest(row);
            receipts.insert(row);
        });
        String operation = row.getOperationNo();
        followUp.compensateOnRollback(() -> receipts.discard(operation));
    }
}
