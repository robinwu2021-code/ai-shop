package ai.neargo.shop.trade.order;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.entity.OrdSubOrder;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class TransactedOrdersTest {

    /** 注解 SQL 与查询构造器写的是同一份名单 */
    @Test
    void sqlAndQueryUseTheSameStatuses() {
        String list = TransactedOrders.SQL_SCRIPT.replaceAll(".*IN \\(([^)]*)\\).*", "$1").replace("'", "");
        assertThat(Arrays.asList(list.split(","))).containsExactlyInAnyOrderElementsOf(OrdSubOrder.TRANSACTED);
        assertThat(TransactedOrders.SQL_SCRIPT).endsWith("o.order_kind &lt;&gt; '" + OrdSubOrder.DINE_BATCH + "'");
    }
}
