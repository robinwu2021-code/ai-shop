package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 订单改造 K4：合并支付单的实付按门店订单应付分摊，合计恰等于实付 */
class PayGroupSharesTest {

    @Test
    void sharesFollowEachStoreOrderDueAndAlwaysAddUp() {
        assertThat(OrderServiceImpl.shares(1000, new long[] {600, 400})).containsExactly(600, 400);
        // 积分抵了一部分：实付 900 按 600 : 400 分，余数补给大的
        assertThat(OrderServiceImpl.shares(901, new long[] {600, 400})).containsExactly(541, 360);
        assertThat(OrderServiceImpl.shares(100, new long[] {1, 1, 1})).containsExactly(34, 33, 33);
        assertThat(OrderServiceImpl.shares(10, new long[] {0, 0})).containsExactly(5, 5);
        assertThat(OrderServiceImpl.shares(7, new long[] {})).isEmpty();
    }
}
