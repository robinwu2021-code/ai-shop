package ai.neargo.shop.promotion.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobStatus;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.promotion.service.TimesCardIssueService;
import ai.neargo.shop.promotion.service.TimesCardIssueService.Reissued;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TimesCardReissueJobTest {

    private final TimesCardIssueService cards = mock(TimesCardIssueService.class);
    private final TimesCardReissueJob job = new TimesCardReissueJob(cards);

    @Test
    @DisplayName("声明默认停用，任务名对得上，可以手动跑")
    void declarationIsStoppedByDefault() {
        var declaration = job.timesCardReissueDeclaration();
        assertThat(declaration.handlerName()).isEqualTo(job.name()).isEqualTo("times-card-reissue");
        assertThat(declaration.enabled()).isFalse();
    }

    @Test
    @DisplayName("默认往回看 7 天，手动可以给大；刚付清 5 分钟内的留给事件")
    void windowFollowsTheParameter() {
        assertThat(window(Map.of())).isEqualTo(Duration.ofDays(7).minusMinutes(5));
        assertThat(window(Map.of("days", "30"))).isEqualTo(Duration.ofDays(30).minusMinutes(5));
    }

    @Test
    void failuresAreReported() {
        when(cards.reissue(any(), any(), anyInt())).thenReturn(new Reissued(3, 1));
        var result = job.run(invocation(Map.of()));
        assertThat(result.status()).isEqualTo(JobStatus.FAILED);
        assertThat(result.detail()).contains("3").contains("1");
    }

    private Duration window(Map<String, String> params) {
        org.mockito.Mockito.reset(cards);
        when(cards.reissue(any(), any(), anyInt())).thenReturn(new Reissued(0, 0));
        assertThat(job.run(invocation(params)).status()).isEqualTo(JobStatus.SUCCESS);
        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(cards).reissue(from.capture(), to.capture(), anyInt());
        return Duration.between(from.getValue(), to.getValue());
    }

    private static JobInvocation invocation(Map<String, String> params) {
        return new JobInvocation("r", TriggerType.MANUAL, null, params);
    }
}
