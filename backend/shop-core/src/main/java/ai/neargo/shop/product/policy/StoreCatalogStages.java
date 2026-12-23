package ai.neargo.shop.product.policy;

/**
 * 门店销售目录 {@code prd_store_catalog.stage} 的取值（生成实体不带常量，集中在这里）。
 *
 * <p>每次发布插入一行新版本，写的都是 {@link #PUBLISHED}。设计注释里还有 DRAFT、PREVIOUS 两档，
 * 代码没有写入也没有读取；用到时先加在这里，不要在服务里写字面量。
 */
public final class StoreCatalogStages {

    /** 已发布 */
    public static final String PUBLISHED = "PUBLISHED";

    private StoreCatalogStages() {
    }
}
