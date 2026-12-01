package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Decision;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.State;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Complete a verified resource command and its immutable receipt on the same owner connection. */
@Component
@ConditionalOnProperty(name = "shop.booking.rsv-canonical.enabled", havingValue = "true")
public final class RsvCommandCompletion {
    // The caller supplies an already verified binding. Recovery has no authenticated actor to store or reconstruct.
    private static final String RECEIPT_OWNER = "RESOURCE_COMMAND";
    private final DataSource source;
    private final RequestIdempotencyPort receipts;
    private final TransactionTemplate transaction;

    public RsvCommandCompletion(@Qualifier("dataSource") DataSource source,
            @Qualifier("transactionManager") PlatformTransactionManager transactionManager,
            RequestIdempotencyPort receipts) {
        this.source = source;
        this.receipts = receipts;
        transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * Effect writes must use the same primary connection with schema-qualified reservation tables.
     * The original executor owns authorization and locking. The callback performs only local SQL effects.
     */
    public Receipt complete(Receipt original, Supplier<Receipt> apply) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("resource completion must own its transaction");
        }
        return DataScopeContext.executeWithoutScope(() -> transaction.execute(status -> {
            if (!TransactionSynchronizationManager.hasResource(source)) {
                throw new IllegalStateException("resource completion requires the unified receipt connection");
            }
            var identity = acceptedIdentity(original);
            var terminal = receipts.execute(original.binding().commandNo(), identity.endpoint(), RECEIPT_OWNER,
                    identity.hash(), Terminal.class, () -> {
                        var beforeEffect = status.createSavepoint();
                        var result = terminal(original, apply.get());
                        if ("REJECTED".equals(result.status())) {
                            status.rollbackToSavepoint(beforeEffect);
                        }
                        status.releaseSavepoint(beforeEffect);
                        return result;
                    });
            var stored = find(original).orElseThrow(
                    () -> new IllegalStateException("resource terminal receipt did not persist"));
            if (!terminal.equals(terminal(original, stored))) {
                throw new IllegalStateException("stored resource terminal receipt differs from executed result");
            }
            return stored;
        }));
    }

    Receipt completeAuthorized(Receipt original, Decision permit, Clock clock, Supplier<Receipt> apply) {
        return complete(original, () -> {
            Runnable verify = () -> {
                var now = clock.instant();
                if (permit == null || !original.binding().equals(permit.binding())
                        || permit.state() != State.AUTHORIZED || now.isBefore(permit.issuedAt())
                        || !now.isBefore(permit.validUntil())) {
                    throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
                }
            };
            verify.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    verify.run();
                }
            });
            return apply.get();
        });
    }

    /** Recover using the original accepted receipt already held by the source's command record. */
    public Optional<Receipt> find(Receipt original) {
        var identity = acceptedIdentity(original);
        return DataScopeContext.executeWithoutScope(() -> receipts.findCompleted(original.binding().commandNo(),
                identity.endpoint(), RECEIPT_OWNER, identity.hash(), Terminal.class).map(result -> {
                    var restored = new Receipt(original.binding(), original.ownerNo(), result.status(),
                            result.revision(), original.expectedOwnerVersion(), original.target(),
                            original.frozenPayload(), result.resultPayload(), result.rejectionCode());
                    terminal(original, restored);
                    return restored;
                }));
    }

    void requireCommitted(Receipt receipt) {
        var identity = identity(receipt);
        var claimed = new Terminal(receipt.status(), receipt.revision(), receipt.resultPayload(),
                receipt.rejectionCode());
        var stored = DataScopeContext.executeWithoutScope(() -> receipts.findCompleted(
                receipt.binding().commandNo(), identity.endpoint(), RECEIPT_OWNER, identity.hash(), Terminal.class));
        if (stored.isEmpty() || !stored.get().equals(claimed)) {
            throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        }
    }

    private static Terminal terminal(Receipt original, Receipt result) {
        if (result == null || !original.binding().equals(result.binding())
                || !original.ownerNo().equals(result.ownerNo())
                || !Objects.equals(original.target(), result.target())
                || original.expectedOwnerVersion() != result.expectedOwnerVersion()
                || !original.frozenPayload().equals(result.frozenPayload())
                || result.revision() <= original.revision()
                || result.resultPayload() == null || result.resultPayload().isBlank()
                || !("SUCCEEDED".equals(result.status()) && result.rejectionCode() == null
                        || "REJECTED".equals(result.status()) && result.rejectionCode() != null)) {
            throw new IllegalArgumentException("terminal receipt must match the original resource command");
        }
        return new Terminal(result.status(), result.revision(), result.resultPayload(), result.rejectionCode());
    }

    private static Identity acceptedIdentity(Receipt original) {
        if (!"ACCEPTED".equals(original.status())) {
            throw new IllegalArgumentException("verified accepted resource command required");
        }
        return identity(original);
    }

    private static Identity identity(Receipt original) {
        var binding = original.binding();
        if (original.ownerNo() == null || original.ownerNo().isBlank()
                || !ResourcePlanContract.hash(original.frozenPayload()).equals(binding.planHash())) {
            throw new IllegalArgumentException("verified original resource command required");
        }
        String endpoint = IdempotencyScope.endpoint("RESOURCE", "TERMINAL:" + binding.tenantNo(),
                binding.entityNo(), binding.storeNo());
        var target = original.target();
        String hash = IdempotencyScope.requestHash(binding.sourceType(), binding.sourceNo(),
                Long.toString(binding.sourceRevision()), binding.action(), binding.commandHash(), binding.planHash(),
                original.ownerNo(), Long.toString(original.expectedOwnerVersion()),
                target == null ? "" : target.holdNo(),
                target == null ? "" : Long.toString(target.holdVersion()),
                target == null ? "" : Long.toString(target.leaseRevision()));
        return new Identity(endpoint, hash);
    }

    private record Terminal(String status, long revision, String resultPayload, String rejectionCode) {}

    private record Identity(String endpoint, String hash) {}
}
