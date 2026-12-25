package ai.neargo.shop.svc;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.scope.FoodScopeCredentials;
import ai.neargo.shop.food.scope.FoodScopeCredentials.Realm;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

class SystemScopedInternalCallsTest {
    private static final String KEY = "synthetic-scope-key-0123456789-0123456789";
    private static final String OLD_KEY = "synthetic-old-scope-key-0123456789-012345";
    private static final String PATH = "/internal/sample/capture";
    private static final byte[] BODY = "{\"entityNo\":\"E\"}".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-12-25T04:00:00Z");

    private final AtomicInteger called = new AtomicInteger();
    private final SystemScopedInternalCalls calls = calls("TOKEN", KEY, OLD_KEY);

    @Test
    void tokenAndSystemScopeAreBothRequired() {
        assertThat(status(calls, "TOKEN", signed(KEY, Realm.SYSTEM, 60))).isEqualTo(200);
        assertThat(status(calls, "TOKEN", signed(OLD_KEY, Realm.SYSTEM, 60))).isEqualTo(200);
        assertThat(called).hasValue(2);

        for (var token : new String[] {null, "", "wrong"})
            assertThat(status(calls, token, signed(KEY, Realm.SYSTEM, 60))).isEqualTo(401);
        for (var scope : new String[] {null, "", "malformed"})
            assertThat(status(calls, "TOKEN", scope)).isEqualTo(401);
        assertThat(status(calls, "TOKEN", signed("another-scope-key-0123456789-0123456789", Realm.SYSTEM, 60)))
                .isEqualTo(401);
        assertThat(status(calls, "TOKEN", signed(KEY, Realm.SYSTEM, -31))).isEqualTo(401);
        assertThat(status(calls, "TOKEN", signed(KEY, Realm.STAFF, 60))).isEqualTo(403);
        assertThat(called).hasValue(2);
    }

    @Test
    void scopeIsBoundToPathAndBody() {
        var scope = signed(KEY, Realm.SYSTEM, 60);
        assertThat(calls.invoke("TOKEN", scope, "/internal/sample/other", BODY, () -> true)
                .getStatusCode().value()).isEqualTo(401);
        assertThat(calls.invoke("TOKEN", scope, PATH, "{\"entityNo\":\"F\"}".getBytes(StandardCharsets.UTF_8),
                () -> true).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void unconfiguredTokenOrKeysRefuseEverything() {
        var scope = signed(KEY, Realm.SYSTEM, 60);
        for (var token : new String[] {null, "", "  "})
            assertThat(status(calls(token, KEY, null), token, scope)).isEqualTo(401);
        assertThat(status(calls("TOKEN", null, null), "TOKEN", scope)).isEqualTo(401);
        assertThat(status(calls("TOKEN", "short", ""), "TOKEN", scope)).isEqualTo(401);
        assertThat(called).hasValue(0);
    }

    @Test
    void businessFailuresKeepTheSharedStatuses() {
        Supplier<?> conflict = () -> { throw BizException.of(ErrorCode.CONFLICT); };
        assertThat(calls.invoke("TOKEN", signed(KEY, Realm.SYSTEM, 60), PATH, BODY, conflict)
                .getStatusCode().value()).isEqualTo(409);
        assertThat(calls.invoke("TOKEN", signed(KEY, Realm.SYSTEM, 60), PATH, BODY, () -> null)
                .getStatusCode().value()).isEqualTo(503);
    }

    private int status(SystemScopedInternalCalls target, String token, String scope) {
        return target.invoke(token, scope, PATH, BODY, called::incrementAndGet).getStatusCode().value();
    }

    private static SystemScopedInternalCalls calls(String token, String key, String previous) {
        return new SystemScopedInternalCalls(token, key, previous, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String signed(String key, Realm realm, long ttl) {
        return FoodScopeCredentials.sign(
                new FoodScopeCredentials.Claims(realm, "E", List.of(), "A", NOW.getEpochSecond() + ttl,
                        FoodScopeCredentials.digest("POST", PATH, BODY)),
                FoodScopeCredentials.key(key));
    }
}
