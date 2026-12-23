package ai.neargo.shop.trade.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryRefundGuardPort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 交接清单 X2：订单中心直接退行业单，先问行业 */
class DirectRefundGuardTest {
    private final SubOrderMapper orders = mock(SubOrderMapper.class);
    private final IndustryRefundGuardPort food = mock(IndustryRefundGuardPort.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<IndustryRefundGuardPort> guards = mock(ObjectProvider.class);
    private final DirectRefundGuard guard = new DirectRefundGuard(orders, guards);

    @BeforeEach
    void setUp() {
        when(food.caller()).thenReturn("FOOD");
        when(guards.stream()).thenAnswer(a -> Stream.of(food));
    }

    private void orderOf(String caller) {
        var sub = new OrdSubOrder();
        sub.setCaller(caller);
        when(orders.selectOne(any())).thenReturn(sub);
    }

    private void check() {
        guard.check("E1", "S1", "OS1");
    }

    @Test
    void theIndustryDecides() {
        orderOf("FOOD");
        when(food.refusal("E1", "S1", "OS1")).thenReturn(Optional.of(ErrorCode.CONFLICT));
        assertThatThrownBy(this::check).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));

        when(food.refusal("E1", "S1", "OS1")).thenReturn(Optional.empty());
        assertThatCode(this::check).doesNotThrowAnyException();
    }

    /** 问不到不能当成可以退 */
    @Test
    void anUnreachableIndustryStopsTheRefund() {
        orderOf("FOOD");
        when(food.refusal("E1", "S1", "OS1")).thenThrow(new IllegalStateException("down"));
        assertThatThrownBy(this::check).hasMessage("down");
    }

    @Test
    void othersAreNotAsked() {
        orderOf("BEAUTY");
        check();
        orderOf(null);
        check();
        when(orders.selectOne(any())).thenReturn(null);
        check();
        verify(food, never()).refusal(any(), any(), any());
    }
}
