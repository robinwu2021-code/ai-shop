package ai.neargo.shop.promotion.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.Dispatched;
import ai.neargo.shop.promotion.service.PlatformSubsidyService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PlatformSubsidyDispatchJobTest {

    private final PlatformSubsidyService subsidies = mock(PlatformSubsidyService.class);
    private final PromotionFeatureProperties features = new PromotionFeatureProperties();
    private final PlatformSubsidyDispatchJob job = new PlatformSubsidyDispatchJob(subsidies, features);

    @Test
    @DisplayName("★★★ 开关默认关闭：任务照常成功，但一条都不送")
    void closedByDefault() {
        assertThat(job.run(null).status()).isEqualTo(JobStatus.SUCCESS);
        verifyNoInteractions(subsidies);
    }

    @Test
    @DisplayName("打开后：全送成报成功，有没送成的报失败")
    void reportsFailures() {
        features.getPlatformSubsidySettlement().setEnabled(true);
        when(subsidies.dispatch(anyInt())).thenReturn(new Dispatched(3, 0), new Dispatched(1, 2));
        assertThat(job.run(null).status()).isEqualTo(JobStatus.SUCCESS);
        assertThat(job.run(null).status()).isEqualTo(JobStatus.FAILED);
    }

    @Test
    @DisplayName("声明默认停用")
    void declarationIsStoppedByDefault() {
        var declaration = job.platformSubsidyDispatchDeclaration();
        assertThat(declaration.handlerName()).isEqualTo(job.name());
        assertThat(declaration.enabled()).isFalse();
    }
}
