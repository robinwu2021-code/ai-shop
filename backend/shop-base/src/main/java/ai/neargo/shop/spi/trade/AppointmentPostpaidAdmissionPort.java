package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionScope;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import java.time.Instant;
import java.util.Objects;

/** Server-to-server trade ownership boundary for a frozen appointment service task. */
public interface AppointmentPostpaidAdmissionPort {
    Original admit(Request request);

    ExecutionAttempt reserveExecution(Start start);

    Started recordStarted(Start start);

    record Start(Request task, Original admission, Receipt accepted, String personnelNo) {
        public Start {
            Objects.requireNonNull(task, "task");
            Objects.requireNonNull(admission, "admission");
            Objects.requireNonNull(accepted, "accepted");
            ServiceExecutionContract.reference(personnelNo, 32);
        }
    }

    record ExecutionAttempt(String executionNo, String unitNo, String commandNo) {}

    record Started(ExecutionAttempt execution, Instant startedAt) {}

    record Request(ExecutionScope scope, String workOrderNo, String taskNo, String appointmentNo,
            String appointmentItemNo, long arrangementRevision, String skuNo, String definitionVersionNo,
            String executionSnapshot) {
        public Request {
            Objects.requireNonNull(scope, "scope");
            for (String reference : new String[] {workOrderNo, taskNo, appointmentNo, appointmentItemNo,
                    skuNo, definitionVersionNo}) {
                ServiceExecutionContract.reference(reference, 32);
            }
            ServiceExecutionContract.positive(arrangementRevision);
            ServiceExecutionContract.objectJson(executionSnapshot, 262144);
        }
    }

    record Original(String orderNo, String subOrderNo, String serviceLineNo, long orderItemId,
            String unitNo, String bindingNo, long bindingRevision, long amountMinor, String currency) {
        public Original {
            for (String reference : new String[] {orderNo, subOrderNo, serviceLineNo, unitNo, bindingNo}) {
                ServiceExecutionContract.reference(reference, 32);
            }
            ServiceExecutionContract.positive(orderItemId);
            ServiceExecutionContract.positive(bindingRevision);
            ServiceExecutionContract.nonnegative(amountMinor);
            if (currency == null || !currency.matches("[A-Z]{3}")) {
                throw new IllegalArgumentException("currency required");
            }
        }
    }
}
