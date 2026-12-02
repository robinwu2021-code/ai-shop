package ai.neargo.shop.spi.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 「能接单 / 已有单照常履约」真值表（TDD-门店状态三维拆分 §2、AC8）。
 *
 * <p>库里的 {@code accepting_orders} 生成列与这里是同一个式子；这张表守的是 Java 那一半，
 * 以及 70110 的 reason 优先级（生命周期 → 下线 → 停业 → 套餐）。
 */
class StoreAvailabilityTest {

    private static StoreState s(String lifecycle, String business, String offline, boolean plan) {
        return StoreState.of(lifecycle, business, null, offline, plan, null);
    }

    @Test
    @DisplayName("能接单 = ACTIVE ∧ OPEN ∧ 未下线 ∧ 非套餐只读")
    void acceptingTruthTable() {
        assertThat(s("ACTIVE", "OPEN", null, false).acceptingOrders()).isTrue();
        assertThat(s("DISABLED", "OPEN", null, false).acceptingOrders()).isFalse();
        assertThat(s("PENDING_OPEN", "OPEN", null, false).acceptingOrders()).isFalse();
        assertThat(s("CLOSED", "OPEN", null, false).acceptingOrders()).isFalse();
        assertThat(s("ACTIVE", "PAUSED", null, false).acceptingOrders()).isFalse();
        assertThat(s("ACTIVE", "OPEN", "V1", false).acceptingOrders()).isFalse();
        assertThat(s("ACTIVE", "OPEN", null, true).acceptingOrders()).isFalse();
    }

    @Test
    @DisplayName("已有单照常履约 = ACTIVE/DISABLED ∧ 未下线；停业与套餐只读不影响履约")
    void servesExistingTruthTable() {
        assertThat(StoreAvailability.servesExistingOrders(s("ACTIVE", "PAUSED", null, true))).isTrue();
        assertThat(StoreAvailability.servesExistingOrders(s("DISABLED", "OPEN", null, false))).isTrue();
        assertThat(StoreAvailability.servesExistingOrders(s("ACTIVE", "OPEN", "V1", false))).isFalse();
        assertThat(StoreAvailability.servesExistingOrders(s("CLOSED", "OPEN", null, false))).isFalse();
        assertThat(StoreAvailability.servesExistingOrders(s("PENDING_OPEN", "OPEN", null, false))).isFalse();
    }

    @Test
    @DisplayName("端口可用度码：接单 ACTIVE / 只服务存量 READONLY / 下线 SUSPENDED / 其余回生命周期")
    void availabilityCode() {
        assertThat(StoreAvailability.code(s("ACTIVE", "OPEN", null, false))).isEqualTo("ACTIVE");
        assertThat(StoreAvailability.code(s("ACTIVE", "PAUSED", null, false))).isEqualTo("READONLY");
        assertThat(StoreAvailability.code(s("ACTIVE", "OPEN", null, true))).isEqualTo("READONLY");
        assertThat(StoreAvailability.code(s("DISABLED", "OPEN", null, false))).isEqualTo("READONLY");
        assertThat(StoreAvailability.code(s("ACTIVE", "OPEN", "V1", false))).isEqualTo("SUSPENDED");
        assertThat(StoreAvailability.code(s("CLOSED", "OPEN", null, false))).isEqualTo("CLOSED");
        assertThat(StoreAvailability.code(s("PENDING_OPEN", "OPEN", null, false))).isEqualTo("PENDING_OPEN");
    }

    @Test
    @DisplayName("70110 的 reason：LIFECYCLE → OFFLINE → PAUSED → PLAN")
    void rejectionReasonPriority() {
        assertThat(StoreAvailability.rejectionReason(s("ACTIVE", "OPEN", null, false))).isNull();
        assertThat(StoreAvailability.rejectionReason(s("DISABLED", "PAUSED", "V1", true))).isEqualTo("LIFECYCLE");
        assertThat(StoreAvailability.rejectionReason(s("ACTIVE", "PAUSED", "V1", true))).isEqualTo("OFFLINE");
        assertThat(StoreAvailability.rejectionReason(s("ACTIVE", "PAUSED", null, true))).isEqualTo("PAUSED");
        assertThat(StoreAvailability.rejectionReason(s("ACTIVE", "OPEN", null, true))).isEqualTo("PLAN");

        assertThatThrownBy(() -> StoreAvailability.requireAcceptingOrders(s("ACTIVE", "PAUSED", null, false)))
                .isInstanceOfSatisfying(BizDetailedException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_NOT_ACCEPTING_ORDERS);
                    assertThat(e.details()).containsEntry("reason", "PAUSED");
                });
    }

    @Test
    @DisplayName("SQL 片段与 Java 定义同口径")
    void servesExistingSql() {
        assertThat(StoreAvailability.servesExistingSql("s"))
                .isEqualTo("(s.status IN ('ACTIVE','DISABLED') AND s.offline_violation_no IS NULL)");
    }
}
