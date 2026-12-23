package ai.neargo.shop.trade.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.trade.service.IndustryFulfillmentService;
import ai.neargo.shop.trade.service.IndustryOrderAmendmentService;
import org.junit.jupiter.api.Test;

class IndustryNonPaymentRecoveryJobTest {
    private final IndustryFulfillmentService fulfillment = mock(IndustryFulfillmentService.class);
    private final IndustryOrderAmendmentService amendments = mock(IndustryOrderAmendmentService.class);
    private final IndustryNonPaymentRecoveryJob job =
            new IndustryNonPaymentRecoveryJob(fulfillment, amendments, mock(JobSupport.class));

    @Test
    void workerCanFindItByTheDeclaredName() {
        assertThat(job.industryNonPaymentRecoveryDeclaration().handlerName()).isEqualTo(job.name());
        when(fulfillment.recover(100)).thenReturn(2);
        when(amendments.recover(100)).thenReturn(1);
        var result = job.run(null);
        assertThat(result.status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(result.detail()).isEqualTo("履约补完 2 笔，改应收补完 1 笔");
    }

    @Test
    void oneSideFailingDoesNotStopTheOtherAndIsReported() {
        when(fulfillment.recover(100)).thenThrow(new IllegalStateException("inventory down"));
        when(amendments.recover(100)).thenReturn(3);
        var result = job.run(null);
        assertThat(result.status()).isEqualTo(JobStatus.FAILED);
        assertThat(result.detail()).isEqualTo("履约补完 没跑成，改应收补完 3 笔");
    }
}
