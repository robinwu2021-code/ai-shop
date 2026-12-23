package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.policy.OnlinePricing;
import ai.neargo.shop.trade.policy.PricingMarketPolicy;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/** 开关是 {@code COMPARE}：照旧算法下单，另一遍只写日志（TDD-试算与报价统一 §6.8）。 */
class OnlineCheckoutComparePricingTest {
    private final Logger logger = (Logger) LoggerFactory.getLogger(OrderServiceImpl.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void listen() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stop() {
        logger.detachAppender(logs);
        SecurityContextHolder.clearContext();
    }

    private List<String> compared() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).filter(m -> m.startsWith("[online-pricing]"))
                .map(m -> m.replaceAll("order=\\S+ ", "")).toList();
    }

    @ParameterizedTest
    @EnumSource
    void theOrderIsTheLegacyOne(OnlineSale sale) {
        for (String currency : List.of("CNY", "TWD")) {
            var c = new OnlineCheckout(currency).pricing(OnlinePricing.COMPARE);
            assertThat(c.placed(sale.cart.apply(c))).isEqualTo(OnlineCheckoutLegacyPricingTest.PINNED.get(sale)
                    .get("CNY".equals(currency) ? 1 : 2));
        }
    }

    /** 特价减过的行不再参加满减：日志说得出是哪一行、哪个活动 */
    @Test
    void eachDifferenceNamesTheLineAndTheActivity() {
        var c = new OnlineCheckout("CNY").pricing(OnlinePricing.COMPARE);
        c.placed(OnlineSale.LIMITED_PRICE_AND_CUT.cart.apply(c));
        assertThat(compared()).containsExactly(
                "[online-pricing] store=S1 sku=null what=payable legacy=8117 unified=9450",
                "[online-pricing] store=S1 sku=null what=orderActivity legacy=CUT=1333 unified=-",
                "[online-pricing] store=S1 sku=A what=paid legacy=4209 unified=4900",
                "[online-pricing] store=S1 sku=B what=paid legacy=3908 unified=4550");
    }

    /** 商品额从特价换成标价不算差异：顾客付的一样 */
    @ParameterizedTest
    @EnumSource(names = {"SINGLE_STORE", "MULTI_STORE", "LIMITED_PRICE", "GIFT", "CUT", "SHOP_COUPON_PERCENT",
            "PLATFORM_COUPON_CASH", "FREIGHT", "GROUP_PRICE"})
    void nothingIsWrittenWhenBothAgree(OnlineSale sale) {
        var c = new OnlineCheckout("CNY").pricing(OnlinePricing.COMPARE);
        c.placed(sale.cart.apply(c));
        assertThat(compared()).isEmpty();
    }

    @Test
    void aRefusalOrABugOnTheNewSideNeverStopsTheOrder() {
        var c = new OnlineCheckout("CNY").pricing(OnlinePricing.COMPARE);
        var market = mock(PricingMarketPolicy.class);
        ReflectionTestUtils.setField(c.orders, "marketPolicy", market);
        doAnswer(a -> {
            throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        }).when(market).require(any());
        assertThat(c.placed(c.cart(null, null, null, "A*1"))).startsWith("2990|0|0|2990 ");
        assertThat(compared()).containsExactly("[online-pricing] refused=PRICING_OWNER_UNSUPPORTED");

        logs.list.clear();
        doAnswer(a -> null).when(market).require(any());
        c.placed(c.cart(null, null, null, "A*1"));
        assertThat(compared()).last().isEqualTo("[online-pricing] refused=NullPointerException");
    }
}
