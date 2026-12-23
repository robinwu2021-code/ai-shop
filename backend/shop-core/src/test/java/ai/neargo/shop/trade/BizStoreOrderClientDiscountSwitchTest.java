package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController.AdjustmentBody;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController.CreateBody;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController.LineBody;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.support.CounterOperator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 旧建单端点的并存期开关（TDD-零售柜台服务端算价 §2.7）：默认照收端上算的优惠，行为与之前一样；
 * 关掉后只拒带优惠的单，不带优惠的照收。
 */
class BizStoreOrderClientDiscountSwitchTest {
    private static final CounterOperator OPERATOR = new CounterOperator((entity, principal, staff) -> principal);
    private final StoreOrderService orders = mock(StoreOrderService.class);

    @BeforeEach
    void cashier() {
        PricingAccessPolicyTest.login(LoginUser.merchant("ACT", "B"));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false, Map.of(),
                Map.of("S1", Set.of())));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        BizContext.clear();
    }

    private static CreateBody body(List<AdjustmentBody> adjustments) {
        return new CreateBody("C-1", "POS", "TWD", List.of(new LineBody("CUSTOM", null, 1, 500, "雜項", "TAXABLE", null)),
                adjustments, null, null, null, null, null, null);
    }

    @Test
    void clientDiscountIsAcceptedByDefault() {
        new BizStoreOrderController(orders, OPERATOR, "ALLOW").create("K-1", body(List.of(new AdjustmentBody("DISCOUNT", "折", -100, null))));

        var sent = ArgumentCaptor.forClass(CreateCmd.class);
        verify(orders).create(any(), sent.capture());
        assertThat(sent.getValue().adjustments()).extracting(a -> a.kind() + ":" + a.amountMinor())
                .containsExactly("DISCOUNT:-100");
        assertThat(sent.getValue().quoted()).isNull();
    }

    @Test
    void clientDiscountRefusedOnlyWhenSwitchedOff() {
        var closed = new BizStoreOrderController(orders, OPERATOR, "DENY");

        assertThatThrownBy(() -> closed.create("K-1", body(List.of(new AdjustmentBody("DISCOUNT", "折", -100, null)))))
                .isInstanceOfSatisfying(BizDetailedException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
                    assertThat(e.details()).containsEntry("reason", "QUOTE_REQUIRED");
                });
        verify(orders, never()).create(any(), any());

        // 不带优惠的单照收
        closed.create("K-2", body(null));
        closed.create("K-3", body(List.of()));
        verify(orders, org.mockito.Mockito.times(2)).create(any(), any());
    }
}
