package ai.neargo.shop.commerce.channel.uber;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway.AuthorizationContext;
import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway.AuthorizationDeclined;
import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway.AuthorizationQuery;
import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway.RecoveryStatus;
import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway.RevocationContext;
import ai.neargo.shop.spi.commerce.ChannelConnectionIdentityPort.Identity;
import ai.neargo.shop.spi.commerce.ChannelConnectionIdentityPort.Status;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeoutException;

class UberAuthorizationTest {
    private static final String STORE = "62e5f77e-8e9b-4791-8bc2-4724d8026f07";
    private static final String OTHER = "9a427d22-388a-4a97-af67-7ad7f83d03eb";
    private static final String CALLBACK = "https://merchant.example/callback/commerce/UBER/authorization";
    private static final String POS = "/v1/eats/stores/" + STORE + "/pos_data";
    private static final AuthorizationContext CONTEXT = new AuthorizationContext(
            "operation", "entity", "account", "profile", STORE, "owner", "a".repeat(43), "B_APP");
    private final ObjectMapper json = new ObjectMapper();
    private final List<String> calls = new ArrayList<>();
    private final HttpClient client = mock(HttpClient.class);
    private final UberHttp http = new UberHttp("app", "secret+&", true, json, client);
    private final TestVault vault = new TestVault();
    private final UberAuthorization auth = new UberAuthorization(
            "profile", "UBER", "UBER:TW", CALLBACK, "B_APP", http, vault);
    private String listed = STORE;
    private String manager = "app";
    private String binding;
    private boolean enabled = true;
    private boolean canPause = true;
    private String priorMapping;
    private String country = "TW";
    private boolean pending;
    private boolean rejected;
    private String host = "test-api.uber.com";
    private String issuer = "sandbox-login.uber.com";
    private int deleteStatus = 204;
    private int orderStatus = 200;
    private String userScope = "eats.pos_provisioning";
    private boolean lost;

    UberAuthorizationTest() {
        when(client.<byte[]>sendAsync(any(), any())).thenAnswer(invocation -> {
            HttpRequest req = invocation.getArgument(0);
            assertThat(req.timeout().orElseThrow().toSeconds()).isBetween(1L, 10L);
            String path = req.uri().getRawPath();
            String query = req.uri().getRawQuery();
            calls.add(req.method() + " " + path);
            if (path.equals("/oauth/v2/token")) {
                assertThat(req.uri().toString()).isEqualTo("https://" + issuer + "/oauth/v2/token");
                String form = body(req);
                assertThat(form).contains("client_id=app", "client_secret=secret%2B%26");
                if (form.contains("grant_type=authorization_code")) {
                    assertThat(form).contains("code=" + (pending ? "new" : "one") + "%2Buse",
                            "redirect_uri=https%3A%2F%2Fmerchant.example");
                    if (rejected) {
                        return response(400, Map.of("error", "invalid_grant", "error_description", "secret"));
                    }
                    return token("user-token", userScope);
                }
                assertThat(form).contains("grant_type=client_credentials");
                String scope = form.split("scope=")[1].split("&")[0];
                if ((!canPause && scope.equals("eats.store.status.write"))
                        || scope.equals("eats.store.orders.read")) {
                    return response(400, Map.of("error", "invalid_scope"));
                }
                return token("app-" + scope, scope);
            }
            assertThat(req.uri().getHost()).isEqualTo(host);
            String bearer = req.headers().firstValue("Authorization").orElseThrow();
            if (path.equals("/v1/eats/stores")) {
                assertThat(bearer).isEqualTo("Bearer user-token");
                if (query == null) {
                    return response(200, Map.of("stores", List.of(), "next_key", "Q+=/"));
                }
                assertThat(query).isEqualTo("start_key=Q%2B%3D%2F");
                return response(200, Map.of("stores", List.of(Map.of(
                        "store_id", listed, "location", Map.of("country", country),
                        "pos_data", priorMapping == null ? Map.of()
                                : Map.of("integrator_store_id", priorMapping, "integration_enabled", true)))));
            }
            if (path.equals(POS)) {
                if ("GET".equals(req.method())) {
                    assertThat(bearer).isEqualTo("Bearer app-eats.store");
                    return response(200, Map.of("store_id", STORE, "integrator_store_id", binding,
                            "integration_enabled", enabled, "order_manager_client_id", manager,
                            "is_order_manager_pending", pending));
                }
                assertThat(bearer).isEqualTo("Bearer user-token");
                if ("DELETE".equals(req.method())) {
                    return response(deleteStatus, null);
                }
                assertThat(query).startsWith("integrator_store_id=").doesNotContain("is_order_manager");
                binding = query.substring("integrator_store_id=".length());
                assertThat(binding).isNotBlank().doesNotContain("entity", "account");
                if (lost) {
                    return CompletableFuture.failedFuture(new TimeoutException("secret timeout"));
                }
                return response(204, null);
            }
            assertThat(bearer).isEqualTo("Bearer app-eats.order");
            return response(orderStatus, null);
        });
    }

    @Test
    void authorizesOnlyListedStoreAndRechecksOwnershipBeforeRevoke() {
        var start = auth.begin(CONTEXT);
        assertThat(start.authorizationUrl())
                .startsWith("https://sandbox-login.uber.com/oauth/v2/authorize?")
                .contains("state=" + CONTEXT.state(), "scope=eats.pos_provisioning", "response_type=code",
                        "client_id=app", "redirect_uri=https%3A%2F%2Fmerchant.example")
                .doesNotContain("secret");
        assertThat(calls).isEmpty();
        var grant = auth.exchange(CONTEXT, "one+use");
        assertThat(grant.externalAccountRef()).isEqualTo(STORE);
        assertThat(grant.grantedScopes()).containsExactlyInAnyOrder("CATALOG", "ORDER", "AVAILABILITY");
        assertThat(grant.expiresAt()).isAfter(grant.authorizedAt());
        assertThat(grant.toString()).doesNotContain("user-token", "secret", "one+use");
        assertThat(vault.raw).containsOnly((byte) 0);
        var identity = identity(STORE, "entity");
        var proof = auth.verify(identity);
        assertThat(proof.identity()).isEqualTo(identity);
        assertThat(proof.status()).isEqualTo(Status.VERIFIED);
        assertThat(auth.verify(identity(STORE, "foreign")).status()).isNotEqualTo(Status.VERIFIED);
        int before = calls.size();
        assertThat(auth.verify(identity(OTHER, "entity")).status()).isNotEqualTo(Status.VERIFIED);
        assertThat(calls).hasSize(before);
        var wrong = new RevocationContext(
                "revoke", "entity", "account", "profile", OTHER, "granted", grant.credentialRef());
        assertThatThrownBy(() -> auth.revoke(wrong)).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).doesNotContain("DELETE " + POS);
        assertThat(auth.revoke(revoke(grant.credentialRef())).confirmed()).isTrue();
        assertThat(vault.raw).containsOnly((byte) 0);
        assertThat(calls.getLast()).isEqualTo("DELETE " + POS);
    }

    @Test
    void expiredLocalStartCanBeReleasedOnlyBeforeCodeExchange() {
        var future = Instant.now().plusSeconds(30);
        var expired = Instant.now().minusSeconds(30);
        var abandoned = new AuthorizationQuery("op", "entity", "account", "profile", STORE, "owner", "B_APP", false);
        var consumed = new AuthorizationQuery("op", "entity", "account", "profile", STORE, "owner", "B_APP", true);
        assertThat(auth.queryAuthorization(abandoned, future).status()).isEqualTo(RecoveryStatus.UNKNOWN);
        assertThat(auth.queryAuthorization(consumed, expired).status()).isEqualTo(RecoveryStatus.UNKNOWN);
        assertThat(auth.queryAuthorization(abandoned, expired).status()).isEqualTo(RecoveryStatus.TERMINAL_FAILED);
        assertThat(calls).isEmpty();
    }

    @Test
    void revocationRecoveryOnlyReadsTheOriginalBinding() {
        var grant = auth.exchange(CONTEXT, "one+use");
        var query = revoke(grant.credentialRef());
        assertThat(auth.queryRevocation(query).status()).isEqualTo(RecoveryStatus.UNKNOWN);
        enabled = false;
        assertThat(auth.queryRevocation(query).status()).isEqualTo(RecoveryStatus.FOUND);
        binding = "some-other-account";
        assertThat(auth.queryRevocation(query).status()).isEqualTo(RecoveryStatus.UNKNOWN);
        assertThat(calls).doesNotContain("DELETE " + POS);
    }

    @Test
    void rejectsUnlistedStoreBeforeActivation() {
        listed = OTHER;
        assertThatThrownBy(() -> auth.exchange(CONTEXT, "one+use")).isInstanceOf(IllegalStateException.class);
        assertThat(calls).doesNotContain("POST " + POS);
        assertThat(vault.raw).isNull();
    }

    @Test
    void rejectsStoreOutsideThePilotMarket() {
        country = "US";
        assertThatThrownBy(() -> auth.exchange(CONTEXT, "one+use")).isInstanceOf(IllegalStateException.class);
        assertThat(calls).doesNotContain("POST " + POS);
    }

    @Test
    void deniedCodeNeverLeaksCredentialsOrOpensStore() {
        rejected = true;
        assertThatThrownBy(() -> auth.exchange(CONTEXT, "one+use")).isInstanceOf(AuthorizationDeclined.class)
                .hasNoCause().hasMessageNotContaining("secret");
        assertThat(calls).containsExactly("POST /oauth/v2/token");
    }

    @Test
    void reauthorizationReadsExistingBindingWithoutReactivationAndPendingManagerCannotAccept() {
        auth.exchange(CONTEXT, "one+use");
        priorMapping = binding;
        pending = true;
        var grant = auth.exchange(CONTEXT, "new+use");
        assertThat(grant.grantedScopes()).containsExactlyInAnyOrder("CATALOG", "AVAILABILITY");
        assertThat(calls).containsOnlyOnce("POST " + POS);
        binding = "new-account";
        assertThat(auth.revoke(revoke(grant.credentialRef())).confirmed()).isFalse();
        assertThat(calls).doesNotContain("DELETE " + POS);
    }

    @Test
    void neverOverwritesAnotherAccountBinding() {
        priorMapping = "already-bound";
        assertThatThrownBy(() -> auth.exchange(CONTEXT, "one+use")).isInstanceOf(IllegalStateException.class);
        assertThat(calls).doesNotContain("POST " + POS);
    }

    @Test
    void refusesWrongTokenScopeWithoutListingStores() {
        userScope = "eats.store";
        assertThatThrownBy(() -> auth.exchange(CONTEXT, "one+use"))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("user-token");
        assertThat(calls).containsExactly("POST /oauth/v2/token");
    }

    @Test
    void rejectsUnconfirmedActivationAndNeverReplaysOneUseCode() {
        lost = true;
        assertThatThrownBy(() -> auth.exchange(CONTEXT, "one+use"))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("secret").hasNoCause();
        assertThat(calls).containsOnlyOnce("POST " + POS);
    }

    @Test
    void requiresPositiveReadbackEvenAfterSuccessfulPost() {
        enabled = false;
        assertThatThrownBy(() -> auth.exchange(CONTEXT, "one+use")).isInstanceOf(IllegalStateException.class);
        assertThat(calls).containsSubsequence("POST " + POS, "GET " + POS);
    }

    @Test
    void noOrderGrantWithoutNominationAndNoFalseRevoke() {
        manager = "foreign";
        canPause = false;
        var grant = auth.exchange(CONTEXT, "one+use");
        assertThat(grant.grantedScopes()).containsExactly("CATALOG");
        deleteStatus = 503;
        assertThat(auth.revoke(revoke(grant.credentialRef())).confirmed()).isFalse();
    }

    @Test
    void appTokenIsReusedUntilUnauthorizedWithoutRepeatingTheWrite() {
        String path = "/v1/eats/orders/" + STORE + "/deny_pos_order";
        http.request("POST", path, "eats.order", Map.of());
        orderStatus = 401;
        assertThat(http.request("POST", path, "eats.order", Map.of()).status()).isEqualTo(401);
        orderStatus = 204;
        assertThat(http.request("POST", path, "eats.order", Map.of()).status()).isEqualTo(204);
        assertThat(calls).containsExactly("POST /oauth/v2/token", "POST " + path, "POST " + path,
                "POST /oauth/v2/token", "POST " + path);
    }

    @Test
    void productionUsesSeparateIssuerAndApi() {
        issuer = "auth.uber.com";
        host = "api.uber.com";
        var prod = new UberHttp("app", "secret+&", false, json, client);
        assertThat(prod.managerClientId()).isEqualTo("app");
        prod.request("GET", "/v1/eats/orders/" + STORE, "eats.order", null);
        assertThat(calls).containsExactly("POST /oauth/v2/token", "GET /v1/eats/orders/" + STORE);
    }

    @Test
    void rejectsUnsafeDestinationsBeforeObtainingCredentials() {
        for (String path : List.of("//outside.test", "https://other.test/", "/v1/eats/../token",
                "/v2/eats/%2e%2e/token", "/v1/eats/data#fragment")) {
            assertThatThrownBy(() -> http.request("GET", path, "eats.store", null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> http.request("GET", POS, "eats.pos_provisioning", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UberAuthorization("profile", "UBER", "UBER:TW",
                "http://merchant.example", "B_APP", http, vault)).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).isEmpty();
    }

    private static Identity identity(String externalStore, String entity) {
        return new Identity(entity, "store", "account", "profile", STORE, externalStore,
                "UBER:TW", false, 1, 1);
    }

    private static RevocationContext revoke(String credentialRef) {
        return new RevocationContext("revoke", "entity", "account", "profile", STORE, "granted", credentialRef);
    }

    private CompletableFuture<HttpResponse<byte[]>> token(String token, String scope) {
        return response(200, Map.of("access_token", token, "token_type", "Bearer", "expires_in", 3600,
                "scope", scope));
    }

    private CompletableFuture<HttpResponse<byte[]>> response(int status, Object body) {
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body == null ? new byte[0] : json.writeValueAsBytes(body));
        return CompletableFuture.completedFuture(response);
    }

    private static String body(HttpRequest request) {
        var bytes = new StringBuilder();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                bytes.append(UTF_8.decode(buffer));
            }

            @Override
            public void onError(Throwable error) {
                throw new AssertionError(error);
            }

            @Override
            public void onComplete() {}
        });
        return bytes.toString();
    }

    private static final class TestVault implements SecretVault {
        private byte[] saved;
        private byte[] raw;

        @Override
        public SecretRef seal(KeyOwner owner, byte[] bytes) {
            assertThat(owner.namespace()).isEqualTo(SecretNamespace.PLATFORM);
            raw = bytes;
            saved = bytes.clone();
            return new SecretRef(178);
        }

        @Override
        public byte[] open(SecretNamespace namespace, SecretRef ref) {
            assertThat(namespace).isEqualTo(SecretNamespace.PLATFORM);
            assertThat(ref.blobId()).isEqualTo(178);
            raw = saved.clone();
            return raw;
        }
    }
}
