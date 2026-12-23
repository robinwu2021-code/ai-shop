package ai.neargo.shop.product.policy;

/** 库存锁行（{@code prd_stock_lock.status}）的状态取值，以及主体池的店号（生成实体不带常量，集中在这里）。 */
public final class StockLockStates {

    public static final String LOCKED = "LOCKED";
    public static final String RELEASED = "RELEASED";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String ALLOCATED = "ALLOCATED";

    /** 主体池（不分店的那一档库存）在 {@code prd_store_sku.store_no} 上存空串：MySQL 上唯一键也不为空 */
    public static final String ENTITY_POOL = "";

    /** {@code prd_stock_lock.lock_type}：占的是门店可售量（限量额度见 {@link SaleRestrictions#LOCK_TYPE}） */
    public static final String SELLABLE = "SELLABLE";

    private StockLockStates() {
    }
}
