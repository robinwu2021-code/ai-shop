package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.service.EntitlementRecoveryScanService;
import ai.neargo.shop.trade.dto.EntitlementRecoveryWork.Kind;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 待处理充值的扫描经会员营销的服务取数：只要未完成的、按编号升序、按游标翻页，不串租户。 */
@SpringBootTest(properties = "spring.datasource.url="
        + "jdbc:h2:mem:recharge-pending-scan;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class RechargeIntentPendingScanTest {
    @Autowired EntitlementRecoveryScanService scans;
    @Autowired JdbcTemplate jdbc;

    @Test
    void onlyPendingRowsOfTheTenantAreReturnedInCursorOrder() {
        insert("MAIN", "1", "PENDING");
        insert("MAIN", "2", "CREDITED");
        insert("OTHER", "3", "PENDING");
        insert("MAIN", "4", "PENDING");
        insert("MAIN", "5", "PENDING");

        var first = scans.scan("MAIN", Kind.RECHARGE, 0, 2);
        assertThat(first.records()).extracting(work -> work.resourceNo()).containsExactly("SCAN-R1", "SCAN-R4");
        var next = scans.scan("MAIN", Kind.RECHARGE, first.nextId(), 2);
        assertThat(next.records()).extracting(work -> work.resourceNo()).containsExactly("SCAN-R5");
    }

    private void insert(String tenant, String no, String status) {
        jdbc.update("INSERT INTO pmt_recharge_intent(tenant_no,intent_no,recharge_no,entity_no,operator_no,"
                + "request_key_hash,payload_hash,status,plan_snapshot,created_at,updated_at,created_by,updated_by) "
                + "VALUES(?,?,?,'M1','U1',?,?,?,'{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'U1','U1')",
                tenant, "SCAN-I" + no, "SCAN-R" + no, no.repeat(64), "0".repeat(64), status);
    }
}
