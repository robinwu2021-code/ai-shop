package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DuplicateKeyException;

/**
 * 预约修订的持久层（TDD-美业预约收口行业库 §2.2 B3）：草稿认领为一次变更、按请求键唯一，落定为生效或被拒，
 * 新版生效取代旧版，过期草稿由恢复任务清掉。修订表在行业库。
 */
class AppointmentRevisionPersistenceIT extends BeautyExecutionFixture {
    private static final String H = "h".repeat(64);

    @BeforeEach
    void database() throws Exception {
        initialize("BtyAppointmentArrangement");
        appointment("A", "S");
        draft("P1", 0L);
        draft("P2", 0L);
    }

    private void draft(String preview, long basedOn) {
        seed("bty_appointment_revision", "preview_no", preview, "store_no", "S", "status", "DRAFT",
                "based_on_revision", basedOn, "frozen_plan", "{}", "plan_hash", H,
                "start_at", T0, "end_at", T0.plusHours(1), "expires_at", T0.plusMinutes(5),
                "actor_no", "ACTOR", "actor_realm", "MERCHANT");
    }

    /** 认领：调用者核对过的预约单版本 0，现在是 T0。 */
    private Object claim(ApplicationContext context, String preview, long revision, String action, String change,
            String key) {
        return industryTx(context, () -> call(context, "AppointmentArrangementMapper", "claim", "E", "S", preview, 0L,
                "A", revision, action, change, key, H, 0L, "ACTOR", T0));
    }

    private Object revision(ApplicationContext context, String method, String key, String property) {
        Object row = industryTx(context, () -> call(context, "AppointmentArrangementMapper", method, "E", "S", key));
        return row == null ? null : new BeanWrapperImpl(row).getPropertyValue(property);
    }

    private Object settle(ApplicationContext context, String change, String target, String code) {
        return industryTx(context, () -> call(context, "AppointmentArrangementMapper", "settle", "E", "S", change,
                target, code, target.equals("CONFIRMED") ? "HOLD2" : null, "ACTOR", T0));
    }

    @Test
    void sameStoreActionAndRequestKeyIsClaimedOnce() {
        runner().run(context -> {
            assertThat(claim(context, "P1", 1L, "CHANGE", "CH1", "K".repeat(64))).isEqualTo(1);
            assertThat(revision(context, "selectByChangeForUpdate", "CH1", "status")).isEqualTo("DRAFT");
            assertThat(revision(context, "selectByChangeForUpdate", "CH1", "requestKeyHash")).isEqualTo("K".repeat(64));
            // 同一请求键再认领另一张草稿：唯一键拒绝，调用者按键找原结果
            assertThatThrownBy(() -> claim(context, "P2", 2L, "CHANGE", "CH2", "K".repeat(64)))
                    .isInstanceOf(DuplicateKeyException.class);
            // 别的动作同一个键是另一个请求
            assertThat(claim(context, "P2", 2L, "CANCEL", "CH2", "K".repeat(64))).isEqualTo(1);
            // 已认领的草稿不能再认领
            assertThat(claim(context, "P1", 3L, "CHANGE", "CH3", "L".repeat(64))).isEqualTo(0);
        });
    }

    @Test
    void claimNeedsTheVersionItWasBasedOnAndAnOpenAppointment() {
        runner().run(context -> {
            sql.update("UPDATE bty_appointment SET version=1 WHERE appointment_no='A'");
            assertThat(claim(context, "P1", 1L, "CHANGE", "CH1", "K".repeat(64))).isEqualTo(0); // 预约单已变
            sql.update("UPDATE bty_appointment SET version=0, status='ARRIVED' WHERE appointment_no='A'");
            assertThat(claim(context, "P1", 1L, "CHANGE", "CH1", "K".repeat(64))).isEqualTo(0); // 已到店只能到店后改
            assertThat(claim(context, "P1", 1L, "RECEPTION_CHANGE", "CH1", "K".repeat(64))).isEqualTo(1);
        });
    }

    @Test
    void expiredDraftCannotBeClaimedButCancellationIgnoresExpiry() {
        sql.update("UPDATE bty_appointment_revision SET expires_at=? WHERE preview_no IN ('P1','P2')", T0);
        runner().run(context -> {
            assertThat(claim(context, "P1", 1L, "CHANGE", "CH1", "K".repeat(64))).isEqualTo(0);
            assertThat(claim(context, "P2", 1L, "CANCEL", "CH2", "L".repeat(64))).isEqualTo(1);
        });
    }

    @Test
    void confirmationSupersedesTheOlderVersion() {
        seed("bty_appointment_revision", "appointment_no", "A", "arrangement_revision", 1L, "store_no", "S",
                "status", "CONFIRMED", "action", "CREATE", "based_on_revision", 0L, "change_no", "CH0",
                "start_at", T0, "end_at", T0.plusHours(1));
        runner().run(context -> {
            assertThat(claim(context, "P1", 2L, "CHANGE", "CH1", "K".repeat(64))).isEqualTo(1);
            assertThat(settle(context, "CH1", "CONFIRMED", null)).isEqualTo(1);
            assertThat(revision(context, "selectByChangeForUpdate", "CH1", "holdNo")).isEqualTo("HOLD2");
            assertThat(industryTx(context, () -> call(context, "AppointmentArrangementMapper", "supersedeBefore", "E",
                    "S", "A", 2L, "ACTOR", T0))).isEqualTo(1);
            assertThat(sql.queryForList("SELECT status FROM bty_appointment_revision WHERE appointment_no='A' "
                    + "AND arrangement_revision IS NOT NULL ORDER BY arrangement_revision", String.class))
                    .containsExactly("SUPERSEDED", "CONFIRMED");
            assertThat(settle(context, "CH1", "REJECTED", "LATE")).isEqualTo(0); // 已落定不再改
        });
    }

    @Test
    void rejectionNeedsACodeAndKeepsItsRevisionNumber() {
        runner().run(context -> {
            assertThat(claim(context, "P1", 1L, "CHANGE", "CH1", "K".repeat(64))).isEqualTo(1);
            assertThat(settle(context, "CH1", "REJECTED", null)).isEqualTo(0); // 拒绝要有原因码
            assertThat(settle(context, "CH1", "CONFIRMED", "X")).isEqualTo(0); // 生效不带原因码
            assertThat(settle(context, "CH1", "REJECTED", "CAPACITY_UNAVAILABLE")).isEqualTo(1);
            Object next = industryTx(context, () -> call(context, "AppointmentArrangementMapper", "nextRevision", "E",
                    "S", "A"));
            assertThat(next).isEqualTo(2L); // 被拒的版本保留修订号 1
        });
    }

    @Test
    void recoveryExpiresOnlyUnclaimedDraftsPastTheirExpiry() {
        runner().run(context -> {
            assertThat(claim(context, "P1", 1L, "CHANGE", "CH1", "K".repeat(64))).isEqualTo(1);
            Object early = industryTx(context, () -> call(context, "AppointmentArrangementMapper", "expireDrafts",
                    T0, 10));
            assertThat(early).isEqualTo(0);
            Object due = industryTx(context, () -> call(context, "AppointmentArrangementMapper", "expireDrafts",
                    T0.plusMinutes(10), 10));
            assertThat(due).isEqualTo(1); // 只有没认领的 P2
            assertThat(revision(context, "selectByPreviewForUpdate", "P2", "status")).isEqualTo("EXPIRED");
            assertThat(revision(context, "selectByPreviewForUpdate", "P1", "status")).isEqualTo("DRAFT");
        });
    }
}
