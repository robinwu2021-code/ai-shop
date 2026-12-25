package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.PayScenes;
import ai.neargo.shop.spi.user.PickupQueryPort.PickupBrief;
import ai.neargo.shop.trade.service.OrderService.CreateOrderCommand;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.context.SecurityContextHolder;

/** 买家指定的取货点没启用就下不了单（TDD-C端位置选择-地址取代自提点 §M7，缺陷 D55） */
class OnlinePickupPointTest {
    private final OnlineCheckout shop = new OnlineCheckout("TWD");

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    /** 店里只有这一个没启用的点时，许可点是空集，会被当成「没配过」放行；单成了，到点却核销不了 */
    @ParameterizedTest
    @ValueSource(strings = {"REJECTED", "PENDING", "SUSPENDED", "MIGRATING"})
    void aPointThatIsNotActiveIsRefused(String status) {
        point(status);
        when(shop.merchants.allowedPickupNos(any())).thenReturn(Set.of());

        refused();
    }

    /** 门店引用过的点后来停用，还在许可点里 */
    @Test
    void aReferencedPointIsRefusedOnceSuspended() {
        point("SUSPENDED");
        when(shop.merchants.allowedPickupNos(any())).thenReturn(Set.of("PK1"));

        refused();
    }

    @Test
    void anActivePointStillWorksForAStoreThatNeverConfiguredPoints() {
        point("ACTIVE");
        when(shop.merchants.allowedPickupNos(any())).thenReturn(Set.of());

        place();

        assertThat(shop.subs).singleElement().satisfies(s -> assertThat(s.getPickupNo()).isEqualTo("PK1"));
    }

    private void refused() {
        assertThatThrownBy(this::place).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PICKUP_POINT_NOT_SERVED));
        assertThat(shop.payments).isEmpty();
    }

    private void place() {
        shop.orders.createFor(OnlineCheckout.BUYER, new CreateOrderCommand(
                List.of(new CreateOrderCommand.Item("G-A", "A", 1)), Fulfillments.STORE_PICKUP, "PK1", null, null, null,
                null, null, null, PayScenes.MP_WECHAT, null, null, false, null), "K-PICKUP");
    }

    private void point(String status) {
        when(shop.pickups.find("PK1")).thenReturn(Optional.of(new PickupBrief("PK1", "取货点", "地址", "STORE", null, "NONE",
                0, 0, "S1", "S1", status)));
    }
}
