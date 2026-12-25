package ai.neargo.shop.trade.api.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.commercebridge.StoreAdmissionRoutes;
import ai.neargo.shop.pay.biz.PayBizFacade.RefundView;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.portal.biz.pay.BizPaymentController;
import ai.neargo.shop.trade.payment.StoreRefundCodes.Origin;
import ai.neargo.shop.trade.payment.StoreRefundCodes.State;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreRefundListService;
import ai.neargo.shop.trade.service.StoreRefundListService.Page;
import ai.neargo.shop.trade.service.StoreRefundListService.PaySource;
import ai.neargo.shop.trade.service.StoreRefundListService.Query;
import ai.neargo.shop.trade.service.StoreRefundListService.Row;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 退款单列表与支付退款列表的端点边界（TDD-Pocket只读数据补充 §7.2）。列什么由 {@code StoreRefundListTest} 对 SQL 验 */
class BizStoreRefundReadsTest {

    private static final String URL = "/biz/store-order/refund/list";

    private final StoreRefundListService refunds = mock(StoreRefundListService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new BizStoreOrderRefundController(
            mock(StoreOrderRefundService.class), refunds, (merchantNo, principal, staff) -> "SF-1"))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    private void as(String... perms) {
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.MCH, "U2", "o", List.of(), List.of(), null, null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false,
                Map.of("S1", Set.of("CLERK")), Map.of("S1", Set.of(perms))));
    }

    @AfterEach
    void tearDown() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void theFiltersReachTheQueryOfTheSelectedStore() throws Exception {
        as(BizPerms.PAY_COLLECT);
        when(refunds.page(any(), any(), any())).thenReturn(new Page(List.of(new Row("SRX-1", Origin.ORDER, "SO1", null, 500,
                "TWD", State.FAILED, "SF-1", "阿明", 1, 2L, List.of())), "NEXT"));

        mvc.perform(get(URL).param("state", State.FAILED, State.TO_CONFIRM).param("from", "2026-12-01")
                        .param("to", "2026-12-24").param("cursor", "C").param("size", "5"))
                .andExpect(jsonPath("$.items[0].refundNo").value("SRX-1"))
                .andExpect(jsonPath("$.items[0].state").value(State.FAILED))
                .andExpect(jsonPath("$.nextCursor").value("NEXT"));

        verify(refunds).page("E1", "S1", new Query(List.of(State.FAILED, State.TO_CONFIRM), LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 24), "C", 5));
    }

    /** 能退任何一种，或能收款，就看得到 */
    @ParameterizedTest
    @ValueSource(strings = {BizPerms.PAY_REFUND, BizPerms.CASH_REFUND, BizPerms.SV_REFUND, BizPerms.EXTERNAL_REFUND,
            BizPerms.PAY_COLLECT})
    void anyRefundOrCollectPermissionIsEnough(String perm) throws Exception {
        as(perm);
        mvc.perform(get(URL));
        verify(refunds).page(eq("E1"), eq("S1"), any());
    }

    @Test
    void othersAreRefused() throws Exception {
        as(BizPerms.ORDER_VIEW);
        mvc.perform(get(URL)).andExpect(jsonPath("$.code").value(ErrorCode.BIZ_ROLE_FORBIDDEN.code()));
        verify(refunds, never()).page(any(), any(), any());
    }

    /** 两个地址都在门店准入表里，新模型门店的成员不会被网关挡回 70006 */
    @ParameterizedTest
    @ValueSource(strings = {URL, "/biz/store-orders/refund"})
    void storeMembersAreAdmitted(String path) {
        assertThat(StoreAdmissionRoutes.describe("GET", path)).isNotNull().doesNotStartWith("DENY");
    }

    @Test
    void aPayRefundCarriesItsOrderAndPaymentWhenTheShopKnowsThem() {
        as(BizPerms.PAY_REFUND);
        var app = mock(BizPaymentAppService.class);
        when(app.refunds("S1")).thenReturn(List.of(payRefund("RF-1"), payRefund("RF-2")));
        when(refunds.paySources("E1", List.of("RF-1", "RF-2"))).thenReturn(Map.of("RF-1", new PaySource("SO1", "PO-1")));
        var controller = new BizPaymentController(app, null, null, null);
        ReflectionTestUtils.setField(controller, "storeRefunds", refunds);

        assertThat(controller.refunds()).containsExactly(payRefund("RF-1").from("SO1", "PO-1"), payRefund("RF-2"));
    }

    private static RefundView payRefund(String no) {
        return new RefundView(no, 7L, 500, "TWD", "PROCESSING", "退", "SF-1", 1L, null, null, null, null, null);
    }
}
