package ai.neargo.shop.product.policy;

/** 标准品 {@code prd_standard_goods.status} 的取值（生成实体不带常量，集中在这里）：可引用 / 已归档。 */
public final class StandardGoodsStates {

    /** 可引用 */
    public static final String ACTIVE = "ACTIVE";
    /** 已归档 */
    public static final String ARCHIVED = "ARCHIVED";

    private StandardGoodsStates() {
    }
}
