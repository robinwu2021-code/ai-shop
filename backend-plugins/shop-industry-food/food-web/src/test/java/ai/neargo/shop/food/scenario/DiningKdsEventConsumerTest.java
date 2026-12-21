package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.event.DiningKdsEventConsumer;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodDeviceRefresh.Signal;
import ai.neargo.shop.food.spi.DiningOrderChanged;
import ai.neargo.shop.food.spi.InProcessFoodDeviceRefresh;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.shop.spi.food.DiningServiceEvent;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 设备出口（TDD-餐饮域迁移新库 §2.8 D-3）：原始业务事件到达后让相关的屏刷新、按路由打事件单据；
 * 不再写厨显事件表，单据内容直接由事件定格。
 */
class DiningKdsEventConsumerTest {
    private final JsonMapper json = JsonMapper.builder().build();

    private static List<Signal> recording(FoodDeviceRefresh refresh) {
        var signals = new ArrayList<Signal>();
        refresh.listen(signals::add);
        return signals;
    }

    private OutboxEnvelope kitchen(DiningServiceEvent source, String eventNo) {
        return new OutboxEnvelope(eventNo, "PLATFORM", eventNo, "FOOD_KITCHEN_TASK", source.taskNo(),
                source.eventType(), 1, "TASK:" + source.taskNo(), 2, json.writeValueAsString(source),
                source.occurredAt());
    }

    private static DiningServiceEvent action(String action, String qty) {
        return new DiningServiceEvent("FSEV", "E", "S", "BATCH", "TICKET", "TASK", "LINE", "COMP", "ST",
                "MAKE", 1, action, new BigDecimal(qty), "ready", "ACTOR", Instant.parse("2026-10-24T00:00:00Z"));
    }

    @Test
    void custodyHandoverRefreshesItsStation() {
        var refresh = new InProcessFoodDeviceRefresh();
        var signals = recording(refresh);
        var consumer = new DiningKdsEventConsumer(refresh, json);
        var source = new DiningServiceEvent("FSEV", "E", "S", "B", "K", "T", "L", null, "ST", "MAKE", 1,
                "CUSTODY_HANDOVER", BigDecimal.ONE, null, "A", Instant.parse("2026-10-30T00:00:00Z"));
        assertThat(source.eventType()).isEqualTo("DINING_CUSTODY_HANDOVER");
        assertThat(consumer.handle(kitchen(source, "O")).kind()).isEqualTo(DeliveryResult.Kind.SENT);
        assertThat(signals).containsExactly(new Signal("E", "S", FoodDeviceRefresh.KITCHEN, List.of("ST")));
    }

    @Test
    void stationRuntimeEventsNoLongerComeThroughTheOutbox() {
        // 工位开停与语音指令直接发刷新信号，不经发件箱（TDD-Outbox收缩与直接调用 E2）；发件箱里的旧记录拒收
        var consumer = new DiningKdsEventConsumer(new InProcessFoodDeviceRefresh(), json);
        assertThat(consumer.supports("DINING_STATION_RUNTIME_CHANGED")).isFalse();
        var envelope = new OutboxEnvelope("OLD", "PLATFORM", "OLD", "FOOD_STATION_RUNTIME", "ST",
                "DINING_STATION_RUNTIME_CHANGED", 1, "FOOD_STATION:ST", 7, "{}", Instant.parse("2026-10-30T00:00:00Z"));
        assertThatThrownBy(() -> consumer.handle(envelope)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void orderAndCheckEventsRefreshEveryKitchenScreenOfTheStore() {
        var refresh = new InProcessFoodDeviceRefresh();
        var signals = recording(refresh);
        var consumer = new DiningKdsEventConsumer(refresh, json);
        var at = Instant.parse("2026-10-24T00:00:00Z");
        var accepted = new DiningOrderAccepted("BATCH", "E", "S", "CHECK", "ORDER", "SUB",
                LocalDate.of(2026, 10, 24), "PICKUP", at);
        var changed = new DiningOrderChanged("E", "S", "CHECK", "BATCH", "CHG", "RETURN_APPROVED", 4, List.of("L"));
        var check = new CheckChanged("E", "S", "CHECK", "SET_GUESTS", 5, "OP", null, null, null, null, null);
        consumer.handle(new OutboxEnvelope("A", "PLATFORM", "A", "FOOD_BATCH", "BATCH", accepted.eventType(), 1,
                "BATCH:BATCH", 1, json.writeValueAsString(accepted), at));
        consumer.handle(new OutboxEnvelope("B", "PLATFORM", "B", "FOOD_BATCH", "BATCH", changed.eventType(), 1,
                "BATCH:BATCH", 2, json.writeValueAsString(changed), at));
        consumer.handle(new OutboxEnvelope("C", "PLATFORM", "C", "FOOD_CHECK", "CHECK", check.eventType(), 1,
                "FOOD_CHECK:CHECK", 1, json.writeValueAsString(check), at));
        var storeWide = new Signal("E", "S", FoodDeviceRefresh.KITCHEN, List.of());
        assertThat(signals).containsExactly(storeWide, storeWide, storeWide);
    }

    @Test
    void readyRefreshesTheStationWithoutAPrintOwner() {
        // 标签等餐饮接入打印中心再出（D4 E1）；没有打印也照常投递完成
        var refresh = new InProcessFoodDeviceRefresh();
        var signals = recording(refresh);
        var consumer = new DiningKdsEventConsumer(refresh, json);
        assertThat(consumer.handle(kitchen(action("READY", "0.5"), "EV")).kind()).isEqualTo(DeliveryResult.Kind.SENT);
        assertThat(signals).containsExactly(new Signal("E", "S", FoodDeviceRefresh.KITCHEN, List.of("ST")));
    }

    @Test
    void rejectEnvelopeWhoseAggregateDoesNotMatchOriginalBusinessFact() {
        var consumer = new DiningKdsEventConsumer(new InProcessFoodDeviceRefresh(), json);
        var source = new DiningOrderAccepted("BATCH", "E", "S", "CHECK", "ORDER", "SUB",
                LocalDate.of(2026, 10, 24), "PICKUP", Instant.parse("2026-10-24T00:00:00Z"));
        var envelope = new OutboxEnvelope("EV", "PLATFORM", "EV", "FOOD_BATCH", "OTHER", "DINING_ORDER_ACCEPTED", 1,
                "BATCH:BATCH", 1, json.writeValueAsString(source), source.acceptedAt());
        assertThatThrownBy(() -> consumer.handle(envelope)).isInstanceOf(IllegalArgumentException.class);
    }
}
