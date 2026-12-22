package ai.neargo.shop.promotion.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.service.CouponExpiryReminderService;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CouponExpiryReminderJobTest {

    private final CouponExpiryReminderService reminders = mock(CouponExpiryReminderService.class);
    private final PromotionFeatureProperties features = new PromotionFeatureProperties();
    private final CouponExpiryReminderJob job = new CouponExpiryReminderJob(reminders, features);

    @Test
    @DisplayName("默认关闭：任务照常返回成功，但一条都不发")
    void closedByDefault() {
        assertThat(features.getCouponExpiryReminder().getDaysBefore()).isEqualTo(List.of(3));
        assertThat(job.run(null).status()).isEqualTo(JobStatus.SUCCESS);
        verifyNoInteractions(reminders);
    }

    @Test
    void openedByConfiguration() {
        features.getCouponExpiryReminder().setEnabled(true);
        when(reminders.remind(any())).thenReturn(2);
        assertThat(job.run(null).detail()).contains("2");
        verify(reminders).remind(any());
    }

    @Test
    void declarationMatchesTheHandler() {
        assertThat(job.couponExpiryReminderDeclaration().handlerName()).isEqualTo(job.name());
    }
}
