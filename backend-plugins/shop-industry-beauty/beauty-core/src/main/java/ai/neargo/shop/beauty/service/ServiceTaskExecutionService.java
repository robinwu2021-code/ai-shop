package ai.neargo.shop.beauty.service;

import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionBinding;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionScope;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.StartIntentLookup;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.StartIntent;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.Grant;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.FreezeStart;

/** Local application orchestration is distinct from both cross-owner execution SPIs. */
public interface ServiceTaskExecutionService {
    /** First binding for an already checked-in appointment task. */
    record PostpaidStart(ExecutionScope scope, String workOrderNo, String taskNo, long expectedTaskRevision,
            long expectedScopeRevision, String requestKey) {}

    /** Persist the authentic original before quantity-owner IO; preparation is never actual service start. */
    ExecutionPreparation prepareTask(FreezeStart request);

    /** Reconcile one existing original under current SELF without creating a replacement intent. */
    ExecutionPreparation queryTask(StartIntentLookup request);

    /** Source SPI delegates through the application contract, retaining separate HUMAN/ORIGINAL purposes. */
    StartIntent freeze(FreezeStart request);
    StartIntent inspect(StartIntentLookup request);
    StartIntent inspectOriginal(StartIntentLookup request);

    /** Recover only persisted originals, without freezing a new intent or restoring an employee identity. */
    int recoverPending(int limit);

    record ExecutionPreparation(
            ExecutionBinding binding, Grant grant, String pendingReason, boolean canStart) {
        public ExecutionPreparation {
            if (canStart)
                throw new IllegalArgumentException("actual resource execution unavailable");
        }

        public ExecutionPreparation(ExecutionBinding binding, Grant grant, String pendingReason) {
            this(binding, grant, pendingReason, false);
        }
    }
}
