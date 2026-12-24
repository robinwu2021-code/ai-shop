package ai.neargo.shop.product.policy;

/**
 * 平台类目 {@code prd_category.status} 的取值（生成实体不带常量，集中在这里）。
 *
 * <p>停用一个类目写的是 {@link #ARCHIVED}，不是设计注释里的 DISABLED；读类目的地方一律只认 {@link #ACTIVE}。
 */
public final class CategoryStates {

    /** 启用 */
    public static final String ACTIVE = "ACTIVE";
    /** 已归档（运营停用） */
    public static final String ARCHIVED = "ARCHIVED";

    private CategoryStates() {
    }
}
