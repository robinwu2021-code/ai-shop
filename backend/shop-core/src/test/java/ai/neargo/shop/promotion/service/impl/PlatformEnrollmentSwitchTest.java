package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.dto.PlatformVOs.EnrollCommand;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.EnrollmentMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PlatformEnrollmentSwitchTest {

    @Test
    @DisplayName("★★★ 默认不开放：报名直接回「暂未开放」，什么都不读不写")
    void closedByDefault() {
        ActivityMapper activities = mock(ActivityMapper.class);
        EnrollmentMapper enrollments = mock(EnrollmentMapper.class);
        var service = new PlatformActivityServiceImpl(activities, enrollments, null, null, null, null,
                new PromotionFeatureProperties());

        assertThatThrownBy(() -> service.enroll("E1", "PT1", new EnrollCommand(List.of("G1"), 1)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.ENROLLMENT_NOT_OPEN);
        verifyNoInteractions(activities, enrollments);
    }
}
