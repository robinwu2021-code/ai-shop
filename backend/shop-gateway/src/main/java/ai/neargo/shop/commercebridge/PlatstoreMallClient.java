package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.shop.common.RequestLogContext;
import ai.neargo.shop.svc.ServiceLocator;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.context.SignedContext;
import ai.neargo.svc.context.SignedContextCodec;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Only sends a new, signed service request. Browser session cookies and bearer tokens stay at the
 * gateway.
 */
final class PlatstoreMallClient {
    record Caller(
            String operator,
            String realm,
            String entity,
            String store,
            List<String> points,
            List<String> actions) {}

    record Reply(int status, JsonNode json) {}

    private final ServiceLocator locator;
    private final String key;
    private final HttpClient http =
            HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(3))
                    .build();
    private final PlatstoreGuard guard = new PlatstoreGuard(System::nanoTime);
    private final JsonMapper json = JsonMapper.builder().build();

    PlatstoreMallClient(ServiceLocator locator, String key) {
        this.locator = locator;
        this.key = key;
    }

    static final Duration COMMAND = Duration.ofSeconds(30);

    Reply send(Caller who, String method, String path, String contentType, byte[] body) {
        return send(who, method, path, contentType, body, COMMAND);
    }

    Reply send(Caller who, String method, String path, String contentType, byte[] body, Duration timeout) {
        if (key == null || key.isBlank()) throw new MallException("DEPLOYMENT_UNAVAILABLE");
        var base =
                locator.baseUrlOf(ServiceName.PLATSTORE)
                        .orElseThrow(() -> new MallException("DEPLOYMENT_UNAVAILABLE"));
        var attrs = RequestContextHolder.getRequestAttributes();
        var requestId =
                attrs instanceof ServletRequestAttributes servlet
                        ? RequestLogContext.requestId(servlet.getRequest())
                        : null;
        var identity =
                new SignedContext(
                        who.operator(),
                        who.realm(),
                        who.entity(),
                        who.store(),
                        who.points(),
                        requestId == null ? UUID.randomUUID().toString() : requestId,
                        System.currentTimeMillis(),
                        method,
                        path,
                        SignedContextCodec.digest(body),
                        who.actions());
        var encoded = SignedContextCodec.encode(identity);
        var request =
                HttpRequest.newBuilder(URI.create(base + path))
                        .timeout(timeout)
                        .header(SignedContextCodec.HEADER_CONTEXT, encoded)
                        .header(
                                SignedContextCodec.HEADER_SIGNATURE,
                                SignedContextCodec.sign(encoded, key));
        if (contentType != null) request.header("Content-Type", contentType);
        try {
            var response =
                    guard.call(() -> http.send(
                            request.method(method, HttpRequest.BodyPublishers.ofByteArray(body))
                                    .build(),
                            HttpResponse.BodyHandlers.ofByteArray()));
            var result = json.readTree(response.body());
            if (result == null || !result.isObject() || response.statusCode() / 100 == 3)
                throw new MallException("CHECK_UNAVAILABLE");
            return new Reply(response.statusCode(), result);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MallException("CHECK_UNAVAILABLE");
        } catch (IOException | tools.jackson.core.JacksonException e) {
            throw new MallException("CHECK_UNAVAILABLE");
        }
    }
}
