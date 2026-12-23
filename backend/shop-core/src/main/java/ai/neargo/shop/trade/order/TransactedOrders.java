package ai.neargo.shop.trade.order;

import ai.neargo.shop.trade.entity.OrdSubOrder;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import java.util.stream.Stream;

/**
 * 「算成交」的查询条件，只写在这里：状态在 {@link OrdSubOrder#TRANSACTED} 里，
 * 且不是后付点菜单（{@link OrdSubOrder#DINE_BATCH}，它的钱由结账单收，再算一次同一桌就算两遍）。
 */
public final class TransactedOrders {

    /** 注解 SQL 用的同一条件，订单表别名为 {@code o}；写在 {@code <script>} 里，所以不等号要转义 */
    public static final String SQL_SCRIPT = "o.status IN ('" + OrdSubOrder.WAIT_FULFILL + "','"
            + OrdSubOrder.FULFILLING + "','" + OrdSubOrder.COMPLETED + "','" + OrdSubOrder.REFUNDED + "')"
            + " AND o.order_kind &lt;&gt; '" + OrdSubOrder.DINE_BATCH + "'";

    private TransactedOrders() {
    }

    public static LambdaQueryWrapper<OrdSubOrder> where(LambdaQueryWrapper<OrdSubOrder> w) {
        return w.in(OrdSubOrder::getStatus, OrdSubOrder.TRANSACTED)
                .ne(OrdSubOrder::getOrderKind, OrdSubOrder.DINE_BATCH);
    }

    /** 成交的加上取消的：既要成交额又要取消数的地方用 */
    public static LambdaQueryWrapper<OrdSubOrder> whereOrCancelled(LambdaQueryWrapper<OrdSubOrder> w) {
        return w.in(OrdSubOrder::getStatus, Stream.concat(OrdSubOrder.TRANSACTED.stream(),
                        Stream.of(OrdSubOrder.CANCELLED)).toList())
                .ne(OrdSubOrder::getOrderKind, OrdSubOrder.DINE_BATCH);
    }
}
