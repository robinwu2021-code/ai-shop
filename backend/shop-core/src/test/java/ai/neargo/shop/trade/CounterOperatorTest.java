package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.trade.api.biz.BizCashShiftController;
import ai.neargo.shop.trade.api.biz.BizDayCloseController;
import ai.neargo.shop.trade.api.biz.BizHoldController;
import ai.neargo.shop.trade.api.biz.BizOfflineRecordController;
import ai.neargo.shop.trade.api.biz.BizOrderController;
import ai.neargo.shop.trade.api.biz.BizOrderController.ConfirmOfflinePayReq;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController;
import ai.neargo.shop.trade.api.biz.BizStoreOrderQuoteController;
import ai.neargo.shop.trade.api.biz.BizStoreOrderQuoteController.QuoteQuery;
import ai.neargo.shop.trade.service.CashShiftService;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.DayCloseService;
import ai.neargo.shop.trade.service.MerchantOrderService;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.PosHoldService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.support.CounterOperator;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 店主登录后，开班、收款、挂单、建单记的是他的员工号，与退款记的同一个（零售核心链路验证 D25、D16）。
 * 班次按「收款人 = 当班收银员」归集，任何一处记成登录号，店主退的现金就不会从班次里扣。
 */
class CounterOperatorTest {
    private static final String LOGIN = "MLG-1";
    private static final String STAFF = "SF-1";

    private final CounterOperator operator = new CounterOperator(
            (entity, principal, staffSession) -> staffSession ? principal : LOGIN.equals(principal) ? STAFF : null);

    @BeforeEach
    void owner() {
        PricingAccessPolicyTest.login(LoginUser.merchantByUser(LOGIN, "店主"));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false, Map.of(),
                Map.of("S1", Set.of())));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        BizContext.clear();
    }

    @Test
    void ownerIsRecordedByStaffNoLikeAnyOtherCashier() {
        assertThat(operator.currentNo()).isEqualTo(STAFF);
        assertThat(operator.currentNoOrNull("E1")).isEqualTo(STAFF);

        PricingAccessPolicyTest.login(LoginUser.merchant("SF-9", "店员"));
        assertThat(operator.currentNo()).isEqualTo("SF-9");
    }

    @Test
    void someoneWithoutAStaffAccountKeepsTheLoginNo() {
        PricingAccessPolicyTest.login(LoginUser.merchantByUser("MLG-2", "总部"));
        assertThat(operator.currentNo()).isEqualTo("MLG-2");
    }

    @Test
    void nobodyLoggedInMeansNoOperator() {
        SecurityContextHolder.clearContext();
        assertThat(operator.currentNoOrNull("E1")).isNull();
    }

    @Test
    void shiftAndDayCloseBelongToTheStaffNo() {
        var shifts = mock(CashShiftService.class);
        new BizCashShiftController(shifts, operator).current();
        verify(shifts).current(argThat(c -> STAFF.equals(c.actor())));

        var days = mock(DayCloseService.class);
        new BizDayCloseController(days, operator).get(null);
        verify(days).get(argThat(c -> STAFF.equals(c.actor())), any());
    }

    @Test
    void cashTakenAtTheCounterBelongsToTheStaffNo() {
        var records = mock(OfflineRecordService.class);
        new BizOfflineRecordController(records, operator).ownCash(1L);
        verify(records).ownCash(argThat(s -> STAFF.equals(s.actorNo())), anyLong());
    }

    @Test
    void cashTakenForAnOnlineOrderBelongsToTheStaffNo() {
        var orders = mock(MerchantOrderService.class);
        new BizOrderController(orders, null, null, operator)
                .confirmOfflinePayWithMethod(new ConfirmOfflinePayReq("SO1", "CASH"));
        verify(orders).confirmOfflinePay("E1", "S1", "SO1", STAFF, "CASH");
    }

    /** 挂单的认领与带挂单试算核对的是同一个号，两边要一起换。 */
    @Test
    void holdsQuotesAndOrdersUseTheSameNo() {
        var holds = mock(PosHoldService.class);
        new BizHoldController(holds, operator).list();
        verify(holds).list(argThat(c -> STAFF.equals(c.actor())));

        var quotes = mock(CounterQuoteService.class);
        new BizStoreOrderQuoteController(quotes, operator).get(new QuoteQuery("Q1"));
        verify(quotes).get(argThat(s -> STAFF.equals(s.operatorNo())), eq("Q1"));

        var sales = mock(StoreOrderService.class);
        new BizStoreOrderController(sales, operator, "ALLOW").cancel("SO1", null);
        verify(sales).cancel(argThat(s -> STAFF.equals(s.operatorNo())), eq("SO1"), any());
    }
}
