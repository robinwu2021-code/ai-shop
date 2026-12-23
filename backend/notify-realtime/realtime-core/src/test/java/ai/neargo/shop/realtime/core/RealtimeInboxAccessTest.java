package ai.neargo.shop.realtime.core;

import static ai.neargo.shop.realtime.core.RealtimeTestSupport.inboxMapper;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.properties;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.subscriber;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeMailbox.Message;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.RealtimeTarget;
import ai.neargo.shop.realtime.core.inbox.RealtimeInbox;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 收件箱对业务域开的口（TDD-餐饮外带叫号与播报改用收件箱 A4、A5）：真实的 Mapper（H2），时钟可拨。 */
class RealtimeInboxAccessTest {

    private static final Set<String> REMINDER = Set.of(RealtimeBiz.FOOD_REMINDER);
    private static final Set<String> CALL = Set.of(RealtimeBiz.FOOD_PICKUP_CALL);

    private final List<RealtimeNotice> sent = new ArrayList<>();
    private Instant now = Instant.parse("2026-12-23T04:00:00Z");
    private RealtimeInboxAccess access;
    private final RealtimeSubscriber pos1 = subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of());
    private final RealtimeSubscriber pos2 = subscriber(RealtimeClients.CASHIER_POS, "S1", "U2", "D2", Set.of());

    @BeforeEach
    void setUp() throws Exception {
        var clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.systemDefault();
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now;
            }
        };
        access = new RealtimeInboxAccess(new RealtimeInbox(inboxMapper(), clock), sent::add, properties());
    }

    private RealtimeNotice notice(String id, String biz, RealtimeTarget target) {
        return new RealtimeNotice(1, id, biz, "FOOD", "E1", "S1", target, Map.of("text", "提醒 " + id), now, null, null);
    }

    private List<Message> claim(RealtimeSubscriber who, Set<String> codes) {
        return access.claim(who, codes, null, 10);
    }

    @Test
    @DisplayName("落一次、广播一次；重投不再落也不再播；不合登记表的抛出，过了有效期的不落")
    void postIsIdempotent() {
        assertThat(access.post(notice("N1", RealtimeBiz.FOOD_REMINDER, RealtimeTarget.storeAny()))).isEqualTo(1);
        assertThat(access.post(notice("N1", RealtimeBiz.FOOD_REMINDER, RealtimeTarget.storeAny()))).isZero();
        assertThat(sent).hasSize(1);
        assertThatThrownBy(() -> access.post(notice("N2", RealtimeBiz.FOOD_PICKUP_CALL,
                RealtimeTarget.stations(List.of("ST"))))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> access.post(RealtimeNotice.signal("N3", RealtimeBiz.FOOD_NOTICE, "FOOD", "E1", "S1",
                RealtimeTarget.store()))).isInstanceOf(IllegalArgumentException.class);
        var old = notice("N4", RealtimeBiz.FOOD_REMINDER, RealtimeTarget.storeAny());
        now = now.plus(Duration.ofMinutes(11));
        assertThat(access.post(old)).isZero();
        assertThat(sent).hasSize(1);
    }

    @Test
    @DisplayName("任一台：一台领走，另一台领不到；租约过了可以重领，旧凭证失效；同一结果可重复确认")
    void leaseAndToken() {
        access.post(notice("N1", RealtimeBiz.FOOD_REMINDER, RealtimeTarget.storeAny(RealtimeClients.CASHIER_POS)));
        assertThat(claim(subscriber(RealtimeClients.WAITER_POS, "S1", "U3", "O1", Set.of()), REMINDER)).isEmpty();
        assertThat(claim(pos1, CALL)).isEmpty();
        var first = claim(pos1, REMINDER).getFirst();
        assertThat(first.payload()).containsEntry("text", "提醒 N1");
        assertThat(claim(pos2, REMINDER)).isEmpty();
        assertThat(access.ack("E1", "S1", first.inboxNo(), "wrong", "PLAYED")).isFalse();
        now = now.plusSeconds(31);
        assertThat(access.ack("E1", "S1", first.inboxNo(), first.leaseToken(), "PLAYED")).isFalse();
        var second = claim(pos2, REMINDER).getFirst();
        assertThat(second.inboxNo()).isEqualTo(first.inboxNo());
        assertThat(access.ack("E1", "S1", first.inboxNo(), first.leaseToken(), "PLAYED")).isFalse();
        assertThat(access.ack("E1", "S2", second.inboxNo(), second.leaseToken(), "PLAYED")).isFalse();
        assertThat(access.ack("E1", "S1", second.inboxNo(), second.leaseToken(), "PLAYED")).isTrue();
        assertThat(access.ack("E1", "S1", second.inboxNo(), second.leaseToken(), "PLAYED")).isTrue();
        assertThat(access.ack("E1", "S1", second.inboxNo(), second.leaseToken(), "FAILED")).isFalse();
        now = now.plusSeconds(31);
        assertThat(claim(pos1, REMINDER)).isEmpty();
    }

    @Test
    @DisplayName("每一台：各领各的一份；拉取给的内容与推送帧相同")
    void storeGoesToEachReader() {
        access.post(notice("N1", RealtimeBiz.FOOD_PICKUP_CALL, RealtimeTarget.store()));
        var frame = access.pull(pos1, CALL);
        assertThat(frame).singleElement().satisfies(m -> assertThat(m).containsEntry("biz", "FOOD_PICKUP_CALL")
                .containsEntry("noticeId", "N1").containsEntry("text", "提醒 N1").containsKey("inboxNo"));
        assertThat(claim(pos2, CALL)).hasSize(1);
        assertThat(access.pull(pos1, CALL)).isEmpty();
    }

    @Test
    @DisplayName("工位：只有订了的厨显领得到")
    void stationReader() {
        access.post(notice("N1", RealtimeBiz.FOOD_REMINDER, RealtimeTarget.stations(List.of("ST1"))));
        assertThat(claim(subscriber(RealtimeClients.KDS, "S1", "U1", "K0", Set.of()), REMINDER)).isEmpty();
        assertThat(claim(subscriber(RealtimeClients.KDS, "S1", "U1", "K2", Set.of("ST2")), REMINDER)).isEmpty();
        assertThat(claim(subscriber(RealtimeClients.KDS, "S1", "U1", "K1", Set.of("ST1")), REMINDER)).hasSize(1);
    }

    @Test
    @DisplayName("撤回只动同一前缀、没确认的；撤回后没领过的设备也领不到")
    void withdrawByPrefix() {
        access.post(notice("PC:B_1:A", RealtimeBiz.FOOD_PICKUP_CALL, RealtimeTarget.store()));
        access.post(notice("PC:BX1:A", RealtimeBiz.FOOD_PICKUP_CALL, RealtimeTarget.store()));
        assertThat(access.exists("E1", "S1", "PC:B_1:")).isTrue();
        assertThat(access.exists("E1", "S1", "PC:NONE:")).isFalse();
        var mine = access.claim(pos1, CALL, "PC:B_1:A", 10).getFirst();
        access.ack("E1", "S1", mine.inboxNo(), mine.leaseToken(), "PLAYED");
        assertThat(access.withdraw("E1", "S1", "PC:B_1:")).isEqualTo(1);
        assertThat(access.find("E1", "S1", mine.inboxNo()).orElseThrow().status()).isEqualTo("ACKED");
        assertThat(claim(pos2, CALL)).extracting(Message::noticeId).containsExactly("PC:BX1:A");
        assertThat(access.ofNotice("E1", "S1", "PC:B_1:A")).extracting(Message::status)
                .containsExactly("EXPIRED", "ACKED");
    }
}
