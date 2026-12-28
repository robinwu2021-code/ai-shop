package ai.neargo.shop.commerce.channel.uber;

import static java.nio.charset.StandardCharsets.UTF_8;

import ai.neargo.shop.spi.commerce.ChannelAuthorizationGateway.AuthorizationDeclined;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 商家授权与应用令牌只共用传输。按应用、环境和 scope 隔离缓存，任何写入都不自动重发。 */
final class UberHttp implements UberApi {
    static final String PROVISIONING = "eats.pos_provisioning";
    private static final Set<String> SCOPES = Set.of(
            "eats.store", "eats.store.orders.read", "eats.order", "eats.store.status.write");
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    private final HttpClient client;
    private final ObjectMapper mapper;
    private final String secret;
    private final String api;
    final String origin;
    private final String clientId;

    UberHttp(String clientId, String clientSecret, boolean sandbox, ObjectMapper mapper) {
        this(clientId, clientSecret, sandbox, mapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3)).version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    UberHttp(String clientId, String clientSecret, boolean sandbox, ObjectMapper mapper, HttpClient client) {
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalArgumentException("Uber application credentials required");
        }
        this.clientId = clientId;
        this.secret = clientSecret;
        this.client = client;
        this.mapper = mapper;
        this.api = sandbox ? "https://test-api.uber.com" : "https://api.uber.com";
        this.origin = sandbox ? "https://sandbox-login.uber.com" : "https://auth.uber.com";
    }

    record Token(String access, Instant expiresAt) {
        @Override
        public String toString() {
            return "[REDACTED]";
        }
    }

    static String encode(String text) {
        return URLEncoder.encode(text, UTF_8);
    }

    Token exchange(String code, String callback) {
        return token(PROVISIONING, "grant_type=authorization_code&code=" + encode(code)
                + "&redirect_uri=" + encode(callback));
    }

    private Token token(String scope, String grant) {
        var issued = Instant.now();
        var form = grant + "&client_id=" + encode(clientId) + "&client_secret=" + encode(secret);
        var response = send(HttpRequest.newBuilder(URI.create(origin + "/oauth/v2/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)));
        var data = response.body();
        if (response.status() == 400 && PROVISIONING.equals(scope)
                && "invalid_grant".equals(data.path("error").stringValue(null))) {
            throw new AuthorizationDeclined();
        }
        if (response.status() == 400 && "invalid_scope".equals(data.path("error").stringValue(null))) {
            throw new ScopeDenied();
        }
        var value = data.path("access_token").stringValue(null);
        var duration = data.path("expires_in");
        if (response.status() != 200 || value == null || !value.matches("[A-Za-z0-9._~+/-]+=*")
                || !"Bearer".equalsIgnoreCase(data.path("token_type").stringValue(null))
                || !scope.equals(data.path("scope").stringValue(null))
                || !duration.isIntegralNumber() || !duration.canConvertToInt() || duration.intValue() <= 0) {
            throw new IllegalStateException("Invalid Uber authorization response");
        }
        return new Token(value, issued.plusSeconds(duration.intValue()));
    }

    private static final class ScopeDenied extends IllegalStateException {}

    boolean hasScope(String scope) {
        try {
            applicationToken(scope);
            return true;
        } catch (ScopeDenied denied) {
            // 未获可选权限仍允许发布菜单；网络不确定性不可当作明确的权限拒绝。
            return false;
        }
    }

    private Token applicationToken(String scope) {
        if (!SCOPES.contains(scope)) {
            throw new IllegalArgumentException("Invalid Uber application scope");
        }
        return tokens.compute(scope, (key, cached) ->
                cached != null && cached.expiresAt().isAfter(Instant.now().plusSeconds(60))
                        ? cached : token(scope, "grant_type=client_credentials&scope=" + encode(scope)));
    }

    @Override
    public String managerClientId() {
        return clientId;
    }

    @Override
    public Response request(String method, String path, String scope, Object body) {
        URI uri = endpoint(path);
        var token = applicationToken(scope);
        var response = authorized(method, uri, token.access(), body);
        if (response.status() == 401) {
            tokens.remove(scope, token);
        }
        return response;
    }

    Response provision(String method, String path, String access, Object body) {
        return authorized(method, endpoint(path), access, body);
    }

    private URI endpoint(String path) {
        URI uri = URI.create(path);
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawFragment() != null
                || !path.startsWith("/") || path.startsWith("//")
                || !uri.getRawPath().matches("/v[12]/(eats|delivery)/[a-zA-Z0-9_/-]+")) {
            throw new IllegalArgumentException("Unsafe Uber API path");
        }
        return URI.create(api + path);
    }

    private Response authorized(String method, URI uri, String access, Object body) {
        var payload = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body));
        return send(HttpRequest.newBuilder(uri).header("Authorization", "Bearer " + access)
                .header("Content-Type", "application/json").method(method, payload));
    }

    private Response send(HttpRequest.Builder request) {
        var future = client.sendAsync(request.timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofByteArray());
        try {
            var response = future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            var bytes = response.body();
            JsonNode body = bytes.length == 0 ? mapper.nullNode()
                    : mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
            return new Response(response.statusCode(), body);
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Uber request interrupted");
        } catch (TimeoutException | ExecutionException | JacksonException failure) {
            // 上游响应、异常消息可能含令牌或订单明文。超时后留给原业务操作按原键核对。
            future.cancel(true);
            throw new TransportFailure();
        }
    }
}
