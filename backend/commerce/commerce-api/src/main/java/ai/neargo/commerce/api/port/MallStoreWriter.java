package ai.neargo.commerce.api.port;

import ai.neargo.commerce.api.common.StoreRef;
import java.util.List;
import java.time.Instant;
import java.util.function.Supplier;

/** One owner per tenant/store. A command keeps its admission across local commits and external calls. */
public interface MallStoreWriter {
    enum Provider { EMBEDDED, PLATSTORE }
    enum State { ACTIVE, PAUSED }
    record Owner(Provider provider, long epoch, State state) {}

    record Ticket(String ticketNo, String executorInstance, Instant admittedAt) {}
    List<Ticket> inFlight(StoreRef store, long epoch, int limit);

    /** Operator has fenced the recorded instance and reconciled the original external action. */
    void reconcile(StoreRef store, long epoch, String ticketNo, String operator, String reconciliationRef);

    Owner resolve(StoreRef store, Provider initial);
    Owner pause(StoreRef store, long expectedEpoch, String operator);
    Owner resume(StoreRef store, long expectedEpoch, String operator);
    Owner handover(StoreRef store, long expectedEpoch, Provider target, String operator);

    <T> T execute(StoreRef store, Provider provider, long epoch, Supplier<T> work);

    /** Requires an existing transaction on the mall datasource; keeps the row locked until completion. */
    void requireWriter(StoreRef store, Provider provider, long epoch);
}
