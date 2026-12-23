package ai.neargo.shop.beauty.dto;

/**
 * 随服务单买的一样商品（TDD-美业随单买商品）。名称、价格看零售商品资料，成交价看零售订单。
 *
 * @param state {@link #UNBILLED}、{@link #UNPAID}、{@link #PAID}、{@link #REFUNDED}；部分退款仍是 {@code PAID}
 */
public record WorkOrderGoodsVO(String skuNo, int quantity, String state) {
    /** 还没出账，下一次送审会带上。 */
    public static final String UNBILLED = "UNBILLED";
    /** 出了账，还没付清。 */
    public static final String UNPAID = "UNPAID";
    public static final String PAID = "PAID";
    /** 那张单全额退款。 */
    public static final String REFUNDED = "REFUNDED";

    /** 还欠着钱：没出账，或出了账没付清。 */
    public boolean owed() {
        return UNBILLED.equals(state) || UNPAID.equals(state);
    }
}
