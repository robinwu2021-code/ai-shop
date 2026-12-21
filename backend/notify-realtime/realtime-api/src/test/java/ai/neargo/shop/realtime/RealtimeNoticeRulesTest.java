package ai.neargo.shop.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 发送信息格式 v1 的校验：每个拒收原因各一条（AC13，TDD §2.3.5）。 */
class RealtimeNoticeRulesTest {

    private final RealtimeNoticeRules rules = new RealtimeNoticeRules(RealtimeRegistry.standard());
    private final Instant now = Instant.parse("2026-12-21T10:00:00Z");

    private RealtimeNotice table(RealtimeTarget target) {
        return new RealtimeNotice(1, "EV1:FOOD_TABLE", RealtimeBiz.FOOD_TABLE, "FOOD", "E1", "S1", target, null,
                now, null, null);
    }

    private RealtimeNotice message(RealtimeTarget target, Map<String, Object> payload) {
        return new RealtimeNotice(1, "EV2:MSG", RealtimeBiz.STORE_MESSAGE, "TAKEAWAY", "E1", "S1", target, payload,
                now, null, RealtimeNotice.LEVEL_RING);
    }

    private RejectReason reason(RealtimeNotice n) {
        return rules.check(rules.normalize(n), now).orElse(null);
    }

    @Test
    @DisplayName("合格：桌面刷新按业务对象、门店消息发给门店任一台收银机")
    void accepts() {
        assertThat(reason(table(RealtimeTarget.refs(List.of("CHECK:C1", "TABLE:A05"))))).isNull();
        assertThat(reason(message(RealtimeTarget.storeAny(RealtimeClients.CASHIER_POS),
                Map.of("title", "外卖新单", "text", "美团 #12", "voiceText", "您有新的外卖订单")))).isNull();
    }

    @Test
    @DisplayName("不写目标取默认目标；没有默认目标的必须写")
    void defaultTarget() {
        var kitchen = rules.normalize(new RealtimeNotice(1, "K1", RealtimeBiz.FOOD_KITCHEN, "FOOD", "E1", "S1", null,
                null, now, null, null));
        assertThat(kitchen.target().kind()).isEqualTo(RealtimeTargets.STORE);
        assertThat(kitchen.ttlSeconds()).isEqualTo(60);
        assertThat(reason(table(null))).isEqualTo(RejectReason.TARGET_NOT_ALLOWED);
    }

    @Test
    @DisplayName("每个拒收原因")
    void rejects() {
        var store = RealtimeTarget.store();
        assertThat(reason(new RealtimeNotice(2, "X", RealtimeBiz.FOOD_QUEUE, "FOOD", "E1", "S1", store, null, now,
                null, null))).isEqualTo(RejectReason.VERSION);
        assertThat(reason(new RealtimeNotice(1, "bad id!", RealtimeBiz.FOOD_QUEUE, "FOOD", "E1", "S1", store, null,
                now, null, null))).isEqualTo(RejectReason.FIELDS);
        assertThat(reason(new RealtimeNotice(1, "X", "NOPE", "FOOD", "E1", "S1", store, null, now, null, null)))
                .isEqualTo(RejectReason.UNKNOWN_BIZ);
        assertThat(reason(new RealtimeNotice(1, "X", RealtimeBiz.FOOD_QUEUE, "PRINT", "E1", "S1", store, null, now,
                null, null))).isEqualTo(RejectReason.SOURCE_MISMATCH);
        assertThat(reason(table(RealtimeTarget.devices("D1")))).isEqualTo(RejectReason.TARGET_NOT_ALLOWED);
        assertThat(reason(table(RealtimeTarget.refs(List.of())))).isEqualTo(RejectReason.TARGET_VALUES);
        assertThat(reason(table(new RealtimeTarget(RealtimeTargets.STORE, List.of("x"), List.of()))))
                .isEqualTo(RejectReason.TARGET_VALUES);
        assertThat(reason(table(new RealtimeTarget(RealtimeTargets.REF,
                java.util.stream.IntStream.range(0, 51).mapToObj(i -> "CHECK:" + i).toList(), List.of()))))
                .isEqualTo(RejectReason.TARGET_VALUES);
        assertThat(reason(table(new RealtimeTarget(RealtimeTargets.STORE, List.of(), List.of(RealtimeClients.KDS)))))
                .isEqualTo(RejectReason.CLIENT_NOT_ALLOWED);
        assertThat(reason(new RealtimeNotice(1, "X", RealtimeBiz.FOOD_QUEUE, "FOOD", "E1", "S1", store,
                Map.of("a", "b"), now, null, null))).isEqualTo(RejectReason.PAYLOAD_SHAPE);
        assertThat(reason(message(RealtimeTarget.store(), Map.of("title", "t")))).isEqualTo(RejectReason.PAYLOAD_SHAPE);
        assertThat(reason(message(RealtimeTarget.store(), Map.of("title", "t", "text", "x", "extra", "y"))))
                .isEqualTo(RejectReason.PAYLOAD_SHAPE);
        assertThat(reason(message(RealtimeTarget.store(), Map.of("title", "t", "text", "x".repeat(201)))))
                .isEqualTo(RejectReason.PAYLOAD_SHAPE);
        assertThat(reason(message(RealtimeTarget.store(), Map.of("title", "t", "text", "x",
                "refs", java.util.stream.IntStream.range(0, 50).mapToObj(i -> "R".repeat(90)).toList()))))
                .isEqualTo(RejectReason.PAYLOAD_TOO_LARGE);
        assertThat(rules.check(rules.normalize(table(RealtimeTarget.refs(List.of("CHECK:1")))), now.plusSeconds(61)))
                .contains(RejectReason.EXPIRED);
    }
}
