package ai.neargo.shop.portal.internal;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.port.MallStoreWriter;
import ai.neargo.commerce.api.port.MallStoreWriter.Provider;
import ai.neargo.commerce.api.port.StoreDirectoryPort;
import ai.neargo.shop.commercebridge.MallRoutingProperties;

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

    private final MallStoreWriter writers;
    private final Operators operators;
    private final StoreDirectoryPort stores;
    private final MallRoutingProperties settings;

    InternalMallProviderController(
            MallStoreWriter writers,
            Operators operators,
            MallRoutingProperties settings,
            StoreDirectoryPort stores) {
        this.stores = stores;
        this.writers = writers;
        this.operators = operators;
        this.settings = settings;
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
        var store = new StoreRef("MAIN", storeNo);
        if (c.action() == Action.STATUS) {
            if (stores.find(store).isEmpty())
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            return ResponseEntity.ok(writers.resolve(store, settings.initial(storeNo)));
        }
        if (c.expectedEpoch() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        long epoch = c.expectedEpoch();
        return switch (c.action()) {
            case PAUSE -> ResponseEntity.ok(writers.pause(store, epoch, operator));
            case RESUME -> ResponseEntity.ok(writers.resume(store, epoch, operator));
            case HANDOVER -> {
                if (c.target() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                yield ResponseEntity.ok(writers.handover(store, epoch, c.target(), operator));
            }
            case IN_FLIGHT -> ResponseEntity.ok(writers.inFlight(store, epoch, 100));
            case RECONCILE -> {
                if (c.ticketNo() == null
                        || c.ticketNo().isBlank()
                        || c.reconciliationRef() == null
                        || c.reconciliationRef().isBlank())
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                writers.reconcile(store, epoch, c.ticketNo(), operator, c.reconciliationRef());
                yield ResponseEntity.noContent().build();
            }
            default -> throw new IllegalStateException();
        };
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).build();
    }

    @ExceptionHandler(MallException.class)
    ResponseEntity<?> conflict(MallException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("reason", e.code()));
    }
}
