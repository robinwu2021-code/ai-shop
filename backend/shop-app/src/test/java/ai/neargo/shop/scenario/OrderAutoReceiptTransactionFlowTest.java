package ai.neargo.shop.scenario;

import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.support.OrderReceiptFixture;
import ai.neargo.shop.spi.trade.SettleSourcePort;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.job.OrderAutoReceiptJob;
import ai.neargo.shop.trade.order.machine.aftersale.AfterSaleStatus;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.service.OrderShippingService;
import ai.neargo.shop.trade.service.OrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;

/** Job真实三参入口：一单流水失败应整单回滚，其他到期单仍独立完成。 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:auto-receipt-tx;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class OrderAutoReceiptTransactionFlowTest {

    @Autowired
    private OrderService orders;
    @Autowired
    private JobSupport jobs;
    @Autowired
    private OrderShippingService shipping;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SettleSourcePort settleSource;
    @MockitoSpyBean
    private OrderStatusLogMapper logs;
    @Autowired
    @Qualifier("transactionManager")
    private PlatformTransactionManager transactions;

    @Test
    void waitReceiptAfterSaleStillCompletesAndRemindsMerchant() {
        String no = insertDueOrder();
        String as = "AS-" + UUID.randomUUID();
        jdbc.update("insert into ord_after_sale (after_sale_no, store_order_no, pay_group_no, user_no, entity_no, "
                + "type, status, reason, refund_minor, tenant_no, created_at, updated_at) "
                + "values (?, ?, ?, 'U-AUTO', 'M0001', 'REFUND_ONLY', 'WAIT_RECEIPT', 'NOT_WANTED', 1000, 'MAIN', now(), now())",
                as, no, "P-" + no);
        jdbc.update("update ord_store_order set open_after_sale_no = ? where store_order_no = ?", as, no);
        new OrderAutoReceiptJob(orders, jobs, 15, 0).run(null);
        assertThat(status(no)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from ord_status_log where aggregate_no = ? "
                + "and event = 'REMIND_SIGNED_CONFIRM_REFUND'", Integer.class, as)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select status from ord_after_sale where after_sale_no = ?",
                String.class, as)).isEqualTo("WAIT_RECEIPT");
        assertThat(settleSource.settleReadiness(java.util.List.of(no))).singleElement()
                .satisfies(readiness -> assertThat(readiness.afterSaleOpen())
                        .as("在途仅退款待确认时，不得把订单视为可结算")
                        .isTrue());
    }

    /** 只有已退款、已驳回、已关闭才算售后结束；其余状态（含协商中、待线下退款）结算都要等 */
    @ParameterizedTest
    @EnumSource(AfterSaleStatus.class)
    void settlementWaitsForEveryAfterSaleThatHasNotEnded(AfterSaleStatus status) {
        String no = insertDueOrder();
        new OrderAutoReceiptJob(orders, jobs, 15, 0).run(null);
        jdbc.update("insert into ord_after_sale (after_sale_no, store_order_no, pay_group_no, user_no, entity_no, "
                + "type, status, reason, refund_minor, tenant_no, created_at, updated_at) "
                + "values (?, ?, ?, 'U-AUTO', 'M0001', 'REFUND_ONLY', ?, 'NOT_WANTED', 1000, 'MAIN', now(), now())",
                "AS-" + UUID.randomUUID(), no, "P-" + no, status.name());
        assertThat(settleSource.settleReadiness(java.util.List.of(no))).singleElement()
                .satisfies(r -> assertThat(r.afterSaleOpen()).isEqualTo(!AfterSaleStatus.ENDED.contains(status.name())));
    }

    @Test
    void unrecognizedOccupiedSlotDoesNotComplete() {
        String no = insertDueOrder();
        jdbc.update("update ord_store_order set open_after_sale_no = 'AS-IN-FLIGHT' where store_order_no = ?", no);
        new OrderAutoReceiptJob(orders, jobs, 15, 0).run(null);
        assertThat(status(no)).isEqualTo("FULFILLING");
    }

    @Test
    void outerTransactionCannotUndoIndividualReceipts() {
        String no = insertDueOrder();
        new TransactionTemplate(transactions).executeWithoutResult(outer -> {
            new OrderAutoReceiptJob(orders, jobs, 15, 0).run(null);
            outer.setRollbackOnly();
        });
        assertThat(status(no)).as("每单完成不能并入扫描调用者的事务").isEqualTo("COMPLETED");
    }

    @Test
    void logFailureRollsBackOneOrderAndContinuesOther() {
        String bad = insertDueOrder();
        String good = insertDueOrder();
        doThrow(new IllegalStateException("injected receipt log failure"))
                .when(logs).insert(argThat((OrdStatusLog row) -> bad.equals(row.getSubOrderNo())
                        && "RECEIPT_AUTO_CONFIRMED".equals(row.getEvent())));

        var result = new java.util.concurrent.atomic.AtomicReference<ai.neargo.job.api.JobResult>();
        Throwable failure = catchThrowable(() -> result.set(new OrderAutoReceiptJob(orders, jobs, 15, 0).run(null)));

        assertThat(status(bad)).as("状态与流水必须在同一单事务中回滚").isEqualTo("FULFILLING");
        assertThat(jdbc.queryForObject("select completed_at from ord_store_order where store_order_no = ?",
                Long.class, bad)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from ord_status_log where sub_order_no = ? "
                + "and event = 'RECEIPT_AUTO_CONFIRMED'", Integer.class, bad)).isZero();
        assertThat(failure).as("单笔失败不得中断整轮扫描").isNull();
        assertThat(result.get().status()).as("有一单没确认成").isEqualTo(ai.neargo.job.api.JobStatus.FAILED);
        assertThat(result.get().detail()).contains("1 笔没确认成");
        assertThat(status(good)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select completed_at from ord_store_order where store_order_no = ?",
                Long.class, good)).isPositive();
    }

    private String insertDueOrder() {
        String no = OrderReceiptFixture.seed(jdbc, "U-AUTO");
        OrderReceiptFixture.ship(shipping, no);
        OrderReceiptFixture.due(jdbc, no, System.currentTimeMillis() - 20L * 86_400_000L);
        return no;
    }

    private String status(String no) {
        return jdbc.queryForObject("select status from ord_store_order where store_order_no = ?", String.class, no);
    }
}
