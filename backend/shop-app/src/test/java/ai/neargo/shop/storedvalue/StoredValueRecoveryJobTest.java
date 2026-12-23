package ai.neargo.shop.storedvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobStatus;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.storedvalue.job.StoredValueRecoveryJob;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.Recovered;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StoredValueRecoveryJobTest {

    @Test
    void reports_failed_when_stuck_over_ten_minutes() {
        assertThat(run(new Recovered(2, 1, 0), new Recovered(1, 1, 0))).as("还在 10 分钟内").isEqualTo(JobStatus.SUCCESS);
        assertThat(run(new Recovered(0, 1, 1), new Recovered(0, 0, 0))).isEqualTo(JobStatus.FAILED);
        assertThat(run(new Recovered(0, 0, 0), new Recovered(0, 1, 1))).isEqualTo(JobStatus.FAILED);
    }

    private static JobStatus run(Recovered recharge, Recovered payment) {
        var recharges = mock(StoredValueRechargeService.class);
        var payments = mock(StoredValuePaymentService.class);
        when(recharges.recover(anyInt())).thenReturn(recharge);
        when(payments.recover(anyInt())).thenReturn(payment);
        return new StoredValueRecoveryJob(recharges, payments).run(new JobInvocation("r", TriggerType.CRON, null,
                Map.of())).status();
    }
}
