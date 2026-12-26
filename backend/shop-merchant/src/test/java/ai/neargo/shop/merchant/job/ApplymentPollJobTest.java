package ai.neargo.shop.merchant.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.merchant.service.MerchantPaymentService;
import ai.neargo.shop.merchant.service.MerchantPaymentService.PollResult;
import org.junit.jupiter.api.Test;

class ApplymentPollJobTest {

    @Test
    void failsWhenAQueryFailedButNotWhileTheChannelIsStillReviewing() {
        var service = mock(MerchantPaymentService.class);
        var job = new ApplymentPollJob(service, mock(JobSupport.class));
        when(service.pollApplying(anyInt(), anyLong())).thenReturn(new PollResult(5, 1, 2, 1))
                .thenReturn(new PollResult(5, 1, 0, 1));

        var failed = job.run(null);
        assertThat(failed.status()).isEqualTo(JobStatus.FAILED);
        assertThat(failed.detail()).isEqualTo("查 5 / 出结果 1 / 失败 2 / 超期 1");
        assertThat(job.run(null).status()).as("还在审核的不算失败").isEqualTo(JobStatus.SUCCESS);
    }
}
