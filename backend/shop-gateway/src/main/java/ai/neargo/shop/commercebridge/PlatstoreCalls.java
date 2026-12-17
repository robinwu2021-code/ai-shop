package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.access.AccessDenied;
import ai.neargo.commerce.api.access.AccessStatus;
import ai.neargo.commerce.api.mall.MallException;

import org.springframework.web.util.UriUtils;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * Service-to-service calls to the mall. The host has already authenticated and authorized the person, so these carry
 * only the host's signature and the exact operation. A failed call always throws; it never reads as "no data".
 */
public final class PlatstoreCalls {
    private static final Set<String> UNAVAILABLE =
            Set.of("DEPLOYMENT_UNAVAILABLE", "CHECK_UNAVAILABLE", "MALL_WRITER_DRAINING");
    /** Reads sit behind merchant pages and must fail fast when the mall hangs. */
    private static final Duration READ = Duration.ofSeconds(8);

    private final PlatstoreMallClient client;
    private final JsonMapper json = JsonMapper.builder().build();

    PlatstoreCalls(PlatstoreMallClient client) {
        this.client = client;
    }

    /** The mall could not answer, as opposed to having refused. */
    public static boolean unavailable(MallException failure) {
        return UNAVAILABLE.contains(failure.code());
    }

    public JsonNode query(String name, Object body) {
        return query(name, body, READ);
    }

    private JsonNode query(String name, Object body, Duration timeout) {
        var caller = new PlatstoreMallClient.Caller("ai-shop", "SERVICE", null, null,
                List.of("platstore:query:" + name), List.of());
        return send(caller, "/internal/platform-mall/v1/queries/" + name, body, timeout);
    }

    public <T> T query(String name, Object body, Class<T> type) {
        return read(query(name, body), type);
    }

    <T> T query(String name, Object body, Duration timeout, Class<T> type) {
        return read(query(name, body, timeout), type);
    }

    public JsonNode command(String path, String point, String entity, String store, List<String> actions, Object body) {
        return command(path, point, entity, store, actions, body, PlatstoreMallClient.COMMAND);
    }

    /** {@code path} is relative to {@code /internal/platform-mall/v1/}; the store is part of the signature. */
    JsonNode command(String path, String point, String entity, String store, List<String> actions, Object body,
            Duration timeout) {
        return send(new PlatstoreMallClient.Caller("ai-shop", "SERVICE", entity, store, List.of(point), actions),
                "/internal/platform-mall/v1/" + path, body, timeout);
    }

    JsonNode send(PlatstoreMallClient.Caller caller, String path, Object body, Duration timeout) {
        var reply = client.send(caller, "POST", path, "application/json", json.writeValueAsBytes(body), timeout);
        if (reply.status() == 200 && reply.json().has("result")) return reply.json().get("result");
        var reason = reply.json().path("msg").asString("");
        if (reply.status() == 422) {
            var denied = Arrays.stream(AccessStatus.values()).filter(s -> s.name().equals(reason)).findFirst();
            if (denied.isPresent()) throw new AccessDenied(denied.get());
        }
        throw new MallException(reply.status() != 200 && reason.matches("[A-Z0-9_]{1,80}") ? reason : "CHECK_UNAVAILABLE");
    }

    <T> T read(JsonNode value, Class<T> type) {
        try {
            return value == null || value.isNull() ? null : json.treeToValue(value, type);
        } catch (JacksonException unreadable) {
            throw new MallException("CHECK_UNAVAILABLE");
        }
    }

    static String segment(String value) {
        return UriUtils.encodePathSegment(value, StandardCharsets.UTF_8);
    }
}
