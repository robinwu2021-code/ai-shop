package ai.neargo.commerce.persistence;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.core.foundation.PendingPlanPayments;

import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/** Placed, still payable orders of one store; quotes and expired deadlines never count. */
public final class JdbcPendingPlanPayments implements PendingPlanPayments {
    private final JdbcTemplate jdbc;
    private final String sql;

    public JdbcPendingPlanPayments(DataSource ds, boolean mallDatabase) {
        this.jdbc = new JdbcTemplate(ds);
        this.sql =
                "SELECT EXISTS(SELECT 1 FROM mall_order WHERE tenant_no=? AND store_no=?"
                        + (mallDatabase ? " AND stage='ORDERED'" : "")
                        + " AND pay_status IN ('UNPAID','PAYING','PAYMENT_UNKNOWN') AND pay_deadline>?)";
    }

    @Override
    public boolean awaitingPayment(StoreRef store, long now) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(sql, Boolean.class, store.tenantNo(), store.storeNo(), now));
    }
}
