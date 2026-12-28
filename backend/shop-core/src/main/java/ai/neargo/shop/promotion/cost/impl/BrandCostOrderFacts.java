package ai.neargo.shop.promotion.cost.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 从交易库读取品牌成本计算依据，成本规则、快照和账单仍由主库事务管理。 */
@Component
public class BrandCostOrderFacts {
    private final JdbcTemplate trade;

    public BrandCostOrderFacts(@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource source) {
        trade = new JdbcTemplate(source);
    }

    List<Map<String, Object>> activeItems(String tenant, String sub) {
        return trade.queryForList("SELECT id,qty,amount FROM ord_item WHERE tenant_no=? AND store_order_no=? "
                + "AND deleted=0 ORDER BY id", tenant, sub);
    }

    List<Map<String, Object>> originalItems(String tenant, String sub) {
        return trade.queryForList("SELECT id,qty FROM ord_item WHERE tenant_no=? AND store_order_no=?", tenant, sub);
    }

    List<Map<String, Object>> parent(String tenant, String sub, String entity, String store) {
        return trade.queryForList("SELECT COALESCE(pay_group_no,store_order_no) AS order_no FROM ord_store_order "
                + "WHERE tenant_no=? AND store_order_no=? AND entity_no=? AND store_no=?", tenant, sub, entity, store);
    }

    /** 柜台单无支付组，从门店单取币种与付款时间。 */
    List<Map<String, Object>> payment(String tenant, String order) {
        var grouped = trade.queryForList("SELECT currency,paid_at FROM ord_pay_group WHERE tenant_no=? AND pay_group_no=?",
                tenant, order);
        return grouped.isEmpty() ? trade.queryForList("SELECT currency,paid_at FROM ord_store_order WHERE tenant_no=? "
                + "AND store_order_no=? AND pay_group_no IS NULL", tenant, order) : grouped;
    }
}
