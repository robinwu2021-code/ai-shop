package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.policy.PaymentImpactPolicy;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.policy.OnlinePricing;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.core.context.SecurityContextHolder;

/** 线上未付的单取消、到点关单：占的活动名额与券各放回一次，与用哪套算价无关（TDD-试算与报价统一 §6.12 第 7.1 步）。 */
class OnlineOrderBenefitReleaseTest {
    private final OnlineCheckout checkout = new OnlineCheckout("CNY");
    /** 按放回的先后：券，再是活动 */
    private final List<String> returned = new ArrayList<>();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @EnumSource(OnlinePricing.class)
    @DisplayName("★★ 取消：放回这一单占的那张券和那两个活动；再取消一次被拒，不多放")
    void cancelling(OnlinePricing pricing) {
        String no = place(pricing);

        checkout.orders.cancelByMerchant(no, "顾客来电", "OP1");
        assertThat(returned).containsExactly("券 " + no, "CUT", "FLASH");

        assertThatThrownBy(() -> checkout.orders.cancelByMerchant(no, "顾客来电", "OP1")).isInstanceOf(BizException.class);
        assertThat(returned).hasSize(3);
    }

    @ParameterizedTest
    @EnumSource(OnlinePricing.class)
    @DisplayName("★★ 到点关单：同样放回；对账再撞到它，不多放")
    void closing(OnlinePricing pricing) {
        String no = place(pricing);

        checkout.orders.closeUnpaid(no, "超时未付");
        checkout.orders.closeUnpaid(no, "超时未付");

        assertThat(returned).containsExactly("券 " + no, "CUT", "FLASH");
    }

    /** 一单占一个限时特价、一个满减、一张券 */
    private String place(OnlinePricing pricing) {
        checkout.flash("A", 2450);
        checkout.cut("CUT", 4_000, 1000);
        checkout.coupons.put(OnlineCheckout.SHOP_COUPON, new OnlineCheckout.Coupon("E1", PmtCoupon.CASH, 500, 0));
        lifecycle();
        checkout.pricing(pricing).placed(checkout.cart(OnlineCheckout.SHOP_COUPON, null, null, "A*2", "B*1"));
        assertThat(checkout.reserved).extracting(r -> r.activityNo()).containsExactlyInAnyOrder("CUT", "FLASH");
        assertThat(checkout.usedCoupons).hasSize(1);
        return checkout.payments.getLast().getPayGroupNo();
    }

    private void lifecycle() {
        var writer = mock(TradeStatusWriter.class);
        when(writer.payment(any(), any(), any(), any(), any(), any())).thenAnswer(a -> {
            a.<OrdOrder>getArgument(0).setStatus(OrdOrder.CANCELLED);
            return null;
        });
        when(writer.order(any(), any(), any(), any(), any(), any())).thenAnswer(a -> {
            a.<OrdSubOrder>getArgument(0).setStatus(OrdSubOrder.CANCELLED);
            return new Fired<>(null, null, a.getArgument(1), a.getArgument(2), List.of());
        });
        checkout.orders.setStatusWriter(writer);
        var beans = new StaticListableBeanFactory();
        checkout.orders.setPaymentImpact(new PaymentImpactPolicy(mock(PaymentMapper.class), mock(StoreOrderMapper.class),
                mock(MerchantQueryPort.class), beans.getBeanProvider(StoreTerminalPaymentService.class),
                beans.getBeanProvider(StoreOrderSettlementService.class)));

        doAnswer(a -> returned.add("券 " + a.getArgument(0))).when(checkout.couponPort).release(any());
        // 名额账：占过、还没还的才查得到
        when(checkout.quota.ofOrder(anyString())).thenAnswer(a -> checkout.reserved.stream()
                .filter(r -> r.orderNo().equals(a.getArgument(0)) && !returned.contains(r.activityNo())).map(r -> {
                    var use = new EntUsage();
                    use.setTenantNo(r.tenantNo());
                    use.setActivityNo(r.activityNo());
                    use.setOperationNo(r.activityNo());
                    return use;
                }).toList());
        doAnswer(a -> returned.add(a.getArgument(1))).when(checkout.quota).reverse(any(), any());
    }
}
