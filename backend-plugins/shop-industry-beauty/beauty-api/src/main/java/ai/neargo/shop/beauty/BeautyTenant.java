package ai.neargo.shop.beauty;

/**
 * 美业写入与查询所用的租户号，全插件只在这里写一次（TDD-美业预约收口行业库 §2.11）。
 * SQL 里写 {@code '${@ai.neargo.shop.beauty.BeautyTenant@NO}'}。
 */
public final class BeautyTenant {
    public static final String NO = "MAIN";

    private BeautyTenant() {
    }
}
