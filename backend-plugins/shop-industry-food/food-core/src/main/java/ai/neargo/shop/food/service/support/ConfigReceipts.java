package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import java.util.List;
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

    /**
     * 发布修订与它的记录在同一个行业事务里写，草稿在别的库时回滚就一起删掉。
     * 记录里存下发布时的草稿版本号，供 {@link #cancelInterrupted} 认出没做成的那次。
     */
    public void publish(ConfigRevisionMapper revisions, FnbConfigRevision revision, FnbOperationReceipt row,
            long draftVersion) {
        row.setResultJson(publication(revision.getRevisionNo(), draftVersion));
        boolean foreign = followUp.inForeignTransaction();
        write.executeWithoutResult(tx -> {
            if (foreign) receipts.discardRequest(row);
            if (revisions.append(revision) != 1) throw new IllegalStateException("Missing publication append");
            receipts.insert(row);
        });
        followUp.compensateOnRollback(() -> {
            revisions.discard(revision.getEntityNo(), revision.getRevisionNo());
            receipts.discard(row.getOperationNo());
        });
    }

    /**
     * 发布做成后草稿版本一定往前走。调用方锁住草稿后，若最新修订记的正是草稿现在的版本，
     * 就是进程中断留下的：修订已提交、草稿没动。取消它，返回的修订里它已标成取消。
     */
    public List<FnbConfigRevision> cancelInterrupted(ConfigRevisionMapper revisions,
            List<FnbConfigRevision> history, long draftVersion) {
        if (history.isEmpty() || !followUp.inForeignTransaction()) return history;
        var latest = history.getFirst();
        boolean interrupted = Boolean.TRUE.equals(write.execute(tx -> {
            if (receipts.discardPublication(latest.getEntityNo(), latest.getConfigKind(), latest.getConfigNo(),
                    publication(latest.getRevisionNo(), draftVersion)) == 0) return false;
            return revisions.cancel(latest.getEntityNo(), latest.getRevisionNo()) == 1;
        }));
        // 不重读：外层会话的 MyBatis 缓存还是取消前的样子
        if (interrupted) latest.setStatus("CANCELLED");
        return history;
    }

    private static String publication(String revisionNo, long draftVersion) {
        return "{\"revisionNo\":\"" + revisionNo + "\",\"draftVersion\":" + draftVersion + "}";
    }
}
