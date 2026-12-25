package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.Messages;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ReloadableResourceBundleMessageSource;

/** 券面上那句话（X42）：五种优惠各一句，按语言取；金额按币种的小数位，不带多余的 0 */
class CouponBenefitTextTest {

    private static final GoodsQueryPort GOODS = mock(GoodsQueryPort.class);

    @BeforeEach
    void messages() {
        var source = new ReloadableResourceBundleMessageSource();
        source.setBasename("classpath:i18n/messages");
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        source.setFallbackToSystemLocale(false);
        new Messages(source);
    }

    @AfterEach
    void reset() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    @DisplayName("繁体、简体、英文")
    void everyKindInEachLanguage() {
        LocaleContextHolder.setLocale(Locale.TRADITIONAL_CHINESE);
        assertThat(all()).containsExactly("折 20 元", "折 20.5 元", "9 折", "8.5 折", "兌換 霜淇淋", "次卡", "免運費");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(all()).containsExactly("减 20 元", "减 20.5 元", "9 折", "8.5 折", "兑换 霜淇淋", "次卡", "免运费");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(all()).containsExactly("20 off", "20.5 off", "Pay 9/10 of the price", "Pay 8.5/10 of the price",
                "Redeem 霜淇淋", "Multi-use pass", "Free shipping");
    }

    @Test
    @DisplayName("日元没有小数位；大额写全，不用科学计数；早先没记币别的券按两位小数")
    void amountsFollowTheCurrency() {
        assertThat(text(PmtCoupon.CASH, 500L, null, "JPY")).isEqualTo("减 500 元");
        assertThat(text(PmtCoupon.CASH, 100_000L, null, "TWD")).isEqualTo("减 1000 元");
        assertThat(text(PmtCoupon.CASH, 2000L, null, null)).isEqualTo("减 20 元");
    }

    @Test
    @DisplayName("兑换券记的是商品编号：显示商品名；商品查不到时照原样给")
    void giftShowsTheProductName() {
        var cola = mock(GoodsQueryPort.SkuSnapshot.class);
        when(cola.title()).thenReturn("可樂");
        when(GOODS.snapshotOfGoods("G261224D4CC5YVMFY")).thenReturn(Optional.of(cola));
        LocaleContextHolder.setLocale(Locale.TRADITIONAL_CHINESE);
        assertThat(text(PmtCoupon.GIFT, null, "G261224D4CC5YVMFY", "TWD")).isEqualTo("兌換 可樂");
        assertThat(text(PmtCoupon.GIFT, null, "G-GONE", "TWD")).isEqualTo("兌換 G-GONE");
    }

    private static List<String> all() {
        return List.of(text(PmtCoupon.CASH, 2000L, null, "TWD"), text(PmtCoupon.CASH, 2050L, null, "TWD"),
                text(PmtCoupon.PERCENT, 9000L, null, "TWD"), text(PmtCoupon.PERCENT, 8500L, null, "TWD"),
                text(PmtCoupon.GIFT, null, "霜淇淋", "TWD"), text(EntTemplate.SERVICE_UNITS, null, null, "TWD"),
                text(PmtCoupon.FREE_SHIP, null, null, "TWD"));
    }

    private static String text(String mode, Long value, String ref, String currency) {
        return new CouponBenefitTexts(GOODS).of(new CouponRule("T1", "券", "MERCHANT", "ORDER", mode, value, null, ref,
                0L, null, "ALL", List.of(), currency, List.of()));
    }
}
