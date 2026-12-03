package ai.neargo.shop.portal.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.port.MallStoreWriter;
import ai.neargo.commerce.api.port.StoreDirectoryPort;
import ai.neargo.shop.commercebridge.MallRoutingProperties;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

class MallProviderHandoverTest {
    @Test
    void rejectsUnknownStoreCredentialsAndUnversionedCommandsBeforeChangingOwnership() {
        var writer = mock(MallStoreWriter.class);
        var stores = mock(StoreDirectoryPort.class);
        var controller =
                new InternalMallProviderController(
                        writer,
                        new InternalMallProviderController.Operators(Map.of("ops", "secret")),
                        new MallRoutingProperties(null, null),
                        stores);
        var status =
                new InternalMallProviderController.Command(
                        InternalMallProviderController.Action.STATUS, null, null, null, null);
        var change =
                new InternalMallProviderController.Command(
                        InternalMallProviderController.Action.HANDOVER,
                        null,
                        MallStoreWriter.Provider.PLATSTORE,
                        null,
                        null);
        assertEquals(
                403,
                assertThrows(
                                ResponseStatusException.class,
                                () -> controller.command("A", "other", "secret", status))
                        .getStatusCode()
                        .value());
        when(stores.find(new StoreRef("MAIN", "A"))).thenReturn(Optional.empty());
        assertEquals(
                404,
                assertThrows(
                                ResponseStatusException.class,
                                () -> controller.command("A", "ops", "secret", status))
                        .getStatusCode()
                        .value());
        assertEquals(
                400,
                assertThrows(
                                ResponseStatusException.class,
                                () -> controller.command("A", "ops", "secret", change))
                        .getStatusCode()
                        .value());
        verifyNoInteractions(writer);
    }
}
