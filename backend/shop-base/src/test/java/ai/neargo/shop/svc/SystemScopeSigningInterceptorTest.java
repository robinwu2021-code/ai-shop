package ai.neargo.shop.svc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.food.scope.FoodScopeCredentials;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** 签名样例取自收口前四个拦截器的真实输出，一个字节都不能变：对端可能还是旧包。 */
class SystemScopeSigningInterceptorTest {
    private static final String KEY = "synthetic-scope-key-0123456789-0123456789";
    private static final String BODY = "{\"entityNo\":\"E\",\"storeNo\":\"店\"}";
    private static final String CATALOG = "/internal/food/commerce/catalog/capture";
    private static final String RETAIL = "/internal/retail/channel-orders/confirm";
    private static final String TRIGGER = "/internal/commerce/fulfillments/trigger";
    private static final String SIGNAL = "/internal/food/channel-fulfillment/signal";
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-25T04:00:00Z"), ZoneOffset.UTC);

    private final AtomicBoolean sent = new AtomicBoolean();

    @Test
    void signaturesAreByteIdenticalToTheFormerInterceptors() throws Exception {
        var expected =
                Map.of(
                        CATALOG,
                        "v1.eyJyIjoiU1lTVEVNIiwiZSI6bnVsbCwicyI6W10sImEiOm51bGwsIngiOjE3OTgxNzEyNjAsImQiOiJiNTczMmE"
                                + "2ZmNjODBhMWZhMGJmZTIzMTllYjhjZmY1ZjkyNjNmYzdkZTkzNzJlNTM1ZjAwZjNkOTQxODVjMjA3In0.OEGS_695C"
                                + "h7KES5Y0wSLLwYX4M-8pjyO-M8_Zoe72Ms",
                        RETAIL,
                        "v1.eyJyIjoiU1lTVEVNIiwiZSI6bnVsbCwicyI6W10sImEiOm51bGwsIngiOjE3OTgxNzEyNjAsImQiOiJhZTdlMzQ"
                                + "2NWVmYjMwYTQwMWUyNDAxMmYwMTg4MGU1ODBkYmNhM2FiZGNmNzgwNDhkM2FhZTNiYTJmODRjNDM2In0.WOagQ6NFz"
                                + "gwjmE39E3FQm60KHBcdAAuw-fX2ItIakEM",
                        TRIGGER,
                        "v1.eyJyIjoiU1lTVEVNIiwiZSI6bnVsbCwicyI6W10sImEiOm51bGwsIngiOjE3OTgxNzEyNjAsImQiOiJjZTQ5MWZ"
                                + "jMzJkMmYyMmFmYWFiNzE1MDkwOTRiYjMzNDhjZjQ5ZWQ3NDgwYTAyYmUyODYwNDUyODNhNGM2N2NjIn0.LuNa_6gwa"
                                + "qgt2GtbjjjkC4p1BJA4_kOgOVcrGYWDp2Y",
                        SIGNAL,
                        "v1.eyJyIjoiU1lTVEVNIiwiZSI6bnVsbCwicyI6W10sImEiOm51bGwsIngiOjE3OTgxNzEyNjAsImQiOiI1MzFkYTh"
                                + "mNDFlZjcwNmFkZWQ5ZTRhMGI0Nzg1YmRmODM5ZDY1YmQ0ZGI0YTcxZTI1NjYyYTE1Mjk2ZTA2MzUzIn0.YZ5z-Plac"
                                + "AzBOb7EDzSZ3YgK5-NxOEoEXxfGTij_wi8");
        for (var entry : expected.entrySet())
            assertThat(send(KEY, HttpMethod.POST, entry.getKey(), BODY))
                    .as(entry.getKey())
                    .isEqualTo(entry.getValue());
        assertThat(send(KEY, HttpMethod.POST, CATALOG, ""))
                .isEqualTo(
                        "v1.eyJyIjoiU1lTVEVNIiwiZSI6bnVsbCwicyI6W10sImEiOm51bGwsIngiOjE3OTgxNzEyNjAsImQiOiI5ODFkZWM"
                                + "yNGZiMTQ2MmQ4NTUxNGRmNjljNzcxMjI4MDhmYTRlYWM4OWVjZjQ0NTZiZTIyNDM1OTZlYmQ4MTMwIn0.0oN-VWtsI"
                                + "ZPKMsWtH9poHPeNVkMDPizyVKJLv7GT3sw");
    }

    @ParameterizedTest
    @CsvSource({
        "GET, /internal/food/commerce/catalog/capture",
        "POST, /internal/food/commerce/catalog/capture?a=1",
        "POST, /internal/food/commerce/catalog/capture/",
        "POST, /internal/food/commerce/catalog",
        "POST, /internal/food/commerce/%63atalog/capture",
        "POST, /internal/other"
    })
    void unlistedRequestsAreNeitherSignedNorSent(String method, String path) {
        assertThatThrownBy(() -> send(KEY, HttpMethod.valueOf(method), path, BODY))
                .isInstanceOf(IllegalStateException.class);
        assertThat(sent).isFalse();
    }

    @Test
    void missingOrShortKeyNeverSendsAnUnsignedRequest() {
        for (var key : new String[] {null, "", "short"}) {
            assertThatThrownBy(() -> send(key, HttpMethod.POST, CATALOG, BODY))
                    .isInstanceOf(FoodScopeCredentials.Rejected.class)
                    .hasMessage("FOOD_SCOPE_KEY_NOT_CONFIGURED");
            assertThat(sent).isFalse();
        }
    }

    private String send(String key, HttpMethod method, String path, String body) throws Exception {
        var interceptor =
                new SystemScopeSigningInterceptor(
                        key, CLOCK, Set.of(CATALOG, RETAIL, TRIGGER, SIGNAL));
        var request = new MockClientHttpRequest(method, URI.create("http://original" + path));
        interceptor.intercept(
                request,
                body.getBytes(StandardCharsets.UTF_8),
                (signed, bytes) -> {
                    sent.set(true);
                    return new MockClientHttpResponse(new byte[0], 200);
                });
        return request.getHeaders().getFirst("X-Food-Scope");
    }
}
