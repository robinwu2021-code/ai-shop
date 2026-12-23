package ai.neargo.shop.spi.product.industry;

import java.util.Collection;
import java.util.List;

/**
 * SKU 在门店的制作工位（存在 prd_fulfillment_requirement）。写方法必须在商品库事务里调用。
 */
public interface StationRoutePort {

    /** active=false 的行只为保住版本号，不参与派单。 */
    record Route(String skuNo, String stationNo, String taskRole, long routeVersion, boolean active) { }

    /** 一个 SKU 的全部路由，含已撤下的。 */
    List<Route> routesOfSku(String entityNo, String storeNo, String skuNo, boolean lock);

    /** 这批商品下各 SKU 的全部路由，含已撤下的；按商品编号查，走得到索引。 */
    List<Route> routesOfGoods(String entityNo, String storeNo, Collection<String> goodsNos);

    /** 指向一个工位的有效路由，按 SKU、任务升序。 */
    List<Route> routesOfStation(String entityNo, String storeNo, String stationNo);

    /** 整组写到 routeVersion：给出的为有效，原有而没给出的撤下。调用方先锁住并核对过版本。 */
    void replace(String entityNo, String storeNo, String goodsNo, String skuNo, long routeVersion,
            Collection<Route> active);
}
