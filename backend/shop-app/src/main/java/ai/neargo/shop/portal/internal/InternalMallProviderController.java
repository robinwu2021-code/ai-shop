package ai.neargo.shop.portal.internal;

import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.port.MallStoreWriter.Provider;
import ai.neargo.shop.commercebridge.PlatstoreCalls;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

/**
 * Private deployment operators use individual credentials, distinct from either service signing
 * key.
 */
@RestController
@Profile("ops")
@ConditionalOnProperty(name = "shop.commerce.mall.handover.enabled", havingValue = "true")
@EnableConfigurationProperties(InternalMallProviderController.Operators.class)
final class InternalMallProviderController {
    @ConfigurationProperties("shop.commerce.mall.handover")
    record Operators(Map<String, String> tokens) {
        Operators {
            tokens = tokens == null ? Map.of() : Map.copyOf(tokens);
        }
    }

    enum Action {
        STATUS,
        PAUSE,
        RESUME,
        HANDOVER,
        IN_FLIGHT,
        RECONCILE
    }

    record Command(
            @NotNull Action action,
            @Positive Long expectedEpoch,
            Provider target,
            @Size(max = 64) String ticketNo,
            @Size(max = 128) String reconciliationRef) {}

    private final PlatstoreCalls mall;
    private final Operators operators;

    InternalMallProviderController(PlatstoreCalls mall, Operators operators) {
        this.mall = mall;
        this.operators = operators;
    }

    @PostMapping("/internal/platstore/providers/{storeNo}")
    ResponseEntity<?> command(
            @PathVariable String storeNo,
            @RequestHeader("X-Mall-Operator") String operator,
            @RequestHeader("X-Mall-Operator-Token") String supplied,
            @Valid @RequestBody Command c) {
        var expected = operators.tokens().get(operator);
        if (expected == null
                || expected.isBlank()
                || !MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.UTF_8),
                        supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (!storeNo.matches("[A-Za-z0-9_-]{1,64}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (!operator.matches("[A-Za-z0-9_.@-]{1,64}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        // Only platstore keeps and changes who may write a store's orders.
        return ResponseEntity.ok(mall.command("writers/" + storeNo, "platstore:writer:change", null, storeNo,
                List.of("MALL_OPERATOR:" + operator), c));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).build();
    }

    @ExceptionHandler(MallException.class)
    ResponseEntity<?> conflict(MallException e) {
        var status = PlatstoreCalls.unavailable(e) ? HttpStatus.SERVICE_UNAVAILABLE
                : "NOT_FOUND".equals(e.code()) ? HttpStatus.NOT_FOUND
                : "INVALID_REQUEST".equals(e.code()) ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        return ResponseEntity.status(status).body(Map.of("reason", e.code()));
    }
}
