package ai.neargo.shop.scenario;

import ai.neargo.shop.spi.trade.RefundSplitBackPort;
import ai.neargo.shop.pay.service.RefundSplitBackService;
import org.junit.jupiter.api.Test;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.refund.service.CanonicalRefundExecutionJournal;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class RetailRefundManualQueueFlowTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired CanonicalRefundExecutionJournal journal;
    @Autowired RefundSplitBackPort queue;
    @Autowired RefundSplitBackService finance;

    @Test
    void approvedCashRefundWithUnconfirmedReversalIsVisibleWithoutArbitrationLiability() {
        String pending = seed(true);
        String waitingForReturn = seed(false);
        var rows = queue.pendingSplitBacks();
        assertThat(rows.stream().map(RefundSplitBackPort.PendingBack::afterSaleNo))
                .contains(pending).doesNotContain(waitingForReturn);
        var row = rows.stream().filter(r -> r.afterSaleNo().equals(pending)).findFirst().orElseThrow();
        assertThat(row.refundExecution().errorCode()).isEqualTo("REVERSE_UNCONFIRMED");
        assertThat(row.splitReversed()).isFalse();
        var actual = finance.pending().stream().filter(r -> r.afterSaleNo().equals(pending)).findFirst().orElseThrow();
        assertThat(actual.status()).isEqualTo("REFUNDING");
        assertThat(actual.refundExecution().executionNo()).isEqualTo("RF-" + pending);
    }

    private String seed(boolean execution) {
        String no = "RMQ" + UUID.randomUUID().toString().replace("-", "").substring(0, 26);
        jdbc.update("INSERT INTO ord_after_sale(after_sale_no,sub_order_no,order_no,user_no,entity_no,type,status,"
                + "refund_minor,reason,created_at,updated_at) VALUES "
                + "(?,?,?,'BUYER','M0001','RETURN_REFUND','REFUNDING',"
                + "1000,'received and approved',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", no, "S-" + no, "O-" + no);
        if (execution) {
            var row = new OrdRefundExecution();
            row.setExecutionNo("RF-" + no);
            row.setAfterSaleNo(no);
            row.setSubOrderNo("S-" + no);
            row.setOrderNo("O-" + no);
            row.setTenantNo("MAIN");
            row.setOriginPaymentNo("P-" + no);
            row.setAmountMinor(1000L);
            row.setCurrency("CNY");
            row.setStatus(OrdRefundExecution.UNKNOWN);
            row.setPhase(OrdRefundExecution.REVERSAL);
            row.setErrorCode("REVERSE_UNCONFIRMED");
            row.setResourceStatus(OrdRefundExecution.PENDING);
            row.setPlanJson("{}");
            row.setStockNeedsJson("[]");
            row.setNextAttemptAt(0L);
            journal.insert(row);
        }
        return no;
    }
}
