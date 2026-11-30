package ai.neargo.shop.beauty.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Actor;
import java.util.Optional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Commits one stable change number before the independently retryable appointment transaction. */
public final class AppointmentSubmissionReceipts {
    static final String PREFIX = "BTOPC";
    private final RequestIdempotencyPort receipts;
    private final TransactionTemplate writes;

    public AppointmentSubmissionReceipts(RequestIdempotencyPort receipts, PlatformTransactionManager manager) {
        this.receipts = receipts;
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    String claim(String entity, String store, String action, Actor actor, String key, String hash) {
        return DataScopeContext.executeWithoutScope(() -> writes.execute(status -> {
            String endpoint = endpoint(entity, store, action, actor);
            String number = receipts.execute(IdempotencyScope.requireKey(key), endpoint, actor.operatorNo(), hash,
                    String.class, () -> BizKey.next(PREFIX));
            AppointmentPersistence.require(number != null && number.startsWith(PREFIX)
                    && find(entity, store, action, actor, key, hash).filter(number::equals).isPresent());
            return number;
        }));
    }

    Optional<String> find(String entity, String store, String action, Actor actor, String key, String hash) {
        return DataScopeContext.executeWithoutScope(() -> receipts.findCompleted(IdempotencyScope.requireKey(key),
                endpoint(entity, store, action, actor), actor.operatorNo(), hash, String.class));
    }

    private static String endpoint(String entity, String store, String action, Actor actor) {
        return IdempotencyScope.endpoint("BEAUTY", action + ":" + actor.realm() + ":" + actor.subjectKind(),
                entity, store);
    }
}
