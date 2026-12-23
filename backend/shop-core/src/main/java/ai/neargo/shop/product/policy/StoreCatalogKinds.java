package ai.neargo.shop.product.policy;

/**
 * 门店销售目录 {@code prd_store_catalog} 的类型与启停取值（生成实体不带常量，集中在这里）。
 * 发布目录时这两列都不写，空等同于常规、启用。
 */
public final class StoreCatalogKinds {

    /** 类型：常规目录，全天有效。时段、季节、活动目录还没有代码读写 */
    public static final String TYPE_STANDARD = "STANDARD";

    /** 启停：启用 */
    public static final String STATUS_ENABLED = "ENABLED";

    private StoreCatalogKinds() {
    }
}
