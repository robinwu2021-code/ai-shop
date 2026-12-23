package ai.neargo.shop.trade.delivery;

/** 待交付单元 {@code ord_fulfillment_unit.state} 的取值，库里存枚举名。 */
public enum DeliveryUnitState {
    /** 没人动 */
    PENDING(false),
    /** 有人认领，正在做 */
    DOING(false),
    /** 已交付 */
    DONE(true),
    /** 退款或取消，不用交了 */
    VOIDED(true),
    /** 受阻。表上有这个取值，目前没有代码写它 */
    BLOCKED(false);

    private final boolean settled;

    DeliveryUnitState(boolean settled) {
        this.settled = settled;
    }

    /** 了结了没有：不管是交付了还是不用交了，都不会再有人来处理。 */
    public boolean settled() {
        return settled;
    }
}
