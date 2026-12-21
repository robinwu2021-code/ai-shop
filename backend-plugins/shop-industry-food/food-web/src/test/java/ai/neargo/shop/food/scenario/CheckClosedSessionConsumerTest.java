package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.event.CheckClosedSessionConsumer;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 预点单离桌后由入桌一侧撤顾客会话（TDD-餐饮点餐主链 §2 M2）。 */
class CheckClosedSessionConsumerTest {
    private final ObjectMapper json = new ObjectMapper();
    private final DiningSessionService sessions = mock(DiningSessionService.class);
    private final CheckClosedSessionConsumer consumer = new CheckClosedSessionConsumer(sessions, json);

    private OutboxEnvelope envelope(String action, String status, String aggregateId) {
        var after = status == null ? null
                : new CheckVO("C1", "A", LocalDate.of(2026, 12, 21), status, "POSTPAY", 2, List.of("T1"), 3);
        var source = new CheckChanged("E", "A", "C1", action, 3, "OP1", null, after, "原因", List.of(), List.of());
        return new OutboxEnvelope("EV1", "PLATFORM", "EV1", "FOOD_CHECK", aggregateId, "FOOD_CHECK_CHANGED", 1,
                "FOOD_CHECK:C1", 3, json.writeValueAsString(source), Instant.parse("2026-12-21T04:00:00Z"));
    }

    @Test
    void routedAsItsOwnHandlerForCheckChanges() {
        assertThat(consumer.handlerId()).isEqualTo(FoodOutboxRouting.CHECK_SESSIONS_HANDLER);
        assertThat(consumer.supports("FOOD_CHECK_CHANGED")).isTrue();
        assertThat(consumer.supports("DINING_ORDER_ACCEPTED")).isFalse();
        assertThat(FoodOutboxRouting.DELIVERY_TARGETS.get("FOOD_CHECK_CHANGED"))
                .containsKey(FoodOutboxRouting.CHECK_SESSIONS_HANDLER);
    }

    @Test
    void checkThatLeftTheTableRevokesItsSessionsAndRedeliveryIsHarmless() {
        for (String status : List.of("VOIDED", "CLOSED", "MERGED"))
            assertThat(consumer.handle(envelope("CLEAR", status, "C1")).kind()).isEqualTo(DeliveryResult.Kind.SENT);
        // 同一个事件再投一次：照样调用，撤会话那边是带条件的更新
        consumer.handle(envelope("CLEAR", "VOIDED", "C1"));
        verify(sessions, times(4)).revokeCheckSessions("E", "A", "C1", "SYSTEM");
    }

    @Test
    void checkStillSeatedKeepsItsSessions() {
        for (String status : List.of("OPEN", "SETTLING"))
            assertThat(consumer.handle(envelope("TRANSFER", status, "C1")).kind()).isEqualTo(DeliveryResult.Kind.SENT);
        assertThat(consumer.handle(envelope("TRANSFER", null, "C1")).kind()).isEqualTo(DeliveryResult.Kind.SENT);
        verifyNoInteractions(sessions);
    }

    @Test
    void eventForAnotherAggregateIsRejected() {
        assertThatThrownBy(() -> consumer.handle(envelope("CLEAR", "VOIDED", "OTHER")))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(sessions);
    }
}
