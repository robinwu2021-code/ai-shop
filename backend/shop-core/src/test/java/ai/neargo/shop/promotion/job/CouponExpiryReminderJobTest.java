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
import ai.neargo.shop.promotion.service.CouponExpiryReminderService.Progress;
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
        when(reminders.remind(any())).thenReturn(new Progress(2, 0, true));
        var result = job.run(null);
        assertThat(result.status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(result.detail()).contains("2").contains("下一轮");
        verify(reminders).remind(any());
    }

    @Test
    void failedBatchesAreReported() {
        features.getCouponExpiryReminder().setEnabled(true);
        when(reminders.remind(any())).thenReturn(new Progress(1, 1, false));
        assertThat(job.run(null).status()).isEqualTo(JobStatus.FAILED);
    }

    @Test
    @DisplayName("声明默认停用，台北每天 10 点（进程是 UTC）")
    void declarationIsStoppedByDefault() {
        var declaration = job.couponExpiryReminderDeclaration();
        assertThat(declaration.handlerName()).isEqualTo(job.name()).isEqualTo("coupon-expiry-reminder");
        assertThat(declaration.enabled()).isFalse();
        assertThat(declaration.defaultCron()).isEqualTo("0 0 10 * * *");
    }
}
