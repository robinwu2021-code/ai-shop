package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.impl.TaskBindingState;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.context.ApplicationContext;

/**
 * 美业柜台先付改走零售门店订单的库表原语（TDD-美业结账改走零售门店订单 S2：R1、R6、R7、R8）。
 * 只验证持久化：交易进度只前进、旧恢复不收新动作、重叠检查看得到、STORE_SALE 绑定与仲裁、推到空绑定版本。
 */
class StoreSalePersistenceIT extends BeautyExecutionFixture {
    @BeforeEach
    void database() throws Exception {
        initialize("BtyServiceSubmission", "BtyTradeBinding", "BtySourceAllocationGuard", "BtyServiceTask");
        workOrder("W", "S");
    }

    private void tradeRow(String number, String action, String state, String storeOrderNo, String appointmentNo) {
        seed("bty_service_submission", "submission_no", number, "store_no", "S", "work_order_no",
                Action.APPOINTMENT_PREPAY.equals(action) ? null : "W", "action", action,
                "request_key_hash", (number + "k").repeat(64).substring(0, 64),
                "payload_hash", "p".repeat(64), "status", "BOUND", "frozen_command", "{\"schemaVersion\":4}",
                "store_order_no", storeOrderNo, "trade_state", state, "appointment_no", appointmentNo);
    }

    private int advance(ApplicationContext context, String from, String to, String storeOrderNo, Long paid,
            String failure) {
        return (int) industryTx(context, () -> call(context, "ServiceSubmissionMapper", "advanceTrade", "E", "SALE",
                from, to, storeOrderNo, paid, failure, T0.plusMinutes(1), "ACTOR"));
    }

    private String state() {
        return sql.queryForObject("SELECT trade_state FROM bty_service_submission WHERE submission_no='SALE'",
                String.class);
    }

    @Test
    void tradeStateOnlyMovesForwardAndKeepsItsStoreOrder() {
        tradeRow("SALE", Action.STORE_SALE, TradeState.PLACING, null, null);
        runner().run(context -> {
            assertThat(advance(context, TradeState.PLACING, TradeState.AWAITING_PAYMENT, "SO1", 0L, null)).isOne();
            assertThat(sql.queryForObject("SELECT store_order_no FROM bty_service_submission", String.class))
                    .isEqualTo("SO1");
            // 过期的前态、后退、同值都不动（重复事件幂等）
            assertThat(advance(context, TradeState.PLACING, TradeState.AWAITING_PAYMENT, "SO1", 0L, null)).isZero();
            assertThat(advance(context, TradeState.AWAITING_PAYMENT, TradeState.PLACING, null, null, null)).isZero();
            assertThat(advance(context, TradeState.AWAITING_PAYMENT, TradeState.AWAITING_PAYMENT, null, 1L, null))
                    .isZero();
            // 门店订单号一经写上不再改
            assertThat(advance(context, TradeState.AWAITING_PAYMENT, TradeState.PAID, "SO2", 100L, null)).isZero();
            assertThat(industryTx(context, () -> call(context, "ServiceSubmissionMapper", "observeTrade", "E", "SALE",
                    TradeState.AWAITING_PAYMENT, 40L, T0.plusMinutes(2), "ACTOR"))).isEqualTo(1);
            assertThat(advance(context, TradeState.AWAITING_PAYMENT, TradeState.PAID, "SO1", 100L, null)).isOne();
            assertThat(advance(context, TradeState.PAID, TradeState.CANCELLED, null, null, null)).isZero();
            assertThat(advance(context, TradeState.PAID, TradeState.REFUNDED, null, null, null)).isOne();
            assertThat(state()).isEqualTo(TradeState.REFUNDED);
            assertThat(sql.queryForObject("SELECT trade_paid_minor FROM bty_service_submission", Long.class))
                    .isEqualTo(100L);
            // 改名期间新旧两列都写
            assertThat(sql.queryForObject("SELECT trade_paid_amount FROM bty_service_submission", Long.class))
                    .isEqualTo(100L);
            assertThat(sql.queryForObject("SELECT status FROM bty_service_submission", String.class))
                    .isEqualTo("BOUND");
        });
    }

    /** 旧包只写了旧列的行：下一次观察不带金额，也把新列补成一样。 */
    @Test
    void observingAnOldRowFillsTheRenamedColumn() {
        tradeRow("SALE", Action.STORE_SALE, TradeState.PAID, "SO1", null);
        sql.update("UPDATE bty_service_submission SET trade_paid_minor=70, trade_paid_amount=NULL");
        runner().run(context -> {
            assertThat(industryTx(context, () -> call(context, "ServiceSubmissionMapper", "observeTrade", "E", "SALE",
                    TradeState.PAID, null, T0.plusMinutes(2), "ACTOR"))).isEqualTo(1);
            assertThat(sql.queryForMap("SELECT trade_paid_minor, trade_paid_amount FROM bty_service_submission"))
                    .containsEntry("trade_paid_minor", 70L).containsEntry("trade_paid_amount", 70L);
        });
    }

    @Test
    void rejectionNeedsFailureCodeAndIsTerminal() {
        tradeRow("SALE", Action.STORE_SALE, TradeState.UNKNOWN, null, null);
        runner().run(context -> {
            assertThat(advance(context, TradeState.UNKNOWN, TradeState.REJECTED, null, null, null)).isZero();
            assertThat(advance(context, TradeState.UNKNOWN, TradeState.REJECTED, null, null, "PRICE_MISMATCH"))
                    .isOne();
            assertThat(advance(context, TradeState.REJECTED, TradeState.AWAITING_PAYMENT, "SO1", 0L, null)).isZero();
            assertThat(sql.queryForObject("SELECT failure_code FROM bty_service_submission", String.class))
                    .isEqualTo("PRICE_MISMATCH");
        });
        assertThatThrownBy(() -> sql.update("UPDATE bty_service_submission SET trade_state='LOST'"))
                .hasMessageContaining("Check constraint");
    }

    @Test
    void lookupsByStoreOrderAndActiveAppointmentPrepay() {
        tradeRow("SALE", Action.STORE_SALE, TradeState.AWAITING_PAYMENT, "SO1", null);
        tradeRow("OLD", Action.APPOINTMENT_PREPAY, TradeState.CANCELLED, "SO2", "AP");
        tradeRow("NEW", Action.APPOINTMENT_PREPAY, TradeState.PAID, "SO3", "AP");
        runner().run(context -> {
            Object sale = call(context, "ServiceSubmissionMapper", "selectByStoreOrder", "E", "SO1");
            assertThat(new BeanWrapperImpl(sale).getPropertyValue("submissionNo")).isEqualTo("SALE");
            assertThat(call(context, "ServiceSubmissionMapper", "selectByStoreOrder", "E", "NOPE")).isNull();
            assertThat(call(context, "ServiceSubmissionMapper", "selectByStoreOrder", "OTHER", "SO1")).isNull();
            var active = (List<?>) industryTx(context, () -> call(context, "ServiceSubmissionMapper",
                    "selectActivePrepayForUpdate", "E", "S", "AP"));
            assertThat(active).singleElement().extracting(row -> new BeanWrapperImpl(row).getPropertyValue(
                    "submissionNo")).isEqualTo("NEW");
        });
    }

    @Test
    void overlapSeesOnlyActiveStoreSales() {
        tradeRow("SALE", Action.STORE_SALE, TradeState.UNKNOWN, null, null);
        tradeRow("DONE", Action.STORE_SALE, TradeState.CANCELLED, "SO9", null);
        // 换装前的旧送审行留在库里，不再占任务
        seed("bty_service_submission", "submission_no", "LEGACY", "store_no", "S", "work_order_no", "W",
                "action", "SUBMIT_SOURCE", "request_key_hash", "l".repeat(64), "payload_hash", "p".repeat(64),
                "status", "RECEIVED", "frozen_command", "{}", "next_retry_at", T0);
        runner().run(context -> {
            var active = (List<?>) industryTx(context, () -> call(context, "ServiceSubmissionMapper",
                    "selectActiveForWorkOrder", "E", "S", "W"));
            assertThat(active).extracting(row -> new BeanWrapperImpl(row).getPropertyValue("submissionNo"))
                    .containsExactly("SALE");
        });
    }

    @Test
    void storeSaleGuardAndBindingKeepManualAndCustomerColumnsEmpty() {
        runner().run(context -> {
            var guards = context.getBean(BeautyMappers.SourceAllocationGuardMapper.class);
            var bindings = context.getBean(BeautyMappers.TradeBindingMapper.class);
            industryTx(context, () -> {
                assertThat(guards.insertStoreSale("E", "G1", "SO1", "BTSL1", new BigDecimal("2"), "COUNT")).isOne();
                assertThat(guards.allocateStoreSaleQuantity("E", "G1", 0L, new BigDecimal("2"), "ACTOR", T0)).isOne();
                assertThat(guards.allocateStoreSaleQuantity("E", "G1", 1L, BigDecimal.ONE, "ACTOR", T0)).isZero();
                assertThat(bindings.insertStoreSale("E", "B1", "SALE", "T", 1L, "SO1", "BTSL1",
                        new BigDecimal("2"), "COUNT", "G1")).isOne();
                return null;
            });
            assertThat(sql.queryForObject("SELECT admission_kind FROM bty_trade_binding", String.class))
                    .isEqualTo("STORE_SALE");
        });
        // 库表约束：STORE_SALE 不带顾客与来源摘要，来源只能是门店订单
        assertThatThrownBy(() -> sql.update("UPDATE bty_trade_binding SET buyer_no='U1'"))
                .hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> sql.update("UPDATE bty_trade_binding SET source_snapshot_hash=?", "h".repeat(64)))
                .hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> sql.update("UPDATE bty_source_allocation_guard SET source_kind='SERVICE_USE'"))
                .hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> sql.update("UPDATE bty_source_allocation_guard SET manual_source_revision=1"))
                .hasMessageContaining("Check constraint");
    }

    private BtyServiceTask task(ApplicationContext context) {
        return (BtyServiceTask) industryTx(context, () -> call(context, "ServiceTaskMapper", "selectScopedForUpdate",
                "E", "S", "T"));
    }

    @Test
    void cancelledSaleLeavesTheTaskOnAnEmptyRevisionThatCountsAsUnbound() {
        task("T", "W");
        sql.update("UPDATE bty_service_task SET status='PENDING', started_at=NULL WHERE task_no='T'");
        seed("bty_trade_binding", "binding_no", "B1", "submission_no", "SALE", "task_no", "T", "binding_revision", 1L,
                "source_kind", "STORE_ORDER", "source_no", "SO1", "source_line_ref", "BTSL1", "qty", 2, "uom", "COUNT",
                "guard_no", "G1", "admission_kind", "STORE_SALE");
        runner().run(context -> {
            var bindings = context.getBean(BeautyMappers.TradeBindingMapper.class);
            assertThat(industryTx(context, () -> TaskBindingState.unbound(task(context), bindings))).isFalse();
            assertThat(industryTx(context, () -> call(context, "ServiceTaskMapper", "advanceToEmptyBinding", "E", "S",
                    "T", 0L, 0L, "ACTOR", T0))).isEqualTo(0);
            assertThat(industryTx(context, () -> call(context, "ServiceTaskMapper", "advanceToEmptyBinding", "E", "S",
                    "T", 0L, 1L, "ACTOR", T0))).isEqualTo(1);
            var moved = task(context);
            assertThat(moved.getBindingRevision()).isEqualTo(2L);
            assertThat(industryTx(context, () -> TaskBindingState.unbound(moved, bindings))).isTrue();
            assertThat(TaskBindingState.unbound(moved, List.of())).isTrue();
            // 空版本上可以再绑：绑到下一版，再切过去
            industryTx(context, () -> bindings.insertStoreSale("E", "B3", "SALE2", "T", 3L, "SO2", "BTSL1",
                    new BigDecimal("2"), "COUNT", "G2"));
            assertThat(industryTx(context, () -> call(context, "ServiceTaskMapper", "switchBindingRevision", "E", "S",
                    "T", 1L, 2L, 3L, "ACTOR", T0))).isEqualTo(1);
            assertThat(industryTx(context, () -> TaskBindingState.unbound(task(context), bindings))).isFalse();
        });
        // 已开工的任务不推
        sql.update("UPDATE bty_service_task SET status='IN_SERVICE', started_at=? WHERE task_no='T'", T0);
        runner().run(context -> assertThat(industryTx(context, () -> call(context, "ServiceTaskMapper",
                "advanceToEmptyBinding", "E", "S", "T", 2L, 3L, "ACTOR", T0))).isEqualTo(0));
    }
}
