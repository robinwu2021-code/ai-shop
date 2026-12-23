package ai.neargo.shop.spi.product;

/**
 * 一个 SKU 在一家店的标价取自哪一层（TDD-取价顺序统一）。声明的先后就是取价的先后，前一层没有才看后一层。
 *
 * <p>名字随 {@link CatalogPriceSourcePort.Price#sourceKind()} 发给进程外的读方，改名就是改契约。
 */
public enum SkuPriceSource {
    /** 目录内售价：这家店此刻生效的门店目录里给这个 SKU 另标的价 */
    CATALOG_PRICE,
    /** 门店价：这家店给这个 SKU 单独定的价 */
    STORE_PRICE,
    /** SKU 默认价；默认价也没填时仍是这一层，价为空 */
    ENTITY_SKU;

    public boolean is(String kind) {
        return name().equals(kind);
    }

    public static boolean known(String kind) {
        return CATALOG_PRICE.is(kind) || STORE_PRICE.is(kind) || ENTITY_SKU.is(kind);
    }
}
