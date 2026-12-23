package ai.neargo.shop.product.policy;

/**
 * 门店销售目录 {@code prd_store_catalog.stage} 的取值（生成实体不带常量，集中在这里）。
 *
 * <p>零售目录每次发布插入一行新版本，写的都是 {@link #PUBLISHED}。餐牌发布时，原来那行改成 {@link #PREVIOUS}；
 * 餐牌草稿的 DRAFT 在端口 {@code StoreMenuPort} 上。
 */
public final class StoreCatalogStages {

    /** 已发布 */
    public static final String PUBLISHED = "PUBLISHED";

    /** 上一版：每个餐牌只留一行 */
    public static final String PREVIOUS = "PREVIOUS";

    private StoreCatalogStages() {
    }
}
