package ai.neargo.shop.portal.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.port.MallStoreWriter.Provider;
import ai.neargo.shop.commercebridge.PlatstoreCalls;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

class MallProviderHandoverTest {
    private final PlatstoreCalls mall = mock(PlatstoreCalls.class);
    private final InternalMallProviderController controller = new InternalMallProviderController(mall,
            new InternalMallProviderController.Operators(Map.of("ops", "secret")));
    private final InternalMallProviderController.Command change = new InternalMallProviderController.Command(
            InternalMallProviderController.Action.HANDOVER, 3L, Provider.PLATSTORE, "T1", "R1");

    private int refused(String store, String operator, String token) {
        return assertThrows(ResponseStatusException.class, () -> controller.command(store, operator, token, change))
                .getStatusCode().value();
    }

    @Test
    void wrongCredentialsAndMalformedStoresNeverReachTheMall() {
        assertEquals(403, refused("A", "other", "secret"));
        assertEquals(403, refused("A", "ops", "wrong"));
        assertEquals(400, refused("../A", "ops", "secret"));
        verifyNoInteractions(mall);
    }

    @Test
    void theMallReceivesTheCommandWithTheNamedOperator() {
        assertEquals(200, controller.command("A", "ops", "secret", change).getStatusCode().value());
        verify(mall).command("writers/A", "platstore:writer:change", null, "A", List.of("MALL_OPERATOR:ops"), change);
    }

    @Test
    void refusalsAndOutagesKeepTheirMeaning() {
        for (var expected : Map.of("CHECK_UNAVAILABLE", 503, "NOT_FOUND", 404, "INVALID_REQUEST", 400,
                "VERSION_CONFLICT", 409).entrySet())
            assertEquals(expected.getValue(),
                    controller.conflict(new MallException(expected.getKey())).getStatusCode().value());
    }
}
