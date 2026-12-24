package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Cash;
import ai.neargo.shop.trade.mapper.CashShiftMapper.CountRow;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Ledger;
import ai.neargo.shop.trade.mapper.CashShiftMapper.Sales;
import ai.neargo.shop.trade.mapper.CashShiftMapper.ShiftRow;
import ai.neargo.shop.trade.service.CashShiftCodes.CountPurpose;
import ai.neargo.shop.trade.service.CashShiftCodes.ShiftStatus;
import ai.neargo.shop.trade.service.CashShiftService.CloseCmd;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import ai.neargo.shop.trade.service.CashShiftService.MethodMoney;
import ai.neargo.shop.trade.service.CashShiftService.ShiftView;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 交班当场就能打出整张交班单，不用再查一次（TDD-Pocket只读数据补充 AC15） */
class CashShiftCloseViewTest {

    private static final Counter DESK = new Counter("E1", "S1", "SF-1", false);
    private static final LocalDateTime OPENED = LocalDateTime.now(ZoneOffset.UTC).minusHours(8);
    private static final List<MethodMoney> MONEY = List.of(new MethodMoney("CASH", 2, 1500, 300, 0, 1));

    private final CashShiftMapper shifts = mock(CashShiftMapper.class);
    private CashShiftServiceImpl service;

    @BeforeEach
    void wire() {
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf("E1")).thenReturn("TW");
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(new MarketBrief("TW", "台湾", "TWD", 0, "Asia/Taipei", 1, true)));
        service = new CashShiftServiceImpl(shifts, merchants, markets, JsonMapper.builder().build());
        when(shifts.ledger(any(), any())).thenReturn(new Ledger(1000, 0, 0, 0, 0));
        when(shifts.cash(any(), any(), any(), any())).thenReturn(new Cash(1500, 300));
        when(shifts.findCount(any(), any())).thenReturn(new CountRow("CC-1", "CS-1", CountPurpose.CLOSE, "TWD",
                2200, 2200, 0, null, null, "SF-1", OPENED.plusHours(8)));
        when(shifts.closeShift(any(), any(), any(), any(), any())).thenReturn(1);
        when(shifts.moneyByMethod(any(), any(), any())).thenReturn(MONEY);
        when(shifts.sales(any(), any(), any())).thenReturn(new Sales(3, 70));
        when(shifts.findShift(any(), eq("CS-1"))).thenReturn(shift(ShiftStatus.CLOSED));
    }

    @Test
    void closingReturnsTheMoneyByMethod() {
        when(shifts.lockShift(any(), eq("CS-1"))).thenReturn(shift(ShiftStatus.OPEN));
        when(shifts.externalCard(any(), any(), any())).thenReturn(new MethodMoney("CARD", 1, 700, 0, 0, 0));
        assertComplete(service.close(DESK, new CloseCmd("CS-1", 2200, null, null, null)),
                new MethodMoney("EXTERNAL_POS", 1, 700, 0, 0, 0));
    }

    /** 没收到回应、再交一次，拿到的一样 */
    @Test
    void closingAgainReturnsTheSame() {
        when(shifts.lockShift(any(), eq("CS-1"))).thenReturn(shift(ShiftStatus.CLOSED));
        assertComplete(service.close(DESK, new CloseCmd("CS-1", 2200, null, null, null)),
                new MethodMoney("EXTERNAL_POS", 0, 0, 0, 0, 0));
    }

    private static void assertComplete(ShiftView view, MethodMoney externalCard) {
        assertThat(view).returns(ShiftStatus.CLOSED, ShiftView::status).returns(MONEY, ShiftView::moneyByMethod)
                .returns(70L, ShiftView::discountMinor)
                .returns(3L, ShiftView::orderCount)
                .returns(externalCard, ShiftView::externalCard);
    }

    private static ShiftRow shift(String status) {
        boolean closed = ShiftStatus.CLOSED.equals(status);
        return new ShiftRow("CS-1", "D1", OPENED.toLocalDate(), "POS-1", "L1", "SF-1", "TWD", status, OPENED,
                closed ? OPENED.plusHours(8) : null, closed ? "SF-1" : null, closed ? "CC-1" : null,
                closed ? 1500L : null, closed ? 300L : null);
    }
}
