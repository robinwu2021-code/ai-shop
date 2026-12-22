package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.event.ShortageReturnConsumer;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 厨房停做 → 改单一侧自动生成退菜（TDD-餐饮退菜补全）。 */
class ShortageReturnConsumerTest {
    private static final Instant NOW = Instant.parse("2026-12-22T04:00:00Z");
    private final ObjectMapper json = new ObjectMapper();
    private final BusinessReturnService returns = mock(BusinessReturnService.class);
    private final ShortageReturnConsumer consumer = new ShortageReturnConsumer(returns, json);

    private OutboxEnvelope envelope(String action) {
        var source = new DiningServiceEvent("EV1", "E", "S", "B", "TICKET", "T", "L", null, "ST", "MAKE", 1L, action,
                BigDecimal.ONE, "卖完了", "COOK", NOW);
        return new OutboxEnvelope("OUT1", "PLATFORM", "OUT1", "FOOD_KITCHEN_TASK", "T", "DINING_SERVICE_EVENT", 1,
                "FOOD_KITCHEN_TASK:T", 1, json.writeValueAsString(source), NOW);
    }

    @Test
    void onlyVoidIsHandedToReturns() {
        assertThat(FoodOutboxRouting.DELIVERY_TARGETS.get("DINING_SERVICE_EVENT")).containsKey(consumer.handlerId());
        for (String action : new String[] {"START", "READY", "SERVE", "LOSS"})
            assertThat(consumer.handle(envelope(action)).kind()).isEqualTo(DeliveryResult.Kind.SENT);
        verifyNoInteractions(returns);
        assertThat(consumer.handle(envelope("VOID")).kind()).isEqualTo(DeliveryResult.Kind.SENT);
        verify(returns).shortage(new ShortageFact("E", "S", "COOK", "B", "T", "EV1", BigDecimal.ONE, "卖完了"));
    }

    @Test
    void tableBeingSettledIsRetriedAndOtherErrorsSurface() {
        doThrow(BizException.of(ErrorCode.CONFLICT)).when(returns).shortage(any());
        assertThatThrownBy(() -> consumer.handle(envelope("VOID"))).isInstanceOf(RetryableOutboxException.class);
        doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(returns).shortage(any());
        assertThatThrownBy(() -> consumer.handle(envelope("VOID"))).isInstanceOf(BizException.class);
    }
}
