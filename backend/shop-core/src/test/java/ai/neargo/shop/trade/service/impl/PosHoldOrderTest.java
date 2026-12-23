package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.mapper.PosHoldMapper;
import ai.neargo.shop.trade.mapper.PosHoldMapper.Row;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.PosHoldService.Claim;
import ai.neargo.shop.trade.service.PosHoldService.Counter;
import ai.neargo.shop.trade.service.PosHoldStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.json.JsonMapper;

/** 按报价把挂单建成订单（TDD-挂单认领按报价建单 §2.4）：谁能建、建过了怎么办、没建成怎么办。并发由带库的测试守。 */
class PosHoldOrderTest {
    private static final Scope CASHIER = new Scope("E1", "S1", "U1", false, false);
    private static final Counter DESK = new Counter("E1", "S1", "U1");
    private static final String TOKEN = "0123456789abcdef", HASH = CheckoutDigests.hash(TOKEN);
    private static final Claim CLAIM = new Claim("H1", HASH);

    private final PosHoldMapper holds = mock(PosHoldMapper.class);
    private final StoreOrderService orders = mock(StoreOrderService.class);
    private final OfflineRecordService records = mock(OfflineRecordService.class);
    private final PosHoldServiceImpl service =
            new PosHoldServiceImpl(holds, null, orders, records, JsonMapper.builder().build());
    /** 建单主干：交给挂单的「建单」动作 */
    private Supplier<StoreSaleView> create = () -> sale("OS-1", "C-1");

    @BeforeEach
    void wire() {
        when(orders.withHeldSale(any(), any(), any())).thenAnswer(a ->
                a.<Function<Supplier<StoreSaleView>, Object>>getArgument(2).apply(create));
        when(holds.ordered(any(), anyString(), anyString(), anyString())).thenReturn(1);
    }

    private static StoreSaleView sale(String orderNo, String clientNo) {
        return new StoreSaleView(orderNo, clientNo, "AWAITING_PAYMENT", "TWD", 5000, 0, 0, null, List.of(), null,
                List.of(), "NORMAL", null, List.of());
    }

    private static CreateCmd cmd(String clientNo) {
        return new CreateCmd("K", clientNo, "POS", "TWD", List.of(), List.of(), null, null);
    }

    private void held(String status, String cashier, String hash, String orderNo, int leased) {
        var row = new Row("H1", "digest", "TWD", 5000,
                "[{\"skuNo\":\"SKU-A\",\"title\":\"A\",\"quantity\":2,\"unitPriceMinor\":2500}]", status, cashier, hash,
                orderNo, null, 1, leased);
        when(holds.lock(DESK, "H1")).thenReturn(row);
        when(holds.find(DESK, "H1")).thenReturn(row);
    }

    private static void conflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void theClaimedHoldBecomesAnOrderWithoutTakingMoney() {
        held(PosHoldStatus.CLAIMED, "U1", HASH, null, 1);
        assertThat(service.order(CASHIER, CLAIM, cmd("C-1")).storeOrderNo()).isEqualTo("OS-1");
        verify(holds).ordered(DESK, "H1", HASH, "OS-1");
        verifyNoInteractions(records);
    }

    @Test
    void aHoldAlreadyOrderedReturnsThatOrderOnlyToTheSameSale() {
        held(PosHoldStatus.ORDERED, "U1", HASH, "OS-1", 0);
        when(orders.get(CASHIER, "OS-1")).thenReturn(sale("OS-1", "C-1"));
        create = () -> { throw new AssertionError("已经建过单，不能再建"); };

        assertThat(service.order(CASHIER, CLAIM, cmd("C-1")).storeOrderNo()).isEqualTo("OS-1");
        conflict(() -> service.order(CASHIER, CLAIM, cmd("C-2")));
        conflict(() -> service.order(CASHIER, new Claim("H1", "other"), cmd("C-1")));
    }

    @Test
    void aLostClaimOrASoldHoldMakesNoOrder() {
        create = () -> { throw new AssertionError("认领对不上，不能建单"); };
        held(PosHoldStatus.OPEN, "U1", HASH, null, 0);          // 租约到了，读出按待取算
        conflict(() -> service.order(CASHIER, CLAIM, cmd("C-1")));
        held(PosHoldStatus.CLAIMED, "U2", "other", null, 1);    // 被别人领走
        conflict(() -> service.order(CASHIER, CLAIM, cmd("C-1")));
        held(PosHoldStatus.PAID, "U1", HASH, "OS-9", 1);        // 旧现金入口已经卖了
        conflict(() -> service.order(CASHIER, CLAIM, cmd("C-1")));
        verify(holds, never()).ordered(any(), any(), any(), any());
    }

    @Test
    void whenTheHoldCannotBeMarkedOrTheClientNoIsTakenTheWholeSaleFails() {
        held(PosHoldStatus.CLAIMED, "U1", HASH, null, 1);
        when(holds.ordered(any(), anyString(), anyString(), anyString())).thenReturn(0);
        conflict(() -> service.order(CASHIER, CLAIM, cmd("C-1")));   // 抛出去，建单事务才会回滚
        create = () -> { throw new DuplicateKeyException("uk_store_client_no"); };
        conflict(() -> service.order(CASHIER, CLAIM, cmd("C-1")));
    }

    @Test
    void onlyTheCurrentClaimReadsTheLines() {
        held(PosHoldStatus.CLAIMED, "U1", HASH, null, 1);
        var claimed = service.claimed(DESK, "H1", TOKEN, "TWD");
        assertThat(claimed.claim()).isEqualTo(CLAIM);
        assertThat(claimed.lines()).singleElement().satisfies(l -> assertThat(l.unitPriceMinor()).isEqualTo(2500));
        conflict(() -> service.claimed(DESK, "H1", "another-token-1", "TWD"));
        conflict(() -> service.claimed(DESK, "H1", TOKEN, "USD"));
        assertThatThrownBy(() -> service.claimed(DESK, "H2", TOKEN, "TWD")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void theOldCashEntryRefusesAHoldThatWasOrdered() {
        held(PosHoldStatus.ORDERED, "U1", HASH, "OS-1", 1);
        conflict(() -> service.pay(DESK, "H1", TOKEN, 5000, "TWD"));
        verify(orders, never()).withHeldSale(eq(CASHIER), any(), any());
        verifyNoInteractions(records);
    }
}
