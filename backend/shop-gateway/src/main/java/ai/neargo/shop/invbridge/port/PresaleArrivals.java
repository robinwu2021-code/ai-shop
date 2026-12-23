package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.invbridge.ReservationHoldTtl;
import ai.neargo.shop.product.service.PresaleStockService;
import ai.neargo.shop.product.service.PresaleStockService.Waiting;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 预售的货入库之后，替等货的订单在进销存服务上占货（TDD-进销存为准时预售先入库再出库 §2.3）。
 *
 * <p>另起一个占用单号，挂同一个门店订单号：下单那一笔的行不能再改，而服务的出库与整单释放按门店订单号找行，两笔会一起处理。
 */
@Component
@ConditionalOnInventoryService
@ConditionalOnProperty(prefix = "shop.inventory", name = "stock-authority", havingValue = "INVENTORY")
public class PresaleArrivals {

    private static final Logger log = LoggerFactory.getLogger(PresaleArrivals.class);

    private final ServiceStockRoute route;
    private final PresaleStockService presale;
    private final InventoryProductPort products;
    private final ReservationHoldTtl holdTtl;

    public PresaleArrivals(InventoryClient client, PresaleStockService presale, InventoryProductPort products,
                           ReservationHoldTtl holdTtl, StoreLocations locations) {
        this.route = new ServiceStockRoute(client.reservations(), locations);
        this.presale = presale;
        this.products = products;
        this.holdTtl = holdTtl;
    }

    /** 这几件有货入库：先下单的先占，占到不够为止 */
    public void fill(Collection<String> skuNos) {
        fill(presale.waitingFor(skuNos));
    }

    /** 出库前再试一次这张门店订单 */
    void fillOrder(String fulfillmentRef) {
        fill(presale.waitingOf(fulfillmentRef));
    }

    private void fill(List<Waiting> waiting) {
        Set<String> blocked = new HashSet<>();
        for (Waiting row : waiting) {
            if (blocked.contains(row.skuNo())) {
                continue;   // 前一单都没占到，后下单的不能越过它
            }
            try {
                presale.receive(row, this::reserve);
            } catch (BizException e) {
                if (e.errorCode() == ErrorCode.INTERNAL_ERROR) {
                    throw e;   // 服务不可用：让调用方重来
                }
                blocked.add(row.skuNo());
                if (e.errorCode() != ErrorCode.STOCK_SHORT_ITEMS) {
                    log.error("[presale] 预售占货没成功 order={} sku={} qty={}", row.orderNo(), row.skuNo(),
                            row.qty(), e);
                }
            }
        }
    }

    private void reserve(Waiting row) {
        String merchant = products.entityOfSkus(List.of(row.skuNo())).get(row.skuNo());
        if (merchant == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        String ref = ref(row.orderNo(), row.skuNo());
        route.reserve(merchant, ref, List.of(new SkuQty(row.skuNo(), row.qty(), row.storeNo(),
                row.orderNo(), 2)), ReservationHoldTtl.secondsOf(holdTtl), 2);
        route.allocatePaidByRef(ref);
    }

    /** 占用单号由门店订单号与 SKU 定死：重试是同一笔，退货时也据此找回它 */
    static String ref(String fulfillmentRef, String skuNo) {
        return ServiceStockRoute.key("PS", fulfillmentRef, skuNo).replace(':', '-');
    }
}
