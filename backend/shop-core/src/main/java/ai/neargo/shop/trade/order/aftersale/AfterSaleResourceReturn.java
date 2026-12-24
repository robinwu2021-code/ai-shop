package ai.neargo.shop.trade.order.aftersale;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.service.impl.StoreOrderGate;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 售后退成之后归还库存与券。两种执行（{@code RF-} 与统一退款单）共用。
 *
 * <p>在调用方的事务里做，做没做过由调用方记：同一次归还不能调两遍。
 */
@Component
public class AfterSaleResourceReturn {

    private static final Integer LIFECYCLE_V2 = 2;

    private final StockPort stock;
    private final StoreOrderMapper orders;
    private final ObjectProvider<OrderBenefitPort> benefits;
    private final ObjectProvider<PlatformSwitchPort> switches;
    private final String authority;

    public AfterSaleResourceReturn(StockPort stock, StoreOrderMapper orders, ObjectProvider<OrderBenefitPort> benefits,
            ObjectProvider<PlatformSwitchPort> switches,
            @Value("${shop.inventory.stock-authority:PLATFORM}") String authority) {
        this.stock = stock;
        this.orders = orders;
        this.benefits = benefits;
        this.switches = switches;
        this.authority = authority;
    }

    /**
     * @param purposeNo      这次归还的编号，库存那边按它认重
     * @param stockAuthority 下单时库存归谁管；与现在不同就不能还，抛错留人工
     */
    public record Goods(String purposeNo, String payGroupNo, String storeOrderNo, String stockAuthority,
            List<StockPort.SkuQty> needs, List<StockPort.SkuQty> releaseTargets) {
    }

    /** @return 假 = 库存那边还没做完，之后再来 */
    public boolean restoreStock(Goods goods) {
        if (!Objects.equals(goods.stockAuthority(), authority)) {
            throw new IllegalStateException("STOCK_SOURCE_AUTHORITY_MISMATCH");
        }
        OrdSubOrder order = DataScopeContext.executeWithoutScope(() -> orders.selectOne(
                Wrappers.<OrdSubOrder>lambdaQuery()
                        .eq(OrdSubOrder::getStoreOrderNo, goods.storeOrderNo()).last("LIMIT 1")));
        if (order == null) {
            throw new IllegalStateException("ORIGINAL_REFUND_CHILD_REQUIRED");
        }
        // 第二版只释放没出库的占用；钱退完订单已是已退款，所以认当初定下的件数，不看现在的状态
        if (LIFECYCLE_V2.equals(order.getInventoryLifecycleVersion())) {
            if (goods.releaseTargets().isEmpty()) {
                stock.releaseAllocated(order.getStoreOrderNo(), order.getPayGroupNo());
            } else {
                stock.releaseAllocatedTo(order.getStoreOrderNo(), order.getPayGroupNo(), goods.releaseTargets());
            }
            return true;
        }
        return stock.restoreOriginal(goods.purposeNo(), goods.payGroupNo(), goods.storeOrderNo(), goods.needs())
                == StockPort.RestoreResult.COMPLETED;
    }

    /** 合并付款里的每张订单都退完或取消了，才退券 */
    public void returnCouponsIfGroupClosed(String payGroupNo) {
        List<OrdSubOrder> siblings = DataScopeContext.executeWithoutScope(() -> orders.selectList(
                Wrappers.<OrdSubOrder>lambdaQuery().eq(OrdSubOrder::getPayGroupNo, payGroupNo)));
        if (siblings.isEmpty() || !siblings.stream().allMatch(s -> OrdSubOrder.REFUNDED.equals(s.getStatus())
                || OrdSubOrder.CANCELLED.equals(s.getStatus()))) {
            return;
        }
        OrderBenefitPort benefit = benefits.getIfAvailable();
        PlatformSwitchPort flags = switches.getIfAvailable();
        if (benefit != null && (flags == null || flags.bool("refund.return-coupon", true))) {
            benefit.releaseCoupon(payGroupNo);
            // 行业先付单的券与活动名额占在门店订单号上
            siblings.stream().filter(StoreOrderGate::industryPrepay).map(OrdSubOrder::getStoreOrderNo)
                    .forEach(benefit::release);
        }
    }
}
