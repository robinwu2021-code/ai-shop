package ai.neargo.shop.food.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class FoodSwitchCheckTest {
    /** 直接用环境变量配也要认得；其中投递模式与登录验证码在 application.yml 里另有短名 */
    private static final Map<String, Object> READY = Map.ofEntries(
            Map.entry("SHOP_OUTBOX_SOURCES_PLATFORM_MODE", "unified"),
            Map.entry("SHOP_JOB_ENABLED", "true"),
            Map.entry("SHOP_JOB_INTERNAL_TOKEN", "token"),
            Map.entry("SHOP_PRINT_ENABLED", "true"),
            Map.entry("SHOP_REALTIME_ENABLED", "true"),
            Map.entry("SHOP_FOOD_MENU_PUBLICATION_ENABLED", "true"),
            Map.entry("SHOP_FOOD_STATION_PUBLICATION_ENABLED", "true"),
            Map.entry("SHOP_FOOD_RECIPE_PUBLICATION_ENABLED", "true"),
            Map.entry("SHOP_FOOD_H5_TABLE_URL", "https://h5.test/t"),
            Map.entry("SHOP_FOOD_H5_RETURN_ORIGINS", "https://h5.test"),
            Map.entry("SHOP_AUTH_OTP_LOGIN_SEND_ENABLED", "true"));

    @Test
    void nothingToSayWhenEverySwitchIsOn() {
        assertThat(check(READY).missing()).isEmpty();
    }

    @Test
    void eachMissingSwitchIsNamedWithItsConsequence() {
        assertThat(check(Map.of()).missing()).hasSize(READY.size());
        var noOutbox = new HashMap<>(READY);
        noOutbox.put("SHOP_OUTBOX_SOURCES_PLATFORM_MODE", "legacy");
        noOutbox.remove("SHOP_FOOD_H5_TABLE_URL");
        assertThat(check(noOutbox).missing()).containsExactly(
                "shop.outbox.sources.platform.mode 要设成 unified：开台、下单会直接报错",
                "shop.food.h5.table-url 没有配：桌码只有编码，没有可以印的网址");
    }

    /** 默认关的功能不算「少开」，另外列出来 */
    @Test
    void featuresLeftClosedAreListedSeparately() {
        assertThat(check(READY).closedFeatures()).hasSize(11).contains("business-close 日结");
        var withFees = new HashMap<>(READY);
        withFees.put("SHOP_FOOD_FEES_ENABLED", "true");
        assertThat(check(withFees).closedFeatures()).hasSize(10).doesNotContain("fees 堂食后付整桌附加费")
                .contains("order-fees 先付与外带的附加费、打包费、锅底");
    }

    private static FoodSwitchCheck check(Map<String, Object> variables) {
        var environment = new StandardEnvironment();
        var sources = environment.getPropertySources();
        sources.forEach(source -> sources.remove(source.getName()));
        sources.addFirst(new SystemEnvironmentPropertySource("test", variables));
        return new FoodSwitchCheck(environment);
    }
}
