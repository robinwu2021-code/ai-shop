package ai.neargo.shop.commerce.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ChannelIdentityTest {
    @Test
    void globalStoreIdentityDoesNotDependOnAuthorization() {
        assertThat(ChannelIdentity.storeKey("p:TW:v1", false, "old-account", "Store 01"))
                .isEqualTo(ChannelIdentity.storeKey("p:TW:v1", false, "new-account", "Store 01"));
        assertThat(ChannelIdentity.storeKey("p:TW:v1", false, "a", "Store 01"))
                .isNotEqualTo(ChannelIdentity.storeKey("p:AE:v1", false, "a", "Store 01"));
    }

    @Test
    void accountScopedIdentityPreservesProtocolBoundaryAndCase() {
        assertThat(ChannelIdentity.storeKey("p", true, "a", "S"))
                .isNotEqualTo(ChannelIdentity.storeKey("p", true, "b", "S"))
                .isNotEqualTo(ChannelIdentity.storeKey("p", true, "a", "s"));
        assertThatThrownBy(() -> ChannelIdentity.storeKey("p", true, null, "S"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void lengthPrefixedEncodingCannotCollideThroughSeparators() {
        assertThat(ChannelIdentity.storeKey("p", true, "a:b", "c"))
                .isNotEqualTo(ChannelIdentity.storeKey("p", true, "a", "b:c"));
    }

    /** 门店身份键已落库：期望值由替换前的实现跑过，不得改动。 */
    @Test
    void storedKeysKeepTheirExactBytes() {
        assertThat(ChannelIdentity.hash(""))
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(ChannelIdentity.hash("門店・早餐 01"))
                .isEqualTo("9aea4bbf720fb3ce88dbcabaa4aeabef16a7e7c984285431e0be0805f20dd9b2");
        assertThat(ChannelIdentity.storeKey("p:TW:v1", false, "ignored", "Store 01"))
                .isEqualTo("1d8d7f0cefce8309191ec1792b2b5d0020d33ba4c452b5331af75d32ae51250c");
        assertThat(ChannelIdentity.storeKey("p:TW:v1", true, "帳戶甲", "門店一號"))
                .isEqualTo("489128e0fe14a445691cf6727f02dc5693581c72be39a9454d78a59d06937218");
        assertThatThrownBy(() -> ChannelIdentity.hash(null)).isInstanceOf(NullPointerException.class);
    }
}
