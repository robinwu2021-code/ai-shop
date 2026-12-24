package ai.neargo.shop.portal.biz.pay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Detail;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.PaymentRow;
import ai.neargo.shop.paybridge.StoreOrderCollectionService;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.payclient.PaymentReadRouter;
import ai.neargo.shop.portal.biz.BizStoredValuePaymentController;
import ai.neargo.shop.spi.merchant.StaffOperatorPort;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.trade.support.CounterOperator;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 店主收款记的是员工号，与现金、刷卡、班次同一个（TDD-门店订单收款与取消记录只读接口 §5）。 */
class CollectionOperatorTest {
    private static final String LOGIN = "MLG-1";
    private static final String STAFF = "SF-1";

    private final StaffOperatorPort staff = (entity, principal, staffSession) -> LOGIN.equals(principal) ? STAFF : null;
    private final CounterOperator operator = new CounterOperator(staff);
    private final StoreOrderCollectionService collections = mock(StoreOrderCollectionService.class);
    private final PaymentReadRouter reads = mock(PaymentReadRouter.class);
    private final BizPaymentController payments =
            new BizPaymentController(mock(BizPaymentAppService.class), reads, collections, operator);

    @BeforeEach
    void owner() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchantByUser(LOGIN, "店主"), null, List.of()));
        BizContext.set(new BizContext("E1", Set.of(), Set.of()).withStore("S1"));
    }

    @AfterEach
    void clear() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void codesAndLinksAreRecordedUnderTheStaffNo() {
        new BizStoreOrderCollectionController(collections, operator).create(
                new BizStoreOrderCollectionController.CreateBody("OS1", "QR", "KEY-00001", null, null, null));
        verify(collections).collection(eq("E1"), eq("S1"), eq(STAFF), any(), isNull());

        payments.collect(new BizPaymentController.CollectReq(100L, null, null, null, "QR"));
        verify(collections).collect(eq("E1"), eq("S1"), eq(STAFF), any());
    }

    /** 没有查看收款单权限的人只能看自己发起的那笔，比对的号要与发起时记的一致 */
    @Test
    void theStarterStillSeesTheirOwnPayment() {
        var row = mock(PaymentRow.class);
        when(row.operatorNo()).thenReturn(STAFF);
        when(row.payOrderNo()).thenReturn("P1");
        when(row.status()).thenReturn("SUCCEEDED");
        var detail = mock(Detail.class);
        when(detail.row()).thenReturn(row);
        when(reads.detail(null, "P1")).thenReturn(detail);

        assertThat(payments.paymentDetail("P1", null))
                .isInstanceOfSatisfying(BizPaymentController.OwnStatus.class,
                        own -> assertThat(own.status()).isEqualTo("SUCCEEDED"));
    }

    /** 会员码引用只认扫码的那个登录号，换成员工号店主就收不了储值 */
    @Test
    void storedValueKeepsTheLoginThatScannedTheMemberCode() {
        var storedValue = mock(StoredValuePaymentService.class);
        new BizStoredValuePaymentController(storedValue, staff, operator).create(
                new BizStoredValuePaymentController.CreateReq("R1", "OS1", "cr1_x", null, 100L));
        verify(storedValue).create(new StoredValuePaymentService.CreateCmd("E1", "S1", STAFF, LOGIN, "R1", "OS1",
                "cr1_x", null, 100L));
    }
}
