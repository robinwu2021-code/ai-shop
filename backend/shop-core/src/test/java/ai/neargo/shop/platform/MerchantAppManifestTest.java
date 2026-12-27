package ai.neargo.shop.platform;

import ai.neargo.shop.platform.config.ShopProperties;
import ai.neargo.shop.platform.config.impl.BootstrapConfigServiceImpl;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MerchantAppManifestTest {
    @Test
    void keepsIosLinkAndEmptyLegacyFields() {
        var props = new ShopProperties();
        props.getMerchantApp().setIos("https://example.test/ios");
        var app = new BootstrapConfigServiceImpl(props).get().merchantApp();
        assertThat(app.ios()).isEqualTo("https://example.test/ios");
        assertThat(app.android()).isEmpty();
        assertThat(app.androidVersion()).isEmpty();
    }

    @Test
    void noDownloadWithoutConfiguration() {
        var app = new BootstrapConfigServiceImpl(new ShopProperties()).get().merchantApp();
        assertThat(app.ios()).isEmpty();
        assertThat(app.android()).isEmpty();
        assertThat(app.androidVersion()).isEmpty();
    }

    @Test
    void obsoleteDownloadSettingsAreNoLongerBindable() {
        assertThat(ShopProperties.MerchantApp.class.getMethods())
                .extracting(java.lang.reflect.Method::getName)
                .doesNotContain("setAndroid", "setManifestFile");
    }
}
