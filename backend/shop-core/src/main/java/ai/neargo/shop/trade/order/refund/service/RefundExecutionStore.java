package ai.neargo.shop.trade.order.refund.service;

import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/** Short execution claims release their locks before calling another financial or stock authority. */
@Component
public class RefundExecutionStore {
    private final CanonicalRefundExecutionJournal journal;

    public RefundExecutionStore(CanonicalRefundExecutionJournal journal) {
        this.journal = journal;
    }

    public OrdRefundExecution read(String no) {
        return DataScopeContext.executeWithoutScope(() -> journal.read(no, false));
    }

    public OrdRefundExecution byAfterSale(String no) {
        return read("RF-" + no);
    }

    public OrdRefundExecution lock(String no) {
        return DataScopeContext.executeWithoutScope(() -> journal.read(no, true));
    }

    public void insert(OrdRefundExecution row) {
        DataScopeContext.executeWithoutScope(() -> {
            journal.insert(row);
            return null;
        });
    }

    public void save(OrdRefundExecution row) {
        DataScopeContext.executeWithoutScope(() -> {
            journal.save(row);
            return null;
        });
    }

    /**
     * Commit a durable conflict before the caller rejects it, without retaining Core locks at IO.
     */
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public OrdRefundExecution currentSource(String no) {
        return lockSource(no);
    }

    public static OrdRefundExecution requireFunded(OrdRefundExecution row) {
        if (row != null && "SOURCE_MODE_CONFLICT".equals(row.getResourceErrorCode())) {
            throw BizException.of(ErrorCode.CHECKOUT_PAYMENT_CONFLICT);
        }
        return row;
    }

    private OrdRefundExecution lockSource(String no) {
        var hint = read(no);
        if (hint == null) {
            return null;
        }
        var child =
                DataScopeContext.executeWithoutScope(() -> journal.lockSub(hint.getSubOrderNo()));
        var row = lock(no);
        if (row == null) {
            return null;
        }
        boolean valid =
                child != null
                        && StoreOrderValues.Admission.LEGACY_FUNDED.equals(child.getAdmissionKind())
                        && Objects.equals(row.getSubOrderNo(), child.getStoreOrderNo())
                        && Objects.equals(row.getOrderNo(), child.getPayGroupNo())
                        && Objects.equals(row.getTenantNo(), child.getTenantNo())
                        && Objects.equals(row.getSubOrderNo(), hint.getSubOrderNo())
                        && Objects.equals(row.getOrderNo(), hint.getOrderNo())
                        && Objects.equals(row.getAfterSaleNo(), hint.getAfterSaleNo())
                        && DataScopeContext.executeWithoutScope(() -> journal.fundedSource(row, child.getEntityNo())) == 1;
        if (!valid) {
            row.setErrorCode("REFUND_EXECUTION_CONFLICT");
            row.setResourceErrorCode("SOURCE_MODE_CONFLICT");
            row.setNextAttemptAt(System.currentTimeMillis() + 120_000L);
            save(row);
        }
        return row;
    }

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public OrdRefundExecution claim(String no) {
        OrdRefundExecution row = lockSource(no);
        if (row != null && "REFUND_EXECUTION_CONFLICT".equals(row.getErrorCode())) {
            // A cash-fact conflict can be reconciled by reading the original refund only.
            // It must never claim a new dispatch.
            return "SOURCE_MODE_CONFLICT".equals(row.getResourceErrorCode()) ? row : null;
        }
        if (row == null || OrdRefundExecution.SUCCEEDED.equals(row.getStatus())
                || OrdRefundExecution.FAILED.equals(row.getStatus()) && !pendingReversal(row)
                || row.getNextAttemptAt() > System.currentTimeMillis()) {
            return null;
        }
        row.setStatus(OrdRefundExecution.PROCESSING);
        row.setNextAttemptAt(System.currentTimeMillis() + 120_000L);
        save(row);
        return row;
    }

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public void cashReady(String no) {
        OrdRefundExecution row = lockSource(no);
        if (row != null
                && !"REFUND_EXECUTION_CONFLICT".equals(row.getErrorCode())
                && !OrdRefundExecution.SUCCEEDED.equals(row.getStatus())) {
            row.setPhase(OrdRefundExecution.CASH);
            save(row);
        }
    }

    public List<OrdRefundExecution> due(long now, int limit) {
        int batchSize = Math.max(1, Math.min(limit, 200));
        return DataScopeContext.executeWithoutScope(() -> journal.due(now, batchSize));
    }

    private boolean pendingReversal(OrdRefundExecution row) {
        // Only repair the former classification error, never revive a definitively failed cash send.
        return OrdRefundExecution.REVERSAL.equals(row.getPhase()) && row.getPaymentNo()==null
                && "REVERSE_UNCONFIRMED".equals(row.getErrorCode());
    }

    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public void resources(String no, String status, String error) {
        writeResources(no, status, error);
    }

    /**
     * 与归还库存同一个事务里记结果（TDD-退款后归还补全 §2.8）：返回 false 表示这张退款已经收尾过或不能再动，
     * 调用方要撤回刚做的归还 —— 同一张退款只还一次靠的就是这里。
     */
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean settleResources(String no, String status, String error) {
        return writeResources(no, status, error);
    }

    /** 已收尾的不再改回去：晚到的失败不能让恢复任务再还一次 */
    private boolean writeResources(String no, String status, String error) {
        var row = lockSource(no);
        if (row == null || "REFUND_EXECUTION_CONFLICT".equals(row.getErrorCode())
                || !OrdRefundExecution.SUCCEEDED.equals(row.getStatus())
                || OrdRefundExecution.DONE.equals(row.getResourceStatus())) {
            return false;
        }
        row.setResourceStatus(status);
        row.setResourceErrorCode(error);
        row.setNextAttemptAt(System.currentTimeMillis() + 120_000L);
        save(row);
        return true;
    }
}
