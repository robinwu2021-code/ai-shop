package ai.neargo.shop.trade.order;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.trade.IndustryRefundGuardPort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** 店员直接退门店订单的入口先过这里：行业单问一次行业，行业不让退就不受理 */
@Component
public class DirectRefundGuard {
    private final SubOrderMapper orders;
    private final ObjectProvider<IndustryRefundGuardPort> guards;

    public DirectRefundGuard(SubOrderMapper orders, ObjectProvider<IndustryRefundGuardPort> guards) {
        this.orders = orders;
        this.guards = guards;
    }

    /** 查不到的单不在这里报，交给退款自己回 */
    public void check(String entityNo, String storeNo, String storeOrderNo) {
        var order = DataScopeContext.executeWithoutScope(() -> orders.selectOne(new QueryWrapper<OrdSubOrder>()
                .select("caller").eq("tenant_no", "MAIN").eq("entity_no", entityNo).eq("store_no", storeNo)
                .eq("store_order_no", storeOrderNo)));
        if (order == null) return;
        guards.stream().filter(g -> g.caller().equals(order.getCaller())).findFirst()
                .flatMap(g -> g.refusal(entityNo, storeNo, storeOrderNo))
                .ifPresent(code -> {
                    throw BizException.of(code);
                });
    }
}
