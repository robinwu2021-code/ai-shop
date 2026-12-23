package ai.neargo.shop.food.scenario;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.function.BooleanSupplier;

/** Test-only fault point: the audit row is a command's last write, so failing right after it rolls back all. */
final class FoodAuditFault {
    private FoodAuditFault() { }

    static <M> M failAfterInsert(M delegate, BooleanSupplier armed, String message) {
        return afterInsert(delegate, () -> {
            if (armed.getAsBoolean()) { throw new IllegalStateException(message); }
        });
    }

    /** Runs {@code action} inside the caller's transaction right after each audit insert. */
    @SuppressWarnings("unchecked")
    static <M> M afterInsert(M delegate, Runnable action) {
        return (M) Proxy.newProxyInstance(FoodAuditFault.class.getClassLoader(),
                delegate.getClass().getInterfaces(), (proxy, method, args) -> {
                    Object result;
                    try {
                        result = method.invoke(delegate, args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                    if ("insert".equals(method.getName())) { action.run(); }
                    return result;
                });
    }
}
