package ai.neargo.shop.spi.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class StoreOrderEventTest {

    private final ObjectMapper json = JsonMapper.builder().build();

    @Test
    void onlyTheCallersOwnOrdersAreRead() {
        assertThat(StoreOrderEvent.ofCaller(json, "{\"caller\":\"FOOD\"}", "BEAUTY")).isEmpty();
        assertThat(StoreOrderEvent.ofCaller(json, "{\"caller\":\"beauty\"}", "BEAUTY")).as("区分大小写").isEmpty();
        assertThat(StoreOrderEvent.ofCaller(json, "{\"caller\":null}", "BEAUTY")).isEmpty();
        assertThat(StoreOrderEvent.ofCaller(json, "{}", "BEAUTY")).isEmpty();
        assertThatThrownBy(() -> StoreOrderEvent.ofCaller(json, "不是 JSON", "BEAUTY"))
                .as("坏载荷照旧抛出，由投递方决定重投").isInstanceOf(RuntimeException.class);
    }

    @Test
    void fieldsAreReadByName() {
        var event = StoreOrderEvent.ofCaller(json, """
                {"caller":"FOOD","entityNo":"E1","storeNo":"S1","storeOrderNo":"SO1","userNo":"U1","currency":"TWD",
                 "payAmount":900,"event":"CANCEL","reason":"不要了","refundNo":"RF1","refundOrderNo":"RO1",
                 "refundMinor":300,"refundedMinorTotal":500,"full":true,"新增字段":1}""", "FOOD").orElseThrow();
        assertThat(new Object[] {event.entityNo(), event.storeNo(), event.storeOrderNo(), event.userNo(), event.currency(),
                event.payAmount(), event.event(), event.reason(), event.refundNo(), event.refundOrderNo(),
                event.refundMinor(), event.refundedMinorTotal(), event.full()})
                .containsExactly("E1", "S1", "SO1", "U1", "TWD", 900L, "CANCEL", "不要了", "RF1", "RO1", 300L, 500L, true);
    }

    @Test
    void missingFieldsAreNullOrZero() {
        var event = StoreOrderEvent.ofCaller(json, "{\"caller\":\"FOOD\"}", "FOOD").orElseThrow();
        assertThat(event.storeOrderNo()).isNull();
        assertThat(event.payAmount()).isZero();
        assertThat(event.full()).isFalse();
    }
}
