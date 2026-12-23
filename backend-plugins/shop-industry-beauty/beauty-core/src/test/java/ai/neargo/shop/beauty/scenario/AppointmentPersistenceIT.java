package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.ScopeDim;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

class AppointmentPersistenceIT extends BeautyExecutionFixture {
    @BeforeEach
    void database() throws Exception {
        initialize("BtyAppointment", "BtyAppointmentItem");
        appointment("A", "S");
        seed("bty_appointment_item", "appointment_item_no", "I", "appointment_no", "A", "sku_no", "SKU",
                "definition_version_no", "DV", "qty", 1, "uom", "COUNT", "sequence_no", 0,
                "requested_personnel_no", "REQUESTED", "execution_snapshot", "{}", "status", "CONFIRMED");
    }
    /** 预约单的直接写只剩到店（改期、改状态走修订，TDD-美业清理旧库链接与旧代码 AC5）：用它验证范围、版本与前态守卫。 */
    private int change(ApplicationContext context, String store, long version, String expected) {
        return (Integer) call(context, "AppointmentMapper", "markArrived", "E", store, "A", version, expected,
                T0, "ACTOR", T0.plusMinutes(1));
    }
    @Test
    void rejectsStaleVersionWrongStoreOrTerminalState() {
        runner().run(context -> {
            assertThat(industryTx(context, () -> change(context, "OTHER", 0, "CONFIRMED"))).isEqualTo(0);
            assertThat(industryTx(context, () -> change(context, "S", 7, "CONFIRMED"))).isEqualTo(0);
            sql.execute("UPDATE bty_appointment SET status='ARRIVED'");
            assertThat(industryTx(context, () -> change(context, "S", 0, "ARRIVED"))).isEqualTo(0);
        });
    }
    @Test
    void marksArrivedOnceAndRejectsArbitraryStatusJumps() {
        runner().run(context -> {
            assertThat(industryTx(context, () -> call(context, "AppointmentMapper", "markArrived", "E", "S", "A", 0L,
                    "CONFIRMED", T0, "ACTOR", T0))).isEqualTo(1);
            assertThat(industryTx(context, () -> call(context, "AppointmentMapper", "markArrived", "E", "S", "A", 1L,
                    "ARRIVED", T0, "ACTOR", T0))).isEqualTo(0);
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("ARRIVED");
            assertThat(sql.queryForObject("SELECT updated_by FROM bty_appointment", String.class)).isEqualTo("ACTOR");
        });
    }
    @Test
    void rollbackPreservesOriginalState() {
        runner().run(context -> {
            assertThatThrownBy(() -> industryTx(context, () -> {
                assertThat(change(context, "S", 0, "CONFIRMED")).isEqualTo(1);
                throw new IllegalStateException("rollback");
            })).hasMessage("rollback");
            assertThat(sql.queryForObject("SELECT hold_no FROM bty_appointment", String.class)).isEqualTo("HOLD");
            assertThat(sql.queryForObject("SELECT version FROM bty_appointment", Long.class)).isZero();
        });
    }
    @Test
    void concurrentSameRevisionHasOnlyOneWinner() {
        runner().run(context -> {
            var start = new CountDownLatch(1);
            try (var workers = Executors.newFixedThreadPool(2)) {
                var futures = List.of(1, 2).stream().map(n -> workers.submit(() -> {
                    start.await();
                    return industryTx(context, () -> change(context, "S", 0, "CONFIRMED"));
                })).toList();
                start.countDown();
                int changed = 0;
                for (var future : futures) {
                    changed += future.get(15, TimeUnit.SECONDS);
                }
                assertThat(changed).isOne();
            }
        });
    }
    @Test
    void realMapperInsertUsesPrimaryAuditAndEntityScope() {
        runner().run(context -> {
            Object item = row("BtyAppointmentItem", "entityNo", "E", "appointmentItemNo", "AUDIT",
                    "appointmentNo", "A", "skuNo", "SKU", "definitionVersionNo", "DV", "qty", BigDecimal.ONE,
                    "uom", "COUNT", "sequenceNo", 1, "executionSnapshot", "{}");
            assertThat(industryTx(context, () -> mapper(context, "AppointmentItemMapper").insert(item))).isOne();
            assertThat(sql.queryForObject("SELECT created_by FROM bty_appointment_item "
                    + "WHERE appointment_item_no='AUDIT'", String.class)).isEqualTo("ACTOR");
            DataScopeContext.set(DataScopeSpec.of(ScopeDim.MERCHANT, Set.of("FOREIGN")));
            assertThat(mapper(context, "AppointmentItemMapper").selectList(null)).isEmpty();
        });
    }
}
