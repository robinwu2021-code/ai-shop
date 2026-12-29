package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.BusinessModules;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.service.MerchantStaffService.Operator;
import ai.neargo.shop.merchant.service.PosStaffPinService;
import ai.neargo.shop.merchant.service.StoreCodeService;
import ai.neargo.shop.merchant.service.StoreLinkService;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.order.aftersale.AfterSaleStoreRefunds;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 端上进门就查得到售后走不走统一退款单（TDD-Pocket只读数据补充 AC4） */
class BizContextUnifiedRefundTest {

    private BizPickupController controller;

    @BeforeEach
    void setUp() {
        var user = LoginUser.merchant("SF-1", "店员");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, "", List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false, Map.of(),
                Map.of("S1", Set.of())));
        var staff = mock(MerchantStaffService.class);
        when(staff.operatorOf(any(), any())).thenReturn(new Operator("U1", "SF-1", "店员", "01"));
        controller = new BizPickupController(null, mock(StoreCodeService.class), mock(StoreLinkService.class),
                mock(MerchantQueryPort.class), mock(PlatformSwitchPort.class), none(), staff,
                BizContextUnifiedRefundTest.<PosStaffPinService>none());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        BizContext.clear();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void itSaysWhatTheRefundsThemselvesUse(boolean on) {
        var refunds = mock(AfterSaleStoreRefunds.class);
        when(refunds.enabled()).thenReturn(on);
        ObjectProvider<AfterSaleStoreRefunds> provider = none();
        when(provider.getIfAvailable()).thenReturn(refunds);
        controller.setStoreRefunds(provider);
        assertThat(controller.context().switches()).containsEntry("unifiedRefund", on);
    }

    @Test
    void withoutTheRefundModuleItIsOff() {
        var context = controller.context();
        assertThat(context.businessModules()).isEqualTo(BusinessModules.packaged());
        assertThat(context.switches()).containsEntry("unifiedRefund", false);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> none() {
        return mock(ObjectProvider.class);
    }
}
