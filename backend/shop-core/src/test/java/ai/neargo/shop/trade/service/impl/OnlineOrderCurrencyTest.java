package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/** 线上单的门店订单建单时就写明币种，不靠数据库默认的台币，也不靠落库后的投影补（交接清单 P10） */
class OnlineOrderCurrencyTest {
    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(strings = {"AED", "TWD", "CNY"})
    void theStoreOrderIsWrittenInTheCurrencyOfItsMarket(String currency) {
        var c = checkout(currency);
        c.placed(c.cart(null, null, null, "A*1"));
        assertThat(c.payments).extracting(OrdOrder::getCurrency).containsExactly(currency);
        assertThat(c.subs).extracting(OrdSubOrder::getCurrency).containsExactly(currency);
    }

    /** 旧收款接口整单记 CNY，门店订单跟主单一致 */
    @Test
    void theOldPaymentSwitchKeepsBothInTheSameCurrency() {
        var c = new OnlineCheckout("AED");
        c.placed(c.cart(null, null, null, "A*1", "D*1"));
        assertThat(c.payments).extracting(OrdOrder::getCurrency).containsExactly("CNY");
        assertThat(c.subs).extracting(OrdSubOrder::getCurrency).containsExactly("CNY", "CNY");
    }

    @Test
    void aMerchantWithoutAMarketIsRefusedAndNothingIsWritten() {
        var c = checkout("AED");
        when(c.market.require("E1")).thenThrow(BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        assertThatThrownBy(() -> c.placed(c.cart(null, null, null, "A*1")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        assertThat(c.payments).isEmpty();
        assertThat(c.subs).isEmpty();
    }

    private static OnlineCheckout checkout(String currency) {
        var c = new OnlineCheckout(currency);
        ReflectionTestUtils.setField(c.orders, "acquiringV2", true);
        return c;
    }
}
