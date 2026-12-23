package ai.neargo.shop.product.port.industry;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.StationRouteSqlMapper;
import ai.neargo.shop.spi.product.industry.StationRoutePort;
import ai.neargo.shop.store.entity.PrdFulfillmentRequirement;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 工位路由用交付要求的 STATION 类型；revision_no 存路由版本，撤下的行逻辑删除后仍参与版本计算。 */
@Component
public class StationRoutePortImpl implements StationRoutePort {
    private static final String TENANT = "MAIN";
    private static final String STATION = "STATION";

    private final StationRouteSqlMapper routes;

    public StationRoutePortImpl(StationRouteSqlMapper routes) {
        this.routes = routes;
    }

    @Override
    public List<Route> routesOfSku(String entityNo, String storeNo, String skuNo, boolean lock) {
        return rows(entityNo, storeNo, skuNo, lock).stream().map(StationRoutePortImpl::route).toList();
    }

    @Override
    public List<Route> routesOfGoods(String entityNo, String storeNo, Collection<String> goodsNos) {
        if (goodsNos.isEmpty()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> routes.ofGoods(entityNo, storeNo, goodsNos)).stream()
                .map(StationRoutePortImpl::route).toList();
    }

    @Override
    public List<Route> routesOfStation(String entityNo, String storeNo, String stationNo) {
        return DataScopeContext.executeWithoutScope(() -> routes.ofStation(entityNo, storeNo, stationNo)).stream()
                .map(StationRoutePortImpl::route).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void replace(String entityNo, String storeNo, String goodsNo, String skuNo, long routeVersion,
            Collection<Route> active) {
        int revision = Math.toIntExact(routeVersion);
        var rows = rows(entityNo, storeNo, skuNo, true);
        for (var row : rows) {
            boolean keep = active.stream().anyMatch(target -> same(row, target));
            DataScopeContext.executeWithoutScope(() -> routes.retain(row.getId(), revision, keep ? 0 : 1));
        }
        for (var target : active) {
            if (rows.stream().noneMatch(row -> same(row, target))) {
                var row = new PrdFulfillmentRequirement();
                row.setTenantNo(TENANT);
                row.setEntityNo(entityNo);
                row.setStoreNo(storeNo);
                row.setGoodsNo(goodsNo);
                row.setSkuNo(skuNo);
                row.setRequirementNo(BizKey.next(BizKey.FULFILLMENT_REQUIREMENT));
                row.setRequirementType(STATION);
                row.setStationNo(target.stationNo());
                row.setTaskRole(target.taskRole());
                row.setRevisionNo(revision);
                row.setQty(1);
                routes.insert(row);
            }
        }
    }

    private List<PrdFulfillmentRequirement> rows(String entityNo, String storeNo, String skuNo, boolean lock) {
        return DataScopeContext.executeWithoutScope(() -> lock ? routes.lockOfSku(entityNo, storeNo, skuNo)
                : routes.ofSku(entityNo, storeNo, skuNo));
    }

    private static boolean same(PrdFulfillmentRequirement row, Route route) {
        return row.getStationNo().equals(route.stationNo()) && row.getTaskRole().equals(route.taskRole());
    }

    private static Route route(PrdFulfillmentRequirement row) {
        return new Route(row.getSkuNo(), row.getStationNo(), row.getTaskRole(), row.getRevisionNo(),
                Integer.valueOf(0).equals(row.getDeleted()));
    }
}
