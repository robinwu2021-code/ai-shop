package ai.neargo.shop.spi.product;

import java.util.List;

/** Public catalog projection of existing merchant/product authorities; never a reservation or payment permit. */
public interface ServiceCatalogFactsPort {
    /** Resolves a public store through the existing directory, without trusting a client-supplied entity. */
    Store store(String storeNo);
    /** Resolves a saleable service with its live store quote and display facts under the resolved owner. */
    Service service(String storeNo, String skuNo);
    /**
     * 本店此刻对外卖的全部服务规格：在售、已过审、没下架、售卖目录里没藏起来；价格与 {@link #service} 同一口径。
     * 门店不存在、停业或只读回 404。有没有发布服务定义由行业自己判。
     */
    StoreServices services(String storeNo);

    /** {@code publicPhone} 是店主填的对外电话，没填为空。 */
    record Store(String entityNo, String storeNo, String name, String logo, String status,
                 String openHours, String address, StoreSalesCatalogPort.Snapshot catalog, String publicPhone) { }
    /** Master revisions do not version store/campaign price overlays or promise an atomic quote. */
    record Service(Store store, String skuNo, String goodsNo, String title, String cover,
                   long priceMinor, int durationMin, Long goodsRevision, Long skuRevision, String spec) {
        /** Existing catalog readers remain compatible; booking requires observed master revisions. */
        public Service(Store store, String skuNo, String goodsNo, String title, String cover,
                long priceMinor, int durationMin) {
            this(store, skuNo, goodsNo, title, cover, priceMinor, durationMin, null, null, null);
        }
    }

    /** 门店与它在售的服务规格，按商品建立顺序。 */
    record StoreServices(Store store, List<ServiceItem> services) {
        public StoreServices { services = List.copyOf(services); }
    }

    /** 一个服务规格；{@code spec} 是规格名，没有规格时为空。 */
    record ServiceItem(String skuNo, String goodsNo, String title, String spec, String cover, long priceMinor) { }
}
