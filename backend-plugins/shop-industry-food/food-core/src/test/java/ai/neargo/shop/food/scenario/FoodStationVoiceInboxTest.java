package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.ControlReq;
import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.VoiceReceipt;
import ai.neargo.shop.food.mapper.FoodStationRuntimeMapper;
import ai.neargo.shop.food.service.impl.FoodStationRuntimeServiceImpl;
import ai.neargo.shop.food.service.support.StationCallInbox;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 工位语音同时进通用收件箱（TDD-餐饮外带叫号与播报改用收件箱 A6）：新旧两种厨显一起领，只播一次。 */
class FoodStationVoiceInboxTest extends FoodStationRuntimeTest {
    private final FoodNoticeServiceTest.Dial dial = new FoodNoticeServiceTest.Dial();
    private InboxFixture inbox;

    @BeforeEach
    void connect() {
        dial.now = clock.instant();
        inbox = new InboxFixture(dial);
        runtime = service(dial);
        ((FoodStationRuntimeServiceImpl) runtime).setInbox(new StationCallInbox(() -> inbox.port));
    }

    /** 每条隔一秒：指令按创建时刻排先后 */
    private String call(String text) {
        dial.pass(Duration.ofSeconds(1));
        long version = runtime.state("E", "S", "ST").version();
        return runtime.control("E", "S", "ADMIN", "ST", new ControlReq(version, "CALL", "ready", "D", text), text)
                .commandNo();
    }

    private String status(String no) {
        return FoodStationRuntimeMapper.text(commands.command("E", "S", no, false), "status");
    }

    @Test
    void oldAndNewScreensShareOneLease() {
        String first = call("A1"), second = call("A2");
        // 重放同一个请求不多投
        runtime.control("E", "S", "ADMIN", "ST", new ControlReq(0, "CALL", "ready", "D", "A1"), "A1");
        assertThat(inbox.sent).hasSize(2);
        var messages = inbox.pull("KDS", "D", "FOOD_STATION_CALL", "ST");
        assertThat(messages).extracting(m -> m.get("voiceText")).containsExactly("A1", "A2");
        // 新厨显正拿着，旧接口先不发
        assertThat(runtime.claim("E", "S", "BRIDGE", subscription)).isNull();
        inbox.played(messages.getFirst());
        dial.pass(Duration.ofSeconds(31));
        // 第一条播过了，记下来跳过；第二条没播成，旧接口接着播
        var claim = runtime.claim("E", "S", "BRIDGE", subscription);
        assertThat(claim.commandNo()).isEqualTo(second);
        assertThat(status(first)).isEqualTo("PLAYED");
        assertThat(inbox.pull("KDS", "D", "FOOD_STATION_CALL", "ST")).isEmpty();
        runtime.acknowledge("E", "S", "BRIDGE", subscription,
                new VoiceReceipt(second, claim.leaseToken(), "PLAYED", "OK"));
        dial.pass(Duration.ofSeconds(31));
        assertThat(inbox.pull("KDS", "D", "FOOD_STATION_CALL", "ST")).isEmpty();
        assertThat(inbox.statuses()).containsExactly("ACKED", "ACKED");
    }

    /** 收件箱里过了时效：没人领过的旧接口照常发；领走过没回执的说不准播了没有，不再播。 */
    @Test
    void expiredCallsFollowWhetherAnyoneTookThem() {
        String taken = call("A1");
        inbox.pull("KDS", "D", "FOOD_STATION_CALL", "ST");
        String untouched = call("A2");
        dial.pass(Duration.ofMinutes(11));
        assertThat(runtime.claim("E", "S", "BRIDGE", subscription).commandNo()).isEqualTo(untouched);
        assertThat(status(taken)).isEqualTo("UNKNOWN");
    }

    /** 上回没投进收件箱、已由旧接口播过的，同键重放不补投，不然会再播一次。 */
    @Test
    void replayingAPlayedCallDoesNotPostItAgain() {
        inbox.properties.setEnabled(false);
        String no = call("A1");
        var claim = runtime.claim("E", "S", "BRIDGE", subscription);
        runtime.acknowledge("E", "S", "BRIDGE", subscription, new VoiceReceipt(no, claim.leaseToken(), "PLAYED", "OK"));
        inbox.properties.setEnabled(true);
        assertThat(runtime.control("E", "S", "ADMIN", "ST", new ControlReq(0, "CALL", "ready", "D", "A1"), "A1")
                .commandNo()).isEqualTo(no);
        assertThat(inbox.sent).isEmpty();
    }

    @Test
    void anInboxFailureNeverBlocksTheCall() {
        inbox.sql.execute("DROP TABLE rt_inbox");
        assertThat(call("A1")).isNotBlank();
    }
}
