package ai.neargo.shop.svc;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class InternalTokensTest {

    @Test
    void onlyTheConfiguredTokenMatches() {
        assertThat(InternalTokens.matches("密钥-a", "密钥-a")).isTrue();
        assertThat(InternalTokens.matches("a", "b")).isFalse();
        assertThat(InternalTokens.matches("a", "a ")).isFalse();
        assertThat(InternalTokens.matches("a", null)).isFalse();
    }

    @Test
    void anUnconfiguredTokenNeverMatches() {
        assertThat(InternalTokens.matches(null, null)).isFalse();
        assertThat(InternalTokens.matches("", "")).isFalse();
        assertThat(InternalTokens.matches("  ", "  ")).isFalse();
    }
}
