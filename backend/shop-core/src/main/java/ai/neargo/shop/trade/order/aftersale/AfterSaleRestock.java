package ai.neargo.shop.trade.order.aftersale;

import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 售后退款要不要归还库存、还哪几件。建退款时定下，之后订单状态再变也不改。 */
public final class AfterSaleRestock {

    private static final Integer LIFECYCLE_V2 = 2;

    private AfterSaleRestock() {
    }

    /** 付款后只占着、发货才出库的单（库存流程第二版） */
    static boolean holdsUntilShipped(OrdSubOrder order) {
        return LIFECYCLE_V2.equals(order.getInventoryLifecycleVersion());
    }

    /** 没发货的都还；发了货的只有退回来且允许上架才还。库存流程第二版收退货时已经入库，不在这里再还一次 */
    public static boolean required(OrdAfterSale afterSale, OrdSubOrder order, List<OrdItem> items) {
        boolean shipped = !OrdSubOrder.WAIT_FULFILL.equals(order.getStatus())
                || items.stream().anyMatch(i -> i.getShippedQty() != null && i.getShippedQty() > 0);
        boolean returned = OrdAfterSale.RETURN_REFUND.equals(afterSale.getType())
                && afterSale.getReturnReceivedAt() != null && Boolean.TRUE.equals(afterSale.getRestockApproved());
        return !shipped || returned && !holdsUntilShipped(order);
    }

    /**
     * 占着货没出库的单退一部分时，每个 SKU 累计放掉几件（含以前退过的）；同一 SKU 的几行合在一起。
     * 这次退完就全退完了的返回空：剩下的占用一次放掉。
     */
    public static List<SkuQty> releaseTargets(OrdSubOrder order, List<OrdItem> items, RefundPlan plan) {
        Map<Long, Integer> now = plan.lines().stream()
                .collect(Collectors.toMap(RefundLine::itemId, RefundLine::qty));
        Map<String, SkuQty> targets = new LinkedHashMap<>();
        boolean all = true;
        for (OrdItem item : items) {
            int before = item.getRefundedQty() == null ? 0 : item.getRefundedQty();
            int through = before + now.getOrDefault(item.getId(), 0);
            all &= through == item.getQty();
            if (through > 0 && item.getSkuNo() != null) {
                targets.merge(item.getSkuNo(), new SkuQty(item.getSkuNo(), through, supplyStore(order, item)),
                        (a, b) -> new SkuQty(a.skuNo(), a.qty() + b.qty(), a.storeNo()));
            }
        }
        return all ? List.of() : List.copyOf(targets.values());
    }

    private static String supplyStore(OrdSubOrder order, OrdItem item) {
        return item.getSupplyStoreNo() == null ? order.getStoreNo() : item.getSupplyStoreNo();
    }

    /** 要还回去的几件。{@code unsaleable} 是收货时记了不能再卖的订单行，不还 */
    public static List<SkuQty> needs(OrdSubOrder order, List<OrdItem> items, RefundPlan plan, Set<Long> unsaleable) {
        return plan.lines().stream().filter(line -> line.qty() > 0 && !unsaleable.contains(line.itemId())).map(line -> {
            var item = items.stream().filter(i -> i.getId() == line.itemId()).findFirst().orElseThrow();
            return new SkuQty(item.getSkuNo(), line.qty(), supplyStore(order, item));
        }).toList();
    }
}
