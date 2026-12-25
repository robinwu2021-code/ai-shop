package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.WalkInVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.job.ReceptionRecoveryJob;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.beauty.service.impl.ReceptionRecovery;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 散客接待（BAPI-048）与它的恢复：真 MySQL、真资源预约引擎。新约与占用在一个行业事务里落定，只有生效或被拒；
 * 接待操作随后挂接。{@code TO_BOOK}（RESOURCE_PENDING）= 预约已在同一事务落定、还没标到店，恢复把它推成
 * {@code TO_ARRIVE}（新约生效）或 {@code REJECTED}（新约被拒）。外部目录、身份、权限是受控夹具。
 */
class WalkInRecoveryIT extends ReceptionFixture {
    /** 锁预约单之后的钩子（参数是预约号）：恢复扫描里让某一张出错、或记下扫到了谁。 */
    volatile Consumer<String> onLock;

    ReceiveWalkInReq walkIn() {
        return walkIn(start);
    }
    ReceiveWalkInReq walkIn(OffsetDateTime at) {
        return new ReceiveWalkInReq("S", "cr1_" + "c".repeat(43), null,
                List.of(new AppointmentItemReq("SKU", 1)), List.of(), at);
    }
    ApplicationContextRunner walkIns() {
        return business().withInitializer(application -> application.getBeanFactory().addBeanPostProcessor(
                BeautyFailureInjection.afterAnyCall(BeautyMappers.AppointmentMapper.class, "selectScopedForUpdate",
                        args -> {
                            var hook = onLock;
                            if (hook != null) { hook.accept((String) args[2]); }
                            return false;
                        }, () -> { })));
    }
    record Stuck(String operationNo, String appointmentNo) { }
    /**
     * 散客接待停在 {@code TO_BOOK}：新约（与占用）已在行业事务里落定、接待操作已挂接，下一步锁预约单时失败
     * （进程在这里断了的样子）。
     */
    Stuck settledWithoutArrival(AssertableApplicationContext c, ReceiveWalkInReq req, String key) {
        failAt = "EXCEPTION";
        try {
            assertThatThrownBy(() -> c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", req, key))
                    .hasMessage("reception-step-rollback");
        } finally {
            failAt = null;
        }
        var row = sql.queryForMap("SELECT operation_no, appointment_no, phase FROM bty_reception_operation "
                + "ORDER BY id DESC LIMIT 1");
        assertThat(row.get("phase")).isEqualTo("TO_BOOK");
        return new Stuck((String) row.get("operation_no"), (String) row.get("appointment_no"));
    }
    /** 散客接待停在「已受理、方案已冻结、还没建预约」：建预约单时整笔回滚。 */
    String receivedOnly(AssertableApplicationContext c, String key) { return receivedOnly(c, key, walkIn()); }
    String receivedOnly(AssertableApplicationContext c, String key, ReceiveWalkInReq req) {
        sql.execute("CREATE TRIGGER fail_root BEFORE INSERT ON bty_appointment FOR EACH ROW "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled root rollback'");
        try {
            assertThatThrownBy(() -> c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", req, key))
                    .isInstanceOf(RuntimeException.class);
        } finally { sql.execute("DROP TRIGGER fail_root"); }
        var row = sql.queryForMap("SELECT operation_no, phase FROM bty_reception_operation ORDER BY id DESC LIMIT 1");
        assertThat(row.get("phase")).isEqualTo("RECEIVED");
        return (String) row.get("operation_no");
    }
    /** 两位技师在 {@link #start} 都被真实的顾客预约占住（之后再回到员工 A 登录）。 */
    void occupyBothTechnicians(AssertableApplicationContext c) {
        var appointments = c.getBean(AppointmentService.class);
        for (var who : List.of(List.of("USR1", "P1"), List.of("USR2", "P2"))) {
            login(LoginUser.consumer(who.get(0), "customer"));
            var p = appointments.previewMyAppointment(who.get(0), new PreviewMyAppointmentReq("S",
                    List.of(new AppointmentItemReq("SKU", 1)), start, who.get(1)));
            assertThat(appointments.createMyAppointment(who.get(0), new CreateMyAppointmentReq(p.previewNo(),
                    List.of(), null), "OCCUPY-" + who.get(1)).status()).isEqualTo("CONFIRMED");
        }
        login(LoginUser.merchant("A", "operator"));
    }
    int count(String query, Object... args) {
        return sql.queryForObject(query, Integer.class, args);
    }

    @Test
    void walkInCreatesOneWorkOrderInOneLocalChangeAndKeepsCallerDataScope() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var service = c.getBean(ReceptionService.class);
            var request = walkIn();
            var first = service.receiveWalkIn("E", "S", "A", request, "WALKIN");
            assertThat(first.operationState()).isEqualTo("SUCCEEDED");
            assertThat(first.workOrder().status()).isEqualTo("OPEN");
            var appointments = c.getBean(AppointmentService.class);
            var detail = appointments.getAppointment("E", "S", "A", first.appointmentNo());
            assertThat(json.valueToTree(detail).path("workOrderNo").asString())
                    .isEqualTo(first.workOrder().workOrderNo());
            assertThat(service.receiveWalkIn("E", "S", "A", request, "WALKIN")).isEqualTo(first);
            var scope = DataScopeSpec.of(ScopeDim.MERCHANT, Set.of("OTHER-DIRECTORY-SCOPE"));
            DataScopeContext.set(scope);
            try {
                var work = c.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A",
                        first.workOrder().workOrderNo());
                assertThat(work.tasks()).hasSize(1);
                assertThat(work.tasks().getFirst().status()).isEqualTo("PENDING");
                assertThat(DataScopeContext.current()).isSameAs(scope);
            } finally {
                DataScopeContext.clear();
            }
            assertThat(sql.queryForList("SELECT status FROM bty_appointment", String.class)).containsExactly("ARRIVED");
            assertThat(sql.queryForList("SELECT timezone FROM bty_appointment", String.class))
                    .containsExactly("Asia/Taipei");
            // 新约就是一行修订（变更号即预约侧操作号），占用确认后挂在预约单上
            assertThat(sql.queryForList("SELECT CONCAT(action,'/',status) FROM bty_appointment_revision",
                    String.class)).containsExactly("CREATE/CONFIRMED");
            assertThat(sql.queryForMap("SELECT b.status, b.is_current FROM rsv_booking b "
                    + "JOIN bty_appointment a ON a.hold_no=b.hold_no")).containsEntry("status", "CONFIRMED");
            assertThat(sql.queryForObject("SELECT appointment_operation_no FROM bty_reception_operation",
                    String.class)).isEqualTo(sql.queryForObject("SELECT change_no FROM bty_appointment_revision",
                    String.class));
            assertThat(sql.queryForList("SELECT work_order_no FROM bty_work_order", String.class))
                    .containsExactly(first.workOrder().workOrderNo());
        });
    }

    @Test void createCrossingResourceStartCannotAcceptCommand() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            String operationNo = receivedOnly(c, "HEAD-WAIT");
            var original = sql.queryForMap("SELECT * FROM bty_reception_operation");
            // 恢复发生在跨过（含前置缓冲的）开始之后：不建预约、不占资源，要求改约
            revokedActor = "A";
            clockAt = start.minusMinutes(3).toInstant();
            login(LoginUser.merchant("B", "second"));
            var result = c.getBean(ServiceOperationRecoveryService.class).recoverOperation("E", "S", "B", operationNo);
            assertThat(result.state()).isEqualTo("PENDING");
            assertThat(result.failureCode()).isEqualTo("ARRIVAL_REQUIRES_RESCHEDULE");
            for (String table : List.of("bty_appointment", "bty_appointment_revision", "rsv_booking")) {
                assertThat(count("SELECT COUNT(*) FROM " + table)).as(table).isZero();
            }
            var latest = sql.queryForMap("SELECT * FROM bty_reception_operation");
            for (String field : List.of("operation_no", "actor_no", "key_hash", "request_hash", "frozen_payload",
                    "derived_key_hash", "appointment_no", "appointment_operation_no")) {
                assertThat(latest.get(field)).isEqualTo(original.get(field));
            }
            assertThat(latest.get("phase")).isEqualTo("RECEIVED");
        });
    }
    @Test void openPendingCrossingResourceStartCannotCreateScope() {
        walkIns().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            sql.execute("CREATE TRIGGER fail_draft BEFORE INSERT ON bty_service_submission FOR EACH ROW "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled scope rollback'");
            try {
                assertThatThrownBy(() -> c.getBean(ReceptionService.class)
                        .receiveWalkIn("E", "S", "A", walkIn(), "CROSS-START")).isInstanceOf(RuntimeException.class);
            } finally { sql.execute("DROP TRIGGER fail_draft"); }
            var original = sql.queryForMap("SELECT * FROM bty_reception_operation");
            assertThat(original.get("phase")).isEqualTo("TO_OPEN");
            // 开单第二步（预约记上工单号）已提交，第三步（建工单）回滚
            assertThat(sql.queryForObject("SELECT work_order_no FROM bty_appointment", String.class)).isNotBlank();
            var reserved = c.getBean(AppointmentService.class)
                    .getAppointment("E", "S", "A", (String) original.get("appointment_no"));
            assertThat(json.valueToTree(reserved).has("workOrderNo")).isFalse();
            // 恢复开始时还在开始之前，锁住预约单之后跨过了（含前置缓冲的）开始：撤销工单号标记，要求改约
            clockAt = start.minusMinutes(3).minusSeconds(1).toInstant();
            onLock = appointment -> clockAt = start.minusMinutes(3).toInstant();
            var recovered = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", (String) original.get("operation_no"));
            onLock = null;
            assertThat(recovered.state()).isEqualTo("PENDING");
            assertThat(recovered.failureCode()).isEqualTo("ARRIVAL_REQUIRES_RESCHEDULE");
            for (String table : List.of("bty_work_order", "bty_service_task",
                    "bty_service_submission")) {
                assertThat(count("SELECT COUNT(*) FROM " + table)).as(table).isZero();
            }
            var latest = sql.queryForMap("SELECT * FROM bty_reception_operation");
            for (String field : List.of("operation_no", "actor_no", "key_hash", "request_hash", "frozen_payload",
                    "appointment_no", "appointment_operation_no")) {
                assertThat(latest.get(field)).isEqualTo(original.get(field));
            }
            assertThat(latest.get("phase")).isEqualTo("TO_OPEN");
            assertThat(sql.queryForObject("SELECT work_order_no FROM bty_appointment", String.class)).isNull();
            // 普通开单（BAPI-052）照它自己的「结束前」规则，与散客接待冻结的开始时间无关
            long revision = sql.queryForObject("SELECT version FROM bty_appointment", Long.class);
            var ordinary = c.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A",
                    recovered.appointmentNo(), new OpenAppointmentWorkOrderReq(revision, List.of()), "ORDINARY-052");
            assertThat(ordinary.operationState()).isEqualTo("SUCCEEDED");
        });
    }
    @ParameterizedTest
    @ValueSource(strings = {"prd_service_definition", "ind_store_policy"})
    void changedLocalDefinitionBeforeCreateDoesNotReserveResources(String changedHead) {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            String operationNo = receivedOnly(c, "CHANGED-HEAD");
            var original = sql.queryForMap("SELECT * FROM bty_reception_operation");
            sql.update("UPDATE " + changedHead + " SET status='DISABLED',version=version+1");
            // 服务定义：停用即不再是「现在的定义」，按版本号的乐观核对不通过
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", operationNo)).isInstanceOf(BizException.class);
            assertThat(count("SELECT COUNT(*) FROM rsv_booking")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_appointment")).isZero();
            var latest = sql.queryForMap("SELECT * FROM bty_reception_operation");
            assertThat(latest.get("phase")).isEqualTo("RECEIVED");
            assertThat(latest.get("frozen_payload")).isEqualTo(original.get("frozen_payload"));
            assertThat(latest.get("derived_key_hash")).isEqualTo(original.get("derived_key_hash"));
        });
    }
    @Test void slowBatchRetainsPerItemLeaseAndCompletionBackoff() {
        walkIns().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var first = settledWithoutArrival(c, walkIn(), "SLOW-1");
            var second = settledWithoutArrival(c, walkIn(), "SLOW-2");
            sql.update("UPDATE bty_reception_operation SET next_retry_at=?", T0);
            clockAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(2);
            Instant initial = clockAt;
            List<LocalDateTime> claimedLeases = new ArrayList<>();
            // 每一张处理得慢：租约按各自认领时刻起算，不是整批共用一个
            onLock = appointment -> {
                claimedLeases.add(sql.queryForObject("SELECT lease_until FROM bty_reception_operation "
                        + "WHERE appointment_no=?", LocalDateTime.class, appointment));
                clockAt = clockAt.plusSeconds(appointment.equals(first.appointmentNo()) ? 31 : 61);
                if (appointment.equals(second.appointmentNo())) { throw new IllegalStateException("broken"); }
            };
            SecurityContextHolder.clearContext();
            var run = new ReceptionRecoveryJob(c.getBean(ReceptionRecovery.class)).run(null);
            onLock = null;
            assertThat(run.status()).isEqualTo(JobStatus.FAILED);
            assertThat(run.detail()).contains("attempted=2 completed=0 pending=1 failed=1");
            assertThat(run.error()).isEqualTo("RECEPTION_RECOVERY_FAILED");
            assertThat(claimedLeases).containsExactly(LocalDateTime.ofInstant(initial.plusSeconds(30), ZoneOffset.UTC),
                    LocalDateTime.ofInstant(initial.plusSeconds(61), ZoneOffset.UTC));
            // 第一张推进到「待标到店」，不再排自动重试；第二张出错，按它自己完成的时刻退避 60 秒
            assertThat(sql.queryForMap("SELECT phase, next_retry_at FROM bty_reception_operation WHERE operation_no=?",
                    first.operationNo())).containsEntry("phase", "TO_ARRIVE").containsEntry("next_retry_at", null);
            assertThat(sql.queryForObject("SELECT next_retry_at FROM bty_reception_operation WHERE operation_no=?",
                    LocalDateTime.class, second.operationNo()))
                    .isEqualTo(LocalDateTime.ofInstant(initial.plusSeconds(152), ZoneOffset.UTC));
            assertThat(count("SELECT COUNT(*) FROM bty_reception_operation WHERE lease_until IS NOT NULL")).isZero();
        });
    }
    @Test void confirmedWalkInCreatesOneAppointmentScope() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var service = c.getBean(ReceptionService.class);
            WalkInVO result = assertDoesNotThrow(() -> service.receiveWalkIn("E", "S", "A", walkIn(), "WALK"));
            assertThat(result.operationState()).isEqualTo("SUCCEEDED");
            assertThat(result.startAt()).isEqualTo(start);
            assertThat(result.workOrder().status()).isEqualTo("OPEN");
            assertThat(result.workOrder().sourceState()).isEqualTo("UNBOUND");
            assertThat(result.workOrder().taskNos()).hasSize(1);
            for (String table : List.of("bty_appointment", "bty_work_order",
                    "bty_service_task", "bty_service_submission", "rsv_booking")) {
                assertThat(count("SELECT COUNT(*) FROM " + table)).as(table).isOne();
            }
            assertThat(service.receiveWalkIn("E", "S", "A", walkIn(), "WALK")).isEqualTo(result);
            var detail = c.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A",
                    result.workOrder().workOrderNo());
            assertThat(detail.tasks().getFirst().status()).isEqualTo("PENDING");
            assertThat(detail.tasks().getFirst().actualStartedAt()).isNull();
            assertThat(detail.tasks().getFirst().steps()).isEmpty();
            assertThat(detail.tasks().getFirst().participations()).isEmpty();
            String saved = sql.queryForObject("SELECT result FROM bty_reception_operation WHERE operation_no=?",
                    String.class, result.operationNo());
            assertThat(json.readTree(saved).path("workOrder").path("workOrderNo").asString())
                    .isEqualTo(result.workOrder().workOrderNo());
        });
    }
    @Test void operationQueryIsPureScopedReadAndSecondEmployeeRecoversOriginal() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var pending = settledWithoutArrival(c, walkIn(), "RECOVER");
            String frozen = sql.queryForObject(
                    "SELECT frozen_payload FROM bty_reception_operation WHERE operation_no=?",
                    String.class, pending.operationNo());
            var query = c.getBean(ServiceOperationQueryService.class);
            var state = assertDoesNotThrow(() -> query.getOperation("E", "S", "A", pending.operationNo()));
            assertThat(state.state()).isEqualTo("PENDING"); assertThat(state.action()).isEqualTo("RECEIVE_WALK_IN");
            // 查询是纯读：阶段不动
            assertThat(sql.queryForObject("SELECT phase FROM bty_reception_operation", String.class))
                    .isEqualTo("TO_BOOK");
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            var result = assertDoesNotThrow(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", pending.operationNo()));
            assertThat(result.state()).isEqualTo("SUCCEEDED");
            assertThat(result.operationNo()).isEqualTo(pending.operationNo());
            assertThat(sql.queryForObject("SELECT actor_no FROM bty_reception_operation WHERE operation_no=?",
                    String.class, pending.operationNo())).isEqualTo("A");
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isOne();
            // 恢复不重做新约：还是那一次变更、那一条占用；标到店的是现在的员工
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision WHERE change_no IS NOT NULL")).isOne();
            assertThat(count("SELECT COUNT(*) FROM rsv_booking")).isOne();
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("ARRIVED");
            assertThat(json.readTree(sql.queryForObject(
                    "SELECT frozen_payload FROM bty_reception_operation WHERE operation_no=?", String.class,
                    pending.operationNo())).path("appointmentKey"))
                    .isEqualTo(json.readTree(frozen).path("appointmentKey"));
            assertThatThrownBy(() -> query.getOperation("E", "OTHER", "B", pending.operationNo()))
                    .isInstanceOf(BizException.class);
            allowed = false;
            assertThatThrownBy(() -> query.getOperation("E", "S", "B", pending.operationNo()))
                    .isInstanceOf(BizException.class);
        });
    }
    @Test void slotTakenAfterMatchingRejectsWalkInFinally() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            receivedOnly(c, "REJECT");
            occupyBothTechnicians(c);
            // 冻结的方案已被别人占住：新约在引擎里被拒，预约单作废、不留占用，接待操作终结为被拒
            var rejected = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "REJECT");
            assertThat(rejected.operationState()).isEqualTo("REJECTED");
            assertThat(rejected.recoveryAction()).isNull();
            assertThat(rejected.workOrder()).isNull();
            assertThat(sql.queryForMap("SELECT status, hold_no FROM bty_appointment WHERE appointment_no=?",
                    rejected.appointmentNo())).containsEntry("status", "CANCELLED").containsEntry("hold_no", null);
            assertThat(sql.queryForObject("SELECT reject_code FROM bty_appointment_revision WHERE appointment_no=?",
                    String.class, rejected.appointmentNo())).isEqualTo("CAPACITY_UNAVAILABLE");
            assertThat(count("SELECT COUNT(*) FROM rsv_booking WHERE source_no=?", rejected.appointmentNo())).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
            assertThat(c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "REJECT"))
                    .isEqualTo(rejected);
        });
    }
    @Test void recoveryJobProjectsSettledRejectionAsCompleted() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            receivedOnly(c, "RESERVE-REJECT");
            occupyBothTechnicians(c);
            var pending = settledWithoutArrival(c, walkIn(), "RESERVE-REJECT");
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment WHERE appointment_no=?", String.class,
                    pending.appointmentNo())).isEqualTo("CANCELLED");
            sql.update("UPDATE bty_reception_operation SET next_retry_at=?", T0);
            SecurityContextHolder.clearContext();
            var run = new ReceptionRecoveryJob(c.getBean(ReceptionRecovery.class)).run(null);
            assertThat(run.status()).isEqualTo(JobStatus.SUCCESS);
            assertThat(run.detail()).contains("attempted=1 completed=1 pending=0 failed=0");
            assertThat(sql.queryForMap("SELECT phase, failure_code FROM bty_reception_operation WHERE operation_no=?",
                    pending.operationNo())).containsEntry("phase", "REJECTED")
                    .containsEntry("failure_code", "RESOURCE_REJECTED");
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
        });
    }
    @Test void backgroundProjectsSettledCreateToArrivalPendingWithoutArriving() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var pending = settledWithoutArrival(c, walkIn(), "BACKGROUND");
            sql.update("UPDATE bty_reception_operation SET next_retry_at=?", T0);
            SecurityContextHolder.clearContext();
            assertThat(c.getBean(ReceptionRecovery.class).scan()).isOne();
            // 后台只把落定的新约投影到接待操作上；标到店、开单要等有权限的员工来恢复
            assertThat(sql.queryForObject("SELECT phase FROM bty_reception_operation WHERE operation_no=?",
                    String.class, pending.operationNo())).isEqualTo("TO_ARRIVE");
            assertThat(sql.queryForMap("SELECT status, checked_in_at FROM bty_appointment WHERE appointment_no=?",
                    pending.appointmentNo())).containsEntry("status", "CONFIRMED").containsEntry("checked_in_at", null);
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
            assertThat(c.getBean(ReceptionRecovery.class).scan()).isZero();
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            assertThat(c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", pending.operationNo()).state()).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("ARRIVED");
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isOne();
        });
    }
    @Test
    void expectedRecoveryFailureEmitsAttributedWarningAndKeepsIntentRecoverable() {
        var logger = (Logger) LoggerFactory.getLogger(ReceptionRecovery.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            walkIns().run(c -> {
                login(LoginUser.merchant("A", "operator"));
                var pending = settledWithoutArrival(c, walkIn(), "EXPECTED-WARNING");
                String originalSql = "SELECT key_hash,request_hash,derived_key_hash,appointment_operation_no,"
                        + "SHA2(frozen_payload,256) AS payload_hash FROM bty_reception_operation WHERE operation_no=?";
                var original = sql.queryForMap(originalSql, pending.operationNo());
                String changeSql = "SELECT change_no,status,hold_no FROM bty_appointment_revision ORDER BY id";
                var changes = sql.queryForList(changeSql);
                sql.update("UPDATE bty_reception_operation SET next_retry_at=?", T0);
                clockAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(2);
                onLock = appointment -> { throw new IllegalStateException("unavailable original"); };
                SecurityContextHolder.clearContext();
                var recovery = c.getBean(ReceptionRecovery.class);
                assertThat(recovery.scan()).isOne();
                var warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
                assertThat(warnings).hasSize(1);
                var warning = warnings.getFirst();
                assertThat(warning.getLoggerName()).isEqualTo(ReceptionRecovery.class.getName());
                assertThat(warning.getMessage()).isEqualTo("Reception reconciliation deferred operation={} failure={}");
                assertThat(warning.getArgumentArray()).containsExactly(pending.operationNo(), "IllegalStateException");
                assertThat(warning.getFormattedMessage()).isEqualTo("Reception reconciliation deferred operation="
                        + pending.operationNo() + " failure=IllegalStateException");
                assertThat(warning.getFormattedMessage())
                        .doesNotContain("cr1_", "EXPECTED-WARNING", "unavailable original");
                assertThat(warning.getThrowableProxy()).isNull();
                var failed = sql.queryForMap("SELECT phase,failure_code,lease_until FROM bty_reception_operation "
                        + "WHERE operation_no=?", pending.operationNo());
                assertThat(failed.get("phase")).isEqualTo("TO_BOOK");
                assertThat(failed.get("failure_code")).isNull();
                assertThat(failed.get("lease_until")).isNull();
                assertThat(count("SELECT TIMESTAMPDIFF(SECOND,?,next_retry_at) FROM bty_reception_operation "
                        + "WHERE operation_no=?", LocalDateTime.ofInstant(clockAt, ZoneOffset.UTC),
                        pending.operationNo())).isEqualTo(60);
                assertThat(sql.queryForMap(originalSql, pending.operationNo())).isEqualTo(original);
                assertThat(sql.queryForList(changeSql)).isEqualTo(changes);
                assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
                assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
                assertThat(recovery.scan()).isZero();

                onLock = null;
                clockAt = clockAt.plusSeconds(61);
                assertThat(recovery.scan()).isOne();
                assertThat(sql.queryForMap("SELECT phase, lease_until FROM bty_reception_operation "
                        + "WHERE operation_no=?", pending.operationNo())).containsEntry("phase", "TO_ARRIVE")
                        .containsEntry("lease_until", null);
                assertThat(sql.queryForMap(originalSql, pending.operationNo()).get("appointment_operation_no"))
                        .isEqualTo(original.get("appointment_operation_no"));
                assertThat(sql.queryForList(changeSql)).isEqualTo(changes);
                assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
                login(LoginUser.merchant("A", "operator"));
                assertThat(c.getBean(ServiceOperationRecoveryService.class)
                        .recoverOperation("E", "S", "A", pending.operationNo()).state()).isEqualTo("SUCCEEDED");
                assertThat(count("SELECT COUNT(*) FROM bty_reception_operation")).isOne();
                assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isOne();
                assertThat(sql.queryForList(changeSql)).isEqualTo(changes);
                assertThat(appender.list.stream().filter(event -> event.getLevel() == Level.WARN)).hasSize(1);
            });
        } finally {
            SecurityContextHolder.clearContext();
            clockAt = null;
            onLock = null;
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test void resourceProjectionsAreBatchedByFifty() {
        walkIns().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            for (int i = 0; i < 60; i++) {
                settledWithoutArrival(c, walkIn(start.plusMinutes(30L * i)), "ROTATE" + i);
            }
            sql.update("UPDATE bty_reception_operation SET next_retry_at=?", T0);
            List<String> projected = new ArrayList<>();
            onLock = projected::add;
            SecurityContextHolder.clearContext();
            var recovery = c.getBean(ReceptionRecovery.class);
            assertThat(recovery.scan()).isEqualTo(50);
            assertThat(recovery.scan()).isEqualTo(10);
            assertThat(recovery.scan()).isZero();
            assertThat(projected).hasSize(60).doesNotHaveDuplicates();
            assertThat(count("SELECT COUNT(*) FROM bty_reception_operation WHERE phase='TO_ARRIVE'")).isEqualTo(60);
            assertThat(count("SELECT COUNT(*) FROM bty_reception_operation WHERE lease_until IS NOT NULL")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
        });
    }
    @Test void openOperationRecoveryRetainsOriginalNamespace() {
        business().run(c -> {
            var appointment = create(c);
            login(LoginUser.merchant("A", "operator"));
            var arrived = c.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(appointment.appointmentNo(), appointment.revision()), "ARRIVE-C");
            failAt = "OPEN";
            assertThatThrownBy(() -> c.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A",
                    appointment.appointmentNo(), new OpenAppointmentWorkOrderReq(arrived.revision(), List.of(),
                            start.plusHours(1)), "OPEN-C")).hasMessage("reception-step-rollback");
            failAt = null;
            String operationNo = sql.queryForObject("SELECT operation_no FROM bty_reception_operation "
                    + "WHERE action='OPEN_WORK_ORDER'", String.class);
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            var result = assertDoesNotThrow(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", operationNo));
            assertThat(result.state()).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForObject("SELECT actor_no FROM bty_reception_operation WHERE operation_no=?",
                    String.class, operationNo)).isEqualTo("A");
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isOne();
        });
    }
    @Test void invalidBindingsCannotOccupyFirstBatch() {
        walkIns().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            for (int i = 0; i < 65; i++) {
                settledWithoutArrival(c, walkIn(start.plusMinutes(30L * i)), "INVALID" + i);
            }
            // 挂接的预约侧变更号对不上（不存在的变更）：不占本轮名额
            sql.update("UPDATE bty_reception_operation SET appointment_operation_no=CONCAT('BOGUS',id)");
            var valid = settledWithoutArrival(c, walkIn(start.plusMinutes(30L * 65)), "VALID");
            sql.update("UPDATE bty_reception_operation SET next_retry_at=?", T0);
            List<String> projected = new ArrayList<>();
            onLock = projected::add;
            SecurityContextHolder.clearContext();
            assertThat(c.getBean(ReceptionRecovery.class).scan()).isOne();
            assertThat(projected).containsExactly(valid.appointmentNo());
        });
    }
    @Test void receptionJobUsesApiProfileAndExistingFramework() {
        business().withPropertyValues("spring.profiles.active=api").run(c -> {
            assertThat(c).hasNotFailed();
            assertThat(c.getBeansOfType(JobHandler.class).values().stream().map(JobHandler::name))
                    .contains("beauty-reception-recovery");
        });
        business().run(c -> assertThat(c.getBeansOfType(JobHandler.class).values().stream().map(JobHandler::name))
                .doesNotContain("beauty-reception-recovery"));
    }
    @ParameterizedTest
    @ValueSource(strings = {"bty_appointment", "bty_appointment_revision", "rsv_booking", "bty_reception_operation"})
    void atomicCreatePreparationRollsBackWithoutHalfLinks(String failedTable) {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            boolean outerLink = "bty_reception_operation".equals(failedTable);
            sql.execute("CREATE TRIGGER fail_preparation BEFORE " + (outerLink ? "UPDATE" : "INSERT")
                    + " ON " + failedTable + " FOR EACH ROW "
                    + (outerLink ? "BEGIN IF NEW.phase='TO_BOOK' THEN " : "")
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled prepare rollback'"
                    + (outerLink ? "; END IF; END" : ""));
            try {
                assertThatThrownBy(() -> c.getBean(ReceptionService.class)
                        .receiveWalkIn("E", "S", "A", walkIn(), "ATOMIC")).isInstanceOf(RuntimeException.class);
            } finally { sql.execute("DROP TRIGGER fail_preparation"); }
            // 预约单、修订、引擎占用是一个事务：任一张失败整体回滚、不留半截。挂接接待操作是下一个事务：
            // 它失败时预约侧已在、接待操作仍是「已受理」，恢复按冻结的号认出预约、只补挂接
            for (String table : List.of("bty_appointment", "bty_appointment_revision", "rsv_booking")) {
                assertThat(count("SELECT COUNT(*) FROM " + table)).as(table).isEqualTo(outerLink ? 1 : 0);
            }
            var original = sql.queryForMap("SELECT operation_no,phase,appointment_no,appointment_operation_no "
                    + "FROM bty_reception_operation");
            assertThat(original.get("phase")).isEqualTo("RECEIVED");
            assertThat(original.get("appointment_no")).isNull();
            assertThat(original.get("appointment_operation_no")).isNull();
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            var recovered = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", (String) original.get("operation_no"));
            assertThat(recovered.state()).isEqualTo("SUCCEEDED");
            assertThat(count("SELECT COUNT(*) FROM rsv_booking")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision WHERE change_no IS NOT NULL")).isOne();
        });
    }
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void finalScopeAndTypedResultRollBackTogetherThenSecondEmployeeOpens(CapturedOutput output) {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            sql.execute("CREATE TRIGGER fail_draft BEFORE INSERT ON bty_service_submission FOR EACH ROW "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled scope rollback'");
            try {
                assertThatThrownBy(() -> c.getBean(ReceptionService.class)
                        .receiveWalkIn("E", "S", "A", walkIn(), "SCOPE-ATOMIC")).isInstanceOf(RuntimeException.class);
            } finally { sql.execute("DROP TRIGGER fail_draft"); }
            for (String table : List.of("bty_work_order", "bty_service_task",
                    "bty_service_submission")) {
                assertThat(count("SELECT COUNT(*) FROM " + table)).as(table).isZero();
            }
            var original = sql.queryForMap("SELECT operation_no,phase,result FROM bty_reception_operation");
            assertThat(original.get("phase")).isEqualTo("TO_OPEN"); assertThat(original.get("result")).isNull();
            assertThat(output).contains("beauty.reception.state_committed").doesNotContain("beauty.work_order.opened");
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            var recovery = c.getBean(ServiceOperationRecoveryService.class);
            String operationNo = (String) original.get("operation_no");
            try (var requestId = MDC.putCloseable("requestId", "original-recovery")) {
                var result = recovery.recoverOperation("E", "S", "B", operationNo);
                assertThat(result.state()).isEqualTo("SUCCEEDED");
                assertThat(result.workOrderNo()).isNotBlank();
                assertThat(recovery.recoverOperation("E", "S", "B", operationNo)).isEqualTo(result);
                String committed = "beauty.work_order.opened requestId=original-recovery operationNo=" + operationNo
                        + " appointmentNo=" + result.appointmentNo() + " workOrderNo=" + result.workOrderNo();
                assertThat(output.getAll().lines().filter(line -> line.contains(committed))).hasSize(1);
            }
            assertThat(output).doesNotContain("cr1_", "SCOPE-ATOMIC");
        });
    }
    @Test void defaultStartIncludesEveryBeforeBufferAndOffset() {
        rooms(); clockAt = Instant.now();
        var duration = new PublishServiceDefinitionVersionReq.Duration(17, 80, 4);
        var rule = new PublishServiceDefinitionVersionReq.Requirement("ROOM", "ROOM", null, 1, 0, 0, 17,
                "ANY_QUALIFIED");
        // 同一商品 G 的 SKU2 按 SKU 覆盖（TDD §2.8 P5）
        new TestServiceDefinitionPort(sql).publish(new ai.neargo.shop.spi.product.ServiceDefinitionPort.Publish("E", "S", "SKU2", true, 1,
                new ai.neargo.shop.spi.product.ServiceDefinitionPort.Timing(duration.minutes(), duration.bufferBeforeMin(),
                        duration.bufferAfterMin()), null, null, List.of(new ai.neargo.shop.spi.product.ServiceDefinitionPort.Requirement(null,
                        rule.roleCode(), rule.resourceType(), rule.skillGoodsNo(), rule.qty(), rule.sequenceNo(),
                        rule.offsetMin(), rule.durationMin(), rule.selectionRule())), null, "SEED"));
        // 夹具复制旧版那一行时按 JVM 时区写 published_at（东区会落成「将来发布」）；这里统一挪回过去
        sql.update("UPDATE prd_service_definition SET published_at=?", T0);
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var req = new ReceiveWalkInReq("S", walkIn().customerRef(), null,
                    List.of(new AppointmentItemReq("SKU", 1), new AppointmentItemReq("SKU2", 1)), List.of(), null);
            var result = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", req, "DEFAULT");
            // Second service has a larger before buffer; every raw window must still be strictly future.
            var expected = Instant.ofEpochSecond(Math.floorDiv(clockAt.plus(3, ChronoUnit.MINUTES)
                    .getEpochSecond(), 300) * 300 + 300).atOffset(ZoneOffset.UTC);
            assertThat(result.startAt()).isEqualTo(expected);
            assertThat(result.workOrder().taskNos()).hasSize(2);
            // 占用的就是冻结的方案：每个区间都严格在受理时刻之后
            String plan = sql.queryForObject("SELECT frozen_plan FROM bty_appointment_revision", String.class);
            assertThat(ResourcePlanContract.decode(plan).demands()).allSatisfy(d -> assertThat(d.intervals())
                    .allSatisfy(i -> assertThat(i.startAt()).isAfter(clockAt)));
            var offGrid = new ReceiveWalkInReq("S", walkIn().customerRef(), null, walkIn().items(), List.of(),
                    start.plusSeconds(1));
            assertThatThrownBy(() -> c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", offGrid, "GRID"))
                    .isInstanceOf(BizException.class);
        });
    }
    /** 店里标明的顾客指定：一次办成的、断了再恢复的都写到预约项目上；没标明的留空。 */
    /** 6.15：断线后同键重试、由恢复补建的，来源同样是现场开单（预约通知靠它略过）。 */
    @Test void walkInSourceSurvivesRetryAndRecovery() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            receivedOnly(c, "RETRY");
            assertThat(c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RETRY")
                    .operationState()).isEqualTo("SUCCEEDED");
            String operationNo = receivedOnly(c, "RECOVER", walkIn(start.plusHours(2)));
            assertThat(c.getBean(ServiceOperationRecoveryService.class).recoverOperation("E", "S", "A", operationNo)
                    .state()).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForList("SELECT source FROM bty_appointment", String.class))
                    .containsExactly(BtyAppointment.WALK_IN, BtyAppointment.WALK_IN);
        });
    }
    @Test void walkInRecordsWhomTheCustomerAskedForEvenAfterRecovery() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var asked = new ReceiveWalkInReq("S", walkIn().customerRef(), null, walkIn().items(), List.of(), start, "P2");
            String operationNo = receivedOnly(c, "ASKED", asked);
            assertThat(c.getBean(ServiceOperationRecoveryService.class).recoverOperation("E", "S", "A", operationNo)
                    .state()).isEqualTo("SUCCEEDED");
            c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", new ReceiveWalkInReq("S",
                    walkIn().customerRef(), null, walkIn().items(), List.of(), start.plusHours(1), "P1"), "DIRECT");
            c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(start.plusHours(2)), "PLAIN");
            assertThat(sql.queryForList("SELECT requested_personnel_no FROM bty_appointment_item ORDER BY id",
                    String.class)).containsExactly("P2", "P1", null);
        });
    }
    /** 第三批 AC6、AC8：现场开单按项标的，断了再恢复也在；服务单按项返回。 */
    @Test void walkInKeepsThePersonAskedForOnEachItem() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var req = new ReceiveWalkInReq("S", walkIn().customerRef(), null,
                    List.of(new AppointmentItemReq("SKU", 1, "P1"), new AppointmentItemReq("SKU", 1)),
                    List.of(new AppointmentAssignmentReq(1, "REQ", null, "P1")), start);
            assertThat(c.getBean(ServiceOperationRecoveryService.class).recoverOperation("E", "S", "A",
                    receivedOnly(c, "ITEMS", req)).state()).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForList("SELECT requested_personnel_no FROM bty_appointment_item ORDER BY sequence_no",
                    String.class)).containsExactly("P1", null);
            String order = sql.queryForObject("SELECT work_order_no FROM bty_work_order", String.class);
            assertThat(c.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A", order).tasks())
                    .extracting(task -> task.requestedPersonnelNo()).containsExactly("P1", null);
        });
    }
    @Test void expiredSelectedPlanRequiresRescheduleWithoutRematching() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            String operationNo = receivedOnly(c, "EXPIRE");
            String before = sql.queryForObject("SELECT frozen_payload FROM bty_reception_operation", String.class);
            clockAt = start.toInstant();
            var result = c.getBean(ServiceOperationRecoveryService.class).recoverOperation("E", "S", "A", operationNo);
            assertThat(result.state()).isEqualTo("PENDING");
            assertThat(result.failureCode()).isEqualTo("ARRIVAL_REQUIRES_RESCHEDULE");
            // 不按现在的时间重新匹配：冻结的方案原样留着，也不占资源
            assertThat(sql.queryForObject("SELECT frozen_payload FROM bty_reception_operation", String.class))
                    .isEqualTo(before);
            assertThat(count("SELECT COUNT(*) FROM rsv_booking")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
        });
    }
    @Test void settledWalkInResumesInAnotherProcessWithCurrentEmployee() {
        String[] original = new String[3];
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var pending = settledWithoutArrival(c, walkIn(), "RESTART");
            original[0] = pending.operationNo(); original[1] = pending.appointmentNo();
            original[2] = sql.queryForObject("SELECT hold_no FROM bty_appointment", String.class);
        });
        business().run(c -> {
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            var result = c.getBean(ServiceOperationRecoveryService.class).recoverOperation("E", "S", "B", original[0]);
            assertThat(result.state()).isEqualTo("SUCCEEDED");
            assertThat(result.appointmentNo()).isEqualTo(original[1]);
            // 还是原来那一次新约、那一条占用
            assertThat(sql.queryForObject("SELECT hold_no FROM bty_appointment", String.class)).isEqualTo(original[2]);
            assertThat(count("SELECT COUNT(*) FROM rsv_booking")).isOne();
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision WHERE change_no IS NOT NULL")).isOne();
        });
    }
    @Test void expiredSettledCreateStaysBookedButRequiresReschedule() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var pending = settledWithoutArrival(c, walkIn(), "EXPIRED-CONFIRM");
            clockAt = start.toInstant();
            var result = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo());
            assertThat(result.state()).isEqualTo("PENDING");
            assertThat(result.failureCode()).isEqualTo("ARRIVAL_REQUIRES_RESCHEDULE");
            // 新约已生效，过期只挡标到店与开单
            assertThat(sql.queryForMap("SELECT status, checked_in_at FROM bty_appointment"))
                    .containsEntry("status", "CONFIRMED").containsEntry("checked_in_at", null);
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment_revision", String.class))
                    .isEqualTo("CONFIRMED");
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
        });
    }
    @Test void innerAppointmentRecoveryCannotBypassCustomerPermission() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            settledWithoutArrival(c, walkIn(), "INNER");
            String inner = sql.queryForObject("SELECT appointment_operation_no FROM bty_reception_operation",
                    String.class);
            customerAllowed = false;
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", inner)).isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            assertThat(sql.queryForObject("SELECT phase FROM bty_reception_operation", String.class))
                    .isEqualTo("TO_BOOK");
        });
    }
    @Test void originalReplayChecksRequestNamespaceAndCurrentGrants() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var service = c.getBean(ReceptionService.class);
            var opened = service.receiveWalkIn("E", "S", "A", walkIn(), "ORIGINAL");
            clockAt = start.plusDays(2).toInstant();
            assertThat(service.receiveWalkIn("E", "S", "A", walkIn(), "ORIGINAL")).isEqualTo(opened);
            var changed = new ReceiveWalkInReq("S", walkIn().customerRef(), null,
                    List.of(new AppointmentItemReq("SKU", 2)), List.of(), start);
            assertThatThrownBy(() -> service.receiveWalkIn("E", "S", "A", changed, "ORIGINAL"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            customerAllowed = false;
            assertThatThrownBy(() -> service.receiveWalkIn("E", "S", "A", walkIn(), "ORIGINAL"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            customerAllowed = true;
            sql.update("UPDATE bty_reception_operation SET endpoint='BAPI-052' WHERE operation_no=?",
                    opened.operationNo());
            assertThatThrownBy(() -> c.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A",
                    opened.workOrder().workOrderNo())).isInstanceOf(BizException.class);
        });
    }
    @Test void linkedPreviewNamespaceMustMatchOriginalAppointmentCreator() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var pending = settledWithoutArrival(c, walkIn(), "BAD-PREVIEW");
            sql.update("UPDATE bty_appointment_revision SET actor_no='WRONG'");
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo())).isInstanceOf(BizException.class);
            assertThat(sql.queryForObject("SELECT phase FROM bty_reception_operation", String.class))
                    .isEqualTo("TO_BOOK");
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();
        });
    }
    @Test void concurrentOriginalKeyCreatesOnlyOnePreparationChain() {
        business().run(c -> {
            var gate = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var results = List.of(1, 2).stream().map(i -> pool.submit(() -> {
                    login(LoginUser.merchant("A", "operator")); gate.await(10, TimeUnit.SECONDS);
                    try { return c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RACE"); }
                    finally { SecurityContextHolder.clearContext(); }
                })).toList();
                gate.countDown();
                var first = results.getFirst().get(20, TimeUnit.SECONDS);
                var second = results.getLast().get(20, TimeUnit.SECONDS);
                assertThat(first.operationNo()).isEqualTo(second.operationNo());
                assertThat(first.appointmentNo()).isEqualTo(second.appointmentNo());
            }
            for (String table : List.of("bty_reception_operation", "bty_appointment", "bty_appointment_revision",
                    "rsv_booking", "bty_work_order")) {
                assertThat(count("SELECT COUNT(*) FROM " + table)).as(table).isOne();
            }
        });
    }
    @Test void walkInPreservesRepeatedPhysicalResourceUnits() {
        rooms();
        sql.update("UPDATE prd_fulfillment_requirement SET resource_type='ROOM',skill_goods_no=NULL,qty=2");
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            var result = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "ROOM-UNITS");
            var detail = c.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A",
                    result.workOrder().workOrderNo());
            assertThat(detail.tasks().getFirst().assignments()).hasSize(2);
            assertThat(detail.tasks().getFirst().assignments().stream().map(a -> a.resourceNo())).containsOnly("ROOM1");
        });
    }
}
