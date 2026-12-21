package ai.neargo.shop.food.service;

/** Local primary-transaction guard shared by cart, original order changes and business topology. */
public interface CheckBusinessGuardService {
    void assertPartyMutable(String entity, String store, String check);

    void lockBatchChecks(String entity, String store, String batch);

    void invalidateBatchShares(
            String entity, String store, String batch, String actor, String reason);

    void assertNoPendingChanges(String entity, String store, String check);

    void assertMutable(String entity, String store, String check);

    /**
     * 同 {@link #assertMutable}，但只读不锁预点单行：给不写预点单的模块（购物车改行）用。
     * 读完后预点单才被冻结或关闭的那一下拦不住，由下单时带锁的那次检查兜底。
     */
    void assertMutableNow(String entity, String store, String check);

    void invalidateShares(String entity, String store, String check, String actor, String reason);
}
