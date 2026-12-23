package ai.neargo.shop.gateway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import ai.neargo.shop.trade.mapper.PosHoldMapper;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.service.PosHoldService;
import ai.neargo.shop.trade.service.PosHoldStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.trade.service.impl.PosHoldServiceImpl;
import org.junit.jupiter.api.Test;

class PosHoldTest {
    @Test
    void onlyExactCashierLeaseCanPayOrReplay() {
        var desk = new PosHoldService.Counter("merchant", "store", "A");
        assertDoesNotThrow(() -> PosHoldServiceImpl.checkLease(claimedBy("A", "X"), desk, "X", true));
        assertThrows(BizException.class, () -> PosHoldServiceImpl.checkLease(claimedBy("B", "X"), desk, "X", true));
        assertThrows(BizException.class, () -> PosHoldServiceImpl.checkLease(claimedBy("A", "Y"), desk, "X", true));
        assertThrows(BizException.class, () -> PosHoldServiceImpl.checkLease(claimedBy("A", "X"), desk, "X", false));
        assertThrows(BizException.class, () -> PosHoldServiceImpl.checkLease(claimedBy(null, null), desk, "X", true));
    }

    private static PosHoldMapper.Row claimedBy(String cashier, String hash) {
        return new PosHoldMapper.Row("hold", "digest", "TWD", 100, "[]", PosHoldStatus.CLAIMED, cashier, hash,
                null, null, 1, 1, 0, 0L, cashier, 0);
    }

    @Test
    void paidRetryReturnsOriginalReceiptEvenAfterExpiryButStillChecksOwnerAndPrice() {
        var holds = mock(PosHoldMapper.class);
        var sales = mock(StoreOrderService.class);
        var payments = mock(OfflineRecordService.class);
        var service = new PosHoldServiceImpl(holds, null, sales, payments, null, null);
        var cashier = new PosHoldService.Counter("merchant", "store", "staff");
        when(holds.find(cashier, "hold")).thenReturn(new PosHoldMapper.Row(
                "hold", "digest", "TWD", 100, "[]", PosHoldStatus.PAID, "staff", CheckoutDigests.hash("token"),
                "order", "record", 0, 0, 0, null, "staff", 0));
        assertEquals(new PosHoldService.Receipt("order", "record", 100),
                service.pay(cashier, "hold", "token", 100, "TWD"));
        assertThrows(BizException.class, () -> service.pay(cashier, "hold", "other", 100, "TWD"));
        assertThrows(BizException.class, () -> service.pay(cashier, "hold", "token", 101, "TWD"));
        assertThrows(BizException.class, () -> service.pay(cashier, "hold", "token", 100, "USD"));
        verifyNoInteractions(sales, payments);
    }
}
