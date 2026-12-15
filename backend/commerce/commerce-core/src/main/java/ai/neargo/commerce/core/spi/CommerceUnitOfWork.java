package ai.neargo.commerce.core.spi;

import ai.neargo.commerce.api.common.StoreRef;
import java.util.function.Supplier;

/**
 * Joins the caller's local transaction; implementations may not open an independent transaction.
 */
public interface CommerceUnitOfWork {
    /** External coordinators require an implementation that can prove no transaction is active. */
    default void requireOutsideTransaction() {
        throw new UnsupportedOperationException(
                "unit of work cannot prove external-call isolation");
    }

    /** Implementations with a shared mall must lock the owner before mutating this store. */
    default void requireStoreWriter(StoreRef store) {}

    /** Schedulers on both executors scan the shared tables. Only the owner executes a candidate. */
    default void recoverStore(StoreRef store, Runnable work) { work.run(); }

    default void recoverOrder(String tenant, String order, Runnable work) { work.run(); }

    /** The original cash refund port is also used by host-owned entity-plan purchases. */
    default void recoverCashRefund(StoreRef store, String orderNo, Runnable work) { work.run(); }

    <T> T required(Supplier<T> work);
}
