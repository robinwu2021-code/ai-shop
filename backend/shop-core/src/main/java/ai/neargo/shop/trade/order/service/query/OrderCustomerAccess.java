package ai.neargo.shop.trade.order.service.query;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.policy.CurrentBuyerPolicy;

import org.springframework.stereotype.Component;

/** 顾客能读哪些订单：只有下单账号是自己的。散客单在顾客端不可见。 */
@Component
public class OrderCustomerAccess {
    private final CurrentBuyerPolicy access;

    public OrderCustomerAccess(CurrentBuyerPolicy access) {
        this.access = access;
    }

    /** 核对当前登录的顾客，得到读取范围；要在交易事务之外调用。 */
    public CustomerReadScope currentReadScope() {
        return new CustomerReadScope(access.requireCurrentBuyer());
    }

    /** 不是本人的单一律报不存在，不透露单据是否存在。 */
    public void requireReadable(OrdOrder order, CustomerReadScope scope) {
        if (order == null
                || scope == null
                || !"MAIN".equals(order.getTenantNo())
                || !"USER".equals(order.getCustomerKind())
                || order.getGuestNo() != null
                || !scope.userNo().equals(order.getUserNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }
}
