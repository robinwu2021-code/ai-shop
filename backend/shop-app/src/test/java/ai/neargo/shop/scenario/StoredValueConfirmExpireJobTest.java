package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobStatus;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.storedvalue.job.StoredValueConfirmExpireJob;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StoredValueConfirmExpireJobTest extends StoredValueOrderScenario {

    @Test
    void expires_pending_and_leaves_held_to_recovery() {
        String order = sale(1000);
        String waiting = pay(order, 1000).paymentNo(), held = pay(sale(2000), 2000).paymentNo();
        String fresh = pay(sale(500), 500).paymentNo();
        db.update("UPDATE ent_use_intent SET status='HELD' WHERE operation_no=?", held);
        for (String no : new String[] {waiting, held}) {
            db.update("UPDATE ord_terminal_payment SET expire_at=TIMESTAMP '2026-01-01 00:00:00' WHERE attempt_no=?",
                    no);
            db.update("UPDATE ent_use_intent SET expires_at=TIMESTAMP '2026-01-01 00:00:00' WHERE operation_no=?",
                    no);
        }

        var result = new StoredValueConfirmExpireJob(payments).run(new JobInvocation("r", TriggerType.CRON, null,
                Map.of()));

        assertThat(result.status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(attemptStatus(waiting)).isEqualTo("EXPIRED");
        assertThat(intentStatus(waiting)).isEqualTo("RELEASED");
        assertThat(attemptStatus(held)).isEqualTo("EXPIRED");
        assertThat(intentStatus(held)).isEqualTo("HELD");
        assertThat(attemptStatus(fresh)).isEqualTo("PENDING");
        // 订单放开了，可以换别的方式收
        cash(order, 1000);
        assertThat(orderStatus(order)).isNotEqualTo("WAIT_PAY");
    }
}
