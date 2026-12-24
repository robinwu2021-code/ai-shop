package ai.neargo.shop.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 登记表是唯一声明处：Java 常量与 JSON 逐条对齐，矩阵里只出现登记过的端代码与目标代码（AC13）。 */
class RealtimeRegistryTest {

    private final RealtimeRegistry registry = RealtimeRegistry.standard();

    @Test
    @DisplayName("端代码常量与登记表一一对应")
    void clientConstantsMatchRegistry() {
        assertThat(constants(RealtimeClients.class)).isEqualTo(registry.clientCodes());
    }

    @Test
    @DisplayName("业务代码常量与登记表一一对应")
    void bizConstantsMatchRegistry() {
        assertThat(constants(RealtimeBiz.class)).isEqualTo(Set.copyOf(registry.bizCodes()));
    }

    @Test
    @DisplayName("矩阵里的端、允许目标、默认目标都是登记过的")
    void matrixOnlyUsesKnownCodes() {
        Set<String> targets = constants(RealtimeTargets.class);
        for (String code : registry.bizCodes()) {
            var spec = registry.biz(code).orElseThrow();
            assertThat(registry.clientCodes()).as(code).containsAll(spec.clients());
            assertThat(targets).as(code).containsAll(spec.targets());
            if (spec.defaultTarget() != null) assertThat(spec.targets()).as(code).contains(spec.defaultTarget());
            assertThat(spec.ttlSeconds()).as(code).isBetween(1, RealtimeNoticeRules.MAX_TTL_SECONDS);
            assertThat(spec.payload().isEmpty()).as(code + " 只有 MESSAGE 类有载荷结构")
                    .isEqualTo(spec.deliveryClass() != DeliveryClass.MESSAGE);
        }
        targets.forEach(t -> assertThat(registry.targetLimit(t)).as(t).isGreaterThanOrEqualTo(0));
    }

    @Test
    @DisplayName("端代码那一列：收银机能收桌面、门店消息、通知待播、提醒与外带叫号")
    void columnForClient() {
        assertThat(registry.bizCodesFor(RealtimeClients.CASHIER_POS))
                .containsExactlyInAnyOrder(RealtimeBiz.FOOD_TABLE, RealtimeBiz.FOOD_MENU, RealtimeBiz.FOOD_NOTICE,
                        RealtimeBiz.FOOD_REMINDER, RealtimeBiz.FOOD_PICKUP_CALL, RealtimeBiz.STORE_MESSAGE);
        assertThat(registry.bizCodesFor(RealtimeClients.PRINT_AGENT)).containsExactly(RealtimeBiz.PRINT_JOB);
    }

    private static Set<String> constants(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields())
                .filter(f -> Modifier.isStatic(f.getModifiers()) && f.getType() == String.class)
                .map(f -> {
                    try {
                        return (String) f.get(null);
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                    }
                })
                .collect(Collectors.toSet());
    }
}
