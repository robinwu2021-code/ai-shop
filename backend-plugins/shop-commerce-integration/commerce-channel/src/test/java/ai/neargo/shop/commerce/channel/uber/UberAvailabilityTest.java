package ai.neargo.shop.commerce.channel.uber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.spi.commerce.ChannelAvailabilityGateway.Publication;
import ai.neargo.shop.spi.commerce.ChannelAvailabilityGateway.Scope;
import ai.neargo.shop.spi.commerce.ChannelAvailabilityGateway.Status;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.Data;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.Kind;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.Query;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.State;
import ai.neargo.shop.spi.commerce.ChannelAvailabilitySourcePort.StoreMode;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.Identity;
import ai.neargo.shop.spi.commerce.ChannelSourceValidationPort.Owner;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class UberAvailabilityTest {
    private static final String STORE = "00000000-0000-4000-8000-000000000001";

    private Publication publication(StoreMode mode) {
        Scope scope = new Scope("E", "S", "C", "P", STORE, STORE, "rev", "A", "ref");
        Query query = new Query("E", "S", Kind.STORE, "S", Owner.FOOD, mode);
        Data data = new Data(query, State.CLOSED, null, null, "r");
        return new Publication("op", 1, scope, new Identity(STORE, List.of()), null, null, data, "receipt");
    }

    @Test
    void uncertainPauseUsesReadOnlyRecoveryAndNeverConfusesPhysicalClosure() {
        var calls = new ArrayList<String>();
        var json = new ObjectMapper();
        var status = new UberAvailability("P", (method, path, scope, body) -> {
            calls.add(method);
            assertThat(path).isEqualTo("/v1/eats/store/" + STORE + "/status");
            if (method.equals("POST")) {
                assertThat(scope).isEqualTo("eats.store.status.write");
                assertThat(((Map<?, ?>) body).get("status")).isEqualTo("PAUSED");
                throw new IllegalStateException("timeout");
            }
            return new UberApi.Response(200,
                    json.readTree("{\"status\":\"OFFLINE\",\"offlineReason\":\"OUT_OF_MENU_HOURS\"}"));
        });
        var command = publication(StoreMode.ACCEPTING_ORDERS);
        assertThat(status.publish(command).status()).isEqualTo(Status.UNKNOWN);
        assertThat(status.query(command).status()).isEqualTo(Status.UNKNOWN);
        assertThatThrownBy(() -> status.publish(publication(StoreMode.PHYSICAL_OPEN)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).containsExactly("POST", "GET");
    }
}
