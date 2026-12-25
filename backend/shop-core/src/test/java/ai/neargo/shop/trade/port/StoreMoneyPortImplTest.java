package ai.neargo.shop.trade.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 查不了的情况都要抛出来，不能回 0；算哪些钱见 {@code StoreOrderMysqlTest} 的 {@code storeMoney…} */
class StoreMoneyPortImplTest {
    private static final Instant FROM = Instant.parse("2026-12-24T20:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-25T20:00:00Z");

    private final MoneySummaryMapper mapper = mock(MoneySummaryMapper.class);
    private final MerchantScopeFactsPort stores = mock(MerchantScopeFactsPort.class);
    private final StoreMoneyPortImpl port = new StoreMoneyPortImpl(mapper, stores);

    private static StoreMoneyPort.Query query(Instant from, Instant to) {
        return new StoreMoneyPort.Query("E1", "S1", "TWD", from, to, null);
    }

    @Test
    void refundsKeptOnTheAfterSaleAreAdded() {
        when(stores.storesOwned("MAIN", "E1", Set.of("S1"))).thenReturn(true);
        when(mapper.orderMoney(any(), any())).thenReturn(new MoneySummaryMapper.OrderMoney(2, 6000, 100, 0));
        when(mapper.onlineRefunded(any(), any())).thenReturn(30L);
        assertThat(port.summary(query(FROM, TO))).isEqualTo(new StoreMoneyPort.Money(2, 6000, 130));
    }

    @Test
    void someoneElsesStoreIsRefusedInsteadOfZero() {
        refused(query(FROM, TO), ErrorCode.NOT_FOUND);
        verifyNoInteractions(mapper);
    }

    @Test
    void anEmptySpanIsRefused() {
        refused(query(FROM, FROM), ErrorCode.BAD_REQUEST);
    }

    @Test
    void aFailedReadIsNotZero() {
        when(stores.storesOwned("MAIN", "E1", Set.of("S1"))).thenReturn(true);
        when(mapper.orderMoney(any(), any())).thenThrow(new IllegalStateException("db"));
        assertThatThrownBy(() -> port.summary(query(FROM, TO))).hasMessage("db");
    }

    private void refused(StoreMoneyPort.Query query, ErrorCode code) {
        assertThatThrownBy(() -> port.summary(query)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
