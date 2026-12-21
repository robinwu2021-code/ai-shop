package ai.neargo.shop.food.api.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.food.dto.PolicyCommands;
import ai.neargo.shop.food.dto.SessionCommands;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 入桌接口新格式的请求体：编号与原请求体平铺在同一层（TDD-餐饮点餐主链 §2 M3）。 */
class SessionCommandsJsonTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void identifierAndOriginalBodyShareOneLevel() {
        var rotate = json.readValue("{\"tableNo\":\"T1\",\"version\":2,\"expiresAt\":\"2026-12-31T00:00:00Z\"}",
                SessionCommands.TableTokenRotate.class);
        assertThat(rotate.tableNo()).isEqualTo("T1");
        assertThat(rotate.token().version()).isEqualTo(2L);

        var authorize = json.readValue("{\"checkNo\":\"C1\",\"sessionNo\":\"S1\",\"version\":4}",
                SessionCommands.Authorize.class);
        assertThat(authorize.checkNo()).isEqualTo("C1");
        assertThat(authorize.grant().sessionNo()).isEqualTo("S1");
        assertThat(authorize.grant().version()).isEqualTo(4L);

        var device = json.readValue("{\"storeNo\":\"A\",\"lifetimeSeconds\":600}",
                SessionCommands.DeviceSessionCreate.class);
        assertThat(device.storeNo()).isEqualTo("A");
        assertThat(device.session().lifetimeSeconds()).isEqualTo(600);
    }

    @Test
    void policyBodyKeepsStoreOptionalAndStillRejectsForgedFields() {
        String policy = "\"timezone\":\"Asia/Shanghai\",\"cutoverMinute\":240,\"effectiveFrom\":\"2026-10-22T12:00:00Z\","
                + "\"payPolicy\":\"POSTPAY\",\"capabilities\":[\"GUEST_AUTO_JOIN\"],\"version\":7}";
        var named = json.readValue("{\"storeNo\":\"A\"," + policy, PolicyCommands.Create.class);
        assertThat(named.storeNo()).isEqualTo("A");
        assertThat(named.policy().capabilities()).containsExactly("GUEST_AUTO_JOIN");
        assertThat(json.readValue("{" + policy, PolicyCommands.Create.class).storeNo()).isNull();
        assertThatThrownBy(() -> json.readValue("{\"actorNo\":\"forged\"," + policy, PolicyCommands.Create.class))
                .isInstanceOf(RuntimeException.class);
    }
}
