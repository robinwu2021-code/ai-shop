package ai.neargo.commerce.starter.http;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.common.StoreRef;

import java.util.function.Supplier;

/** Route a single authenticated store action, after any required operator approval. */
@FunctionalInterface
public interface MallHttpDispatchPort {
    record Call(
            ActorContext actor,
            StoreRef store,
            String capability,
            Object body,
            boolean approvalChecked,
            String approvalNo) {}

    Object dispatch(Call call, Supplier<Object> embedded);
}
