package ai.neargo.shop.portal.biz.pay;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.gateway.core.resource.BizLegacyPolicy;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.portal.biz.BizStoreSyncController;
import ai.neargo.shop.portal.biz.BizStoredValueController;
import ai.neargo.shop.portal.biz.BizStaffController;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.springframework.web.bind.annotation.PostMapping;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Detail;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.PaymentRow;
import ai.neargo.shop.trade.api.biz.BizOfflineRecordController;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MerchantP0Test {
    @AfterEach
    void clearContext() {
        BizContext.clear();
    }

    private void asStaff(String code) {
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("S1", "S2"), "S1",
                false, Map.of(), Map.of("S1", Set.of(code))));
    }

    @Test
    void saleCannotDownloadMemberRoster() {
        asStaff(BizPerms.ORDER_CREATE);
        var request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/biz/store/snapshots/members");
        var sync = new BizStoreSyncController(null, List.of(), null, "");
        assertThatThrownBy(() -> sync.snapshot("S1", request, null, null, null, 20))
                .isInstanceOf(BizException.class).hasMessage("BIZ_ROLE_FORBIDDEN");
    }

    @Test
    void paymentRefundDoesNotAuthorizeStoredValue() {
        var sv = new BizStoredValueController(null, null, null, null, null, null, null);
        asStaff(BizPerms.PAY_REFUND);
        assertThatThrownBy(() -> sv.refundConsumption("O1", new BizStoredValueController.RefundConsumption("S1", null)))
                .isInstanceOf(BizException.class).hasMessage("BIZ_ROLE_FORBIDDEN");
        asStaff(BizPerms.SV_REFUND);
        assertThatThrownBy(() -> sv.refundConsumption("O1", new BizStoredValueController.RefundConsumption("S2", null)))
                .isInstanceOf(BizException.class).hasMessage("NOT_FOUND");
    }

    @Test
    void temporaryPasswordNeverAllowsEditingLogin() {
        for (String path : List.of("/biz/staff/login", "/biz/staff/password", "/biz/staff/temp-password")) {
            var method = Arrays.stream(BizStaffController.class.getMethods())
                    .filter(m -> m.isAnnotationPresent(PostMapping.class))
                    .filter(m -> List.of(m.getAnnotation(PostMapping.class).value()).contains(path))
                    .findFirst().orElseThrow();
            String guard = method.getAnnotation(PreAuthorize.class).value();
            assertThat(guard).isEqualTo("@apiActionGuard.check()");
            var prior = BizLegacyPolicy.find("POST", path,
                    BizStaffController.class.getName() + "#" + method.getName()).orElseThrow();
            assertThat(prior.codes()).containsExactly(path.endsWith("temp-password")
                    ? BizPerms.STAFF_PWD_RESET : BizPerms.STORE_ADMIN);
        }
    }

    @Test
    void receiptIsBoundToTheFrameworkGuard() {
        var annotation = Arrays.stream(BizOfflineRecordController.class.getMethods())
                .filter(m -> m.getName().equals("record")).findFirst().orElseThrow()
                .getAnnotation(PreAuthorize.class);
        assertThat(annotation.value()).isEqualTo("@apiActionGuard.check(#body)");
    }

    @Test
    void mixedRefundNeedsBothChannels() {
        var cash = new Scope("E", "S", "A", true, false);
        var online = new Scope("E", "S", "A", false, true);
        assertThat(cash.allows("CASH")).isTrue();
        assertThat(online.allows("CASH")).isFalse();
        for (var kind : new String[]{"COLLECT", "CARD"}) {
            assertThat(cash.allows(kind)).isFalse();
            assertThat(online.allows(kind)).isTrue();
        }
        assertThat(new Scope("E", "S", "A", true, true).allows("OTHER")).isFalse();
    }

    @Test
    void cashierGetsOnlyOwnPaymentStatus() {
        var detail = mock(Detail.class);
        var row = mock(PaymentRow.class);
        when(detail.row()).thenReturn(row);
        when(row.operatorNo()).thenReturn("A");
        when(row.payOrderNo()).thenReturn("P1");
        when(row.status()).thenReturn("SUCCEEDED");
        assertThat(BizPaymentController.ownStatus(detail, "A", "P1").status()).isEqualTo("SUCCEEDED");
        assertThatThrownBy(() -> BizPaymentController.ownStatus(detail, "B", "P1")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> BizPaymentController.ownStatus(detail, "A", "P2")).isInstanceOf(BizException.class);
        when(row.operatorNo()).thenReturn(null);
        assertThatThrownBy(() -> BizPaymentController.ownStatus(detail, "A", "P1")).isInstanceOf(BizException.class);
    }
}
