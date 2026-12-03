package ai.neargo.shop.support;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.order.refund.service.BasicRefundExecutionService;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.WebApplicationContext;

/** A real database failure after the financial claim commits models interruption before local zero completion. */
public final class ZeroRefundCrashFixture {
    private final JdbcTemplate jdbc;
    private final BasicRefundExecutionService refunds;

    public ZeroRefundCrashFixture(WebApplicationContext context) {
        jdbc = context.getBean(JdbcTemplate.class);
        refunds = context.getBean(BasicRefundExecutionService.class);
    }

    public String applyWithInterruptedCompletion(BasicRefundFixture fixture,
                                                 BasicRefundFixture.Purchase purchase) throws Exception {
        assertThat(purchase.payNo()).matches("[A-Za-z0-9-]+");
        String constraint = "ck_zero_crash_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.execute("alter table stl_payment add constraint " + constraint + " check (order_no <> '"
                + purchase.payNo() + "' or direction <> 'REFUND' or amount_minor <> 0 or status <> 'SUCCESS')");
        String afterSale;
        try {
            afterSale=fixture.apply(purchase,"REFUND_ONLY");
        } finally {
            jdbc.execute("alter table stl_payment drop constraint " + constraint);
        }
        assertThat(jdbc.queryForObject("select status from stl_payment where order_no=? and direction='PAY'",
                String.class, purchase.payNo())).isEqualTo("SUCCESS");
        assertThat(executions().text(afterSale, "order_no")).isEqualTo(purchase.payNo());
        assertThat(jdbc.queryForObject("select count(*) from ord_refund_obligation e join stl_payment r"
                + " on r.refund_execution_no=e.execution_no join stl_payment p on p.payment_no=e.source_no"
                + " where e.kind='CASH' and e.after_sale_no=? and e.sub_order_no=? and e.amount_minor=0"
                + " and r.amount_minor=0 and r.status='PENDING' and r.succeeded_at is null"
                + " and r.origin_payment_no=p.payment_no and r.after_sale_no=e.after_sale_no"
                + " and r.sub_order_no=e.sub_order_no and r.user_no=p.user_no and r.pay_channel=p.pay_channel"
                + " and r.currency=e.currency and p.currency=e.currency and p.direction='PAY' and p.status='SUCCESS'",
                Integer.class, afterSale, purchase.subNo())).isOne();
        assertThat(executions().text(afterSale, "status")).isEqualTo("UNKNOWN");
        assertThat(jdbc.queryForObject("select status from ord_after_sale where after_sale_no=?",
                String.class, afterSale)).isEqualTo("REFUNDING");
        return afterSale;
    }

    public void recoverAndAssert(String afterSale, long quantity) {
        refunds.recover("RF-" + afterSale);
        refunds.recover("RF-" + afterSale);
        assertThat(jdbc.queryForObject("select status from ord_after_sale where after_sale_no=?",
                String.class, afterSale)).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("select count(*) from stl_payment where after_sale_no=?"
                + " and direction='REFUND' and status='SUCCESS' and amount_minor=0", Long.class, afterSale)).isOne();
        assertThat(jdbc.queryForObject("select sum(qty) from prd_stock_restore where purpose_no=?",
                Long.class, "RF-" + afterSale)).isEqualTo(quantity);
        assertThat(executions().text(afterSale, "resource_status")).isEqualTo("DONE");
    }

    private ai.neargo.shop.support.RefundExecutions executions() {
        return new ai.neargo.shop.support.RefundExecutions(jdbc);
    }
}
