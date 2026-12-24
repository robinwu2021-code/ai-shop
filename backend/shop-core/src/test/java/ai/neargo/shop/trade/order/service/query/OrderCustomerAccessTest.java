package ai.neargo.shop.trade.order.service.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.policy.CurrentBuyerPolicy;

import org.junit.jupiter.api.Test;

/** 顾客查订单只认当前账号，不依赖散客登记（TDD-散客登记迁行业库 AC5）。 */
class OrderCustomerAccessTest {
    private final CurrentBuyerPolicy buyers = mock(CurrentBuyerPolicy.class);
    private final OrderCustomerAccess access = new OrderCustomerAccess(buyers);

    @Test
    void readScopeNeedsOnlyTheCurrentBuyer() {
        when(buyers.requireCurrentBuyer()).thenReturn("U1");

        assertThat(access.currentReadScope()).isEqualTo(new CustomerReadScope("U1"));
    }

    @Test
    void deniedBuyerKeepsItsOwnErrorCode() {
        var denied = BizException.of(ErrorCode.UNAUTHORIZED);
        when(buyers.requireCurrentBuyer()).thenThrow(denied);

        assertThatThrownBy(access::currentReadScope).isSameAs(denied);
    }

    @Test
    void onlyTheOwningAccountCanRead() {
        var order = order("USER", "U1", null);

        assertThatCode(() -> access.requireReadable(order, new CustomerReadScope("U1")))
                .doesNotThrowAnyException();
        notFound(order, "U2");
        notFound(null, "U1");
    }

    @Test
    void historicalGuestOrderIsNotReadable() {
        var order = order("GUEST", null, "GUE1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setIdentityRevision(1L);
        order.setAdmissionKind(StoreOrderValues.Admission.MANUAL_OFFLINE);

        notFound(order, "U1");
    }

    private void notFound(OrdOrder order, String user) {
        assertThatThrownBy(() -> access.requireReadable(order, new CustomerReadScope(user)))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    private static OrdOrder order(String kind, String user, String guest) {
        var order = new OrdOrder();
        order.setTenantNo("MAIN");
        order.setCustomerKind(kind);
        order.setUserNo(user);
        order.setGuestNo(guest);
        return order;
    }
}
