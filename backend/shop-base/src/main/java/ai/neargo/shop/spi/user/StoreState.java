package ai.neargo.shop.spi.user;

/**
 * 门店状态在响应里的统一形状（09-API设计 §0.4，TDD-门店状态三维拆分）。凡返回门店的接口都带这一块。
 *
 * @param lifecycle       PENDING_OPEN / ACTIVE / DISABLED / CLOSED（= mch_store.status）
 * @param businessState   OPEN / PAUSED
 * @param pauseReason     OPS / ENTITY_FROZEN；营业时为空
 * @param offline         运营强制下线（mch_store.offline_violation_no 非空）
 * @param planSuspended   套餐降级只读
 * @param acceptingOrders 读 mch_store.accepting_orders（生成列）
 */
public record StoreState(String lifecycle, String businessState, String pauseReason, boolean offline,
                         boolean planSuspended, boolean acceptingOrders) {

    /** 从一行门店的原始列拼出来；{@code acceptingOrders} 为空（库里还没算出来）时按同一定义在 Java 侧算 */
    public static StoreState of(String lifecycle, String businessState, String pauseReason,
                                String offlineViolationNo, Boolean planSuspended, Boolean acceptingOrders) {
        String life = lifecycle == null || lifecycle.isBlank() ? StoreAvailability.ACTIVE : lifecycle;
        String business = businessState == null || businessState.isBlank() ? StoreAvailability.OPEN : businessState;
        boolean offline = offlineViolationNo != null && !offlineViolationNo.isBlank();
        boolean plan = Boolean.TRUE.equals(planSuspended);
        boolean accepting = acceptingOrders != null ? acceptingOrders
                : StoreAvailability.acceptsOrders(life, business, offlineViolationNo, plan);
        return new StoreState(life, business, StoreAvailability.PAUSED.equals(business) ? pauseReason : null,
                offline, plan, accepting);
    }
}
