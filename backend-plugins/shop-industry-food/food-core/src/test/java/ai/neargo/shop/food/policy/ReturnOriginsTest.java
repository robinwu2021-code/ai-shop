package ai.neargo.shop.food.policy;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReturnOriginsTest {
    private final ReturnOrigins origins = ReturnOrigins.of(
            List.of("https://h5.example.com", " https://pay.example.com:8443/ ", "http://localhost:5173", ""));

    @ParameterizedTest
    @ValueSource(strings = {"https://h5.example.com", "https://H5.Example.com:443/c/?a=1#/order/1",
            "https://pay.example.com:8443/x", "http://localhost:5173/c/"})
    void exactOriginIsAccepted(String url) {
        assertThatCode(() -> origins.require(url)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://h5.example.com.evil.test/", "https://h5.example.com@evil.test/",
            "https://user:pw@h5.example.com/", "https://evil.test/https://h5.example.com", "http://h5.example.com/",
            "https://h5.example.com:8443/", "https://pay.example.com/", "https://h5.example.com\\@evil.test/",
            "//h5.example.com/", "/order/1", "javascript:alert(1)", "http://localhost/", "http://127.0.0.1:5173/",
            "https://h5.example.com./", " https://h5.example.com", ""})
    void anythingElseIsRefused(String url) {
        assertThatThrownBy(() -> origins.require(url)).isInstanceOf(BizException.class);
    }

    @Test
    void noUrlIsFineAndAnEmptyListRefusesEveryUrl() {
        assertThatCode(() -> ReturnOrigins.of(List.of("")).require(null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ReturnOrigins.of(List.of("")).require("https://h5.example.com"))
                .isInstanceOf(BizException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://h5.example.com/c", "http://h5.example.com", "h5.example.com", "https://a@b.com", "*"})
    void badConfigurationStopsStartup(String value) {
        assertThatThrownBy(() -> ReturnOrigins.of(List.of(value))).isInstanceOf(IllegalArgumentException.class);
    }
}
