package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.support.RefundExecutions;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.refund.service.CanonicalRefundExecutionJournal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 结账侧「这张子单还有没有退款在办」只认设计表：现金退款执行在 {@code ord_refund_obligation}（kind=CASH），
 * 旧表 {@code ord_refund_execution} 不再写（TDD-交易域旧库配置清理 C2）。读旧表会把在办的退款看成没有。
 */
@SpringBootTest
@ActiveProfiles("test")
class CanonicalRefundWorkFlowTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired CanonicalRefundExecutionJournal journal;

    @Test
    void cashExecutionInTheDesignTableIsOpenRefundWorkUntilItsResourcesAreDone() {
        String as = "RW" + UUID.randomUUID().toString().replace("-", "").substring(0, 27);
        String sub = "S-" + as;
        var row = new OrdRefundExecution();
        row.setExecutionNo("RF-" + as);
        row.setAfterSaleNo(as);
        row.setSubOrderNo(sub);
        row.setOrderNo("O-" + as);
        row.setTenantNo("MAIN");
        row.setOriginPaymentNo("P-" + as);
        row.setAmountMinor(100L);
        row.setCurrency("CNY");
        row.setStatus(OrdRefundExecution.PROCESSING);
        row.setPhase(OrdRefundExecution.CASH);
        row.setResourceStatus(OrdRefundExecution.PENDING);
        row.setPlanJson("{}");
        row.setStockNeedsJson("[]");
        row.setNextAttemptAt(0L);
        journal.insert(row);

        assertThat(journal.read("RF-" + as, false))
                .extracting(OrdRefundExecution::getSubOrderNo, OrdRefundExecution::getStatus,
                        OrdRefundExecution::getResourceStatus)
                .containsExactly(sub, "PROCESSING", "PENDING");

        new RefundExecutions(jdbc).set(as, Map.of("status", "SUCCEEDED", "payment_no", "RP-" + as,
                "succeeded_at", 1L, "resource_status", "DONE", "closure_status", "DONE"));
        assertThat(journal.read("RF-" + as, false))
                .extracting(OrdRefundExecution::getSubOrderNo, OrdRefundExecution::getStatus,
                        OrdRefundExecution::getResourceStatus)
                .containsExactly(sub, "SUCCEEDED", "DONE");
    }
}
