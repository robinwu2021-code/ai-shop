package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.dto.CounterCustomerRef;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.BenefitChoice;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.Reprice;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.SourceSelection;
import ai.neargo.shop.beauty.entity.BtyStorePolicy;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** 门店开关与改价权限（TDD-美业优惠券与改价 §2.5、§2.6） */
class CheckoutBenefitsTest {
    private static final BenefitChoice AUTO = new BenefitChoice("AUTO", null, null);
    private static final Reprice REPRICE = new Reprice("AMOUNT", 100L, null, "熟客");

    private final BeautyMappers.StorePolicyMapper policies = mock(BeautyMappers.StorePolicyMapper.class);
    private final ServiceSubmissionAccess access = mock(ServiceSubmissionAccess.class);
    private final CheckoutBenefits benefits = new CheckoutBenefits(new AppointmentPersistence(null, null, null, null,
            JsonMapper.builder().build(), null, mock(PlatformTransactionManager.class)), policies, access);

    private static SourceSelection source(BenefitChoice benefit, Reprice manual) {
        return new SourceSelection(SourceSelection.STORE_SALE, null, null,
                new CounterCustomerRef("USER", "M1", null, null), null, benefit, manual, null);
    }

    private void capabilities(String json) {
        var head = new BtyStorePolicy();
        head.setCapabilities(json);
        when(policies.selectOne(any())).thenReturn(head);
    }

    @Test
    void plainCheckoutNeverAsks() {
        benefits.require("E", "S", "A", source(null, null));
        verify(policies, never()).selectOne(any());
    }

    @Test
    void closedUntilTheStoreTurnsItOn() {
        assertUnsupported();
        capabilities(null);
        assertUnsupported();
        capabilities("[]");
        assertUnsupported();
        capabilities("[\"CHECKOUT_BENEFIT\"]");
        assertThatCode(() -> benefits.require("E", "S", "A", source(AUTO, null))).doesNotThrowAnyException();
        verify(access, never()).requireReprice(any(), any(), any());
    }

    @Test
    void repriceAlsoNeedsThePermission() {
        capabilities("[\"CHECKOUT_BENEFIT\"]");
        doThrow(BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN)).when(access).requireReprice("E", "S", "A");
        assertThatThrownBy(() -> benefits.require("E", "S", "A", source(null, REPRICE)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BIZ_ROLE_FORBIDDEN));
    }

    private void assertUnsupported() {
        for (var chosen : new SourceSelection[] {source(AUTO, null), source(null, REPRICE)})
            assertThatThrownBy(() -> benefits.require("E", "S", "A", chosen))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION));
    }
}
