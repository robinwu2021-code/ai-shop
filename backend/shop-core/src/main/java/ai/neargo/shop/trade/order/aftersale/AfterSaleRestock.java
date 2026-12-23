package ai.neargo.shop.trade.order.aftersale;

import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import java.util.List;

/** 售后退款要不要归还库存、还哪几件。建退款时定下，之后订单状态再变也不改。 */
public final class AfterSaleRestock {

    private static final Integer LIFECYCLE_V2 = 2;

    private AfterSaleRestock() {
    }

    /** 没发货的都还；发了货的只有退回来且允许上架才还。库存流程第二版收退货时已经入库，不在这里再还一次 */
    public static boolean required(OrdAfterSale afterSale, OrdSubOrder order, List<OrdItem> items) {
        boolean shipped = !OrdSubOrder.WAIT_FULFILL.equals(order.getStatus())
                || items.stream().anyMatch(i -> i.getShippedQty() != null && i.getShippedQty() > 0);
        boolean returned = OrdAfterSale.RETURN_REFUND.equals(afterSale.getType())
                && afterSale.getReturnReceivedAt() != null && Boolean.TRUE.equals(afterSale.getRestockApproved());
        return !shipped || returned && !LIFECYCLE_V2.equals(order.getInventoryLifecycleVersion());
    }

    public static List<SkuQty> needs(OrdSubOrder order, List<OrdItem> items, RefundPlan plan) {
        return plan.lines().stream().map(line -> {
            var item = items.stream().filter(i -> i.getId() == line.itemId()).findFirst().orElseThrow();
            return new SkuQty(item.getSkuNo(), line.qty(),
                    item.getSupplyStoreNo() == null ? order.getStoreNo() : item.getSupplyStoreNo());
        }).toList();
    }
}
