package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Accept;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Target;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Binding;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable acceptance of one scoped command key. The source retains the original frozen bytes. */
@Component
@ConditionalOnProperty(name = "shop.booking.rsv-canonical.enabled", havingValue = "true")
public final class RsvCommandAcceptance {
    private static final String JOURNAL_OWNER = "RESOURCE_COMMAND";
    private final RequestIdempotencyPort journal;
    private final TransactionTemplate transaction;

    public RsvCommandAcceptance(@Qualifier("transactionManager") PlatformTransactionManager manager,
            RequestIdempotencyPort journal) {
        this.journal = journal;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public Receipt accept(Accept request) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("resource acceptance requires no caller transaction");
        }
        var scope = request.scope();
        var target = request.target();
        boolean reserve = "RESERVE".equals(request.action());
        if (!List.of("RESERVE", "CONFIRM", "RELEASE", "REPLACE",
                ResourceBookingPort.START_ACTUAL, ResourceBookingPort.END_ACTUAL).contains(request.action())
                || request.expectedOwnerVersion() < 0
                || (reserve ? target != null || request.expectedOwnerVersion() != 0
                        : target == null || target.holdNo() == null || target.holdNo().isBlank()
                        || target.holdNo().length() > 32 || target.holdVersion() < 1 || target.leaseRevision() < 1)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String fullKey = IdempotencyScope.requestHash(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                request.action(), IdempotencyScope.requireKey(request.key()));
        String owner = reference("RO", IdempotencyScope.requestHash(scope.tenantNo(), scope.entityNo(),
                scope.storeNo(), request.sourceType(), request.sourceNo()));
        String planHash = ResourcePlanContract.hash(request.frozenPayload());
        String commandHash = IdempotencyScope.requestHash(fullKey, owner, planHash,
                Long.toString(request.expectedOwnerVersion()), Long.toString(request.sourceRevision()),
                target == null ? "" : target.holdNo(), target == null ? "" : Long.toString(target.holdVersion()),
                target == null ? "" : Long.toString(target.leaseRevision()));
        var binding = new Binding(scope.tenantNo(), scope.entityNo(), scope.storeNo(), reference("RC", fullKey),
                request.sourceType(), request.sourceNo(), request.sourceRevision(), request.action(), commandHash,
                planHash);
        var receipt = new Receipt(binding, owner, "ACCEPTED", 1, request.expectedOwnerVersion(), target,
                request.frozenPayload(), null, null);
        var expected = evidence(receipt);
        return DataScopeContext.executeWithoutScope(() -> transaction.execute(status -> {
            var stored = journal.execute(binding.commandNo(), endpoint(binding), JOURNAL_OWNER, commandHash,
                    Accepted.class, () -> expected);
            if (!expected.equals(stored)) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            requireAccepted(receipt);
            return receipt;
        }));
    }

    public void requireAccepted(Receipt original) {
        var binding = original.binding();
        if (!"ACCEPTED".equals(original.status()) || original.revision() != 1
                || original.resultPayload() != null || original.rejectionCode() != null
                || !ResourcePlanContract.hash(original.frozenPayload()).equals(binding.planHash())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        var stored = DataScopeContext.executeWithoutScope(() -> journal.findCompleted(
                binding.commandNo(), endpoint(binding), JOURNAL_OWNER, binding.commandHash(), Accepted.class));
        if (stored.isEmpty() || !Objects.equals(stored.get(), evidence(original))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static String endpoint(Binding binding) {
        return IdempotencyScope.endpoint("RESOURCE", "ACCEPT:" + binding.tenantNo(),
                binding.entityNo(), binding.storeNo());
    }

    private static String reference(String prefix, String digest) {
        return prefix + digest.substring(0, 30);
    }

    private static Accepted evidence(Receipt receipt) {
        return new Accepted(receipt.binding(), receipt.ownerNo(), receipt.expectedOwnerVersion(), receipt.target());
    }

    private record Accepted(Binding binding, String ownerNo, long expectedOwnerVersion,
            Target target) {}
}
