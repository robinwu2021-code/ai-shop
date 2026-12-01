package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.OperationVO;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.WalkInVO;
import ai.neargo.shop.beauty.job.ReceptionRecoveryJob;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.beauty.service.impl.ReceptionRecovery;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.core.context.SecurityContextHolder;

/** Native source transactions; external directory and resource owner stay explicitly controlled. */
class WalkInRecoveryIT extends ReceptionFixture {
    ReceiveWalkInReq walkIn() {
        return new ReceiveWalkInReq("S", "cr1_" + "c".repeat(43), null,
                List.of(new AppointmentItemReq("SKU", 1)), List.of(), start);
    }
    @Test
    void canonicalWalkInCreatesOneWorkOrderWithoutLegacyAppointmentOperations() {
        sql.execute("DROP TABLE bty_appointment_operation");
        business().withPropertyValues("shop.booking.rsv-canonical.enabled=true").run(c -> {
            login(LoginUser.merchant("A", "operator"));
            owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            var service = c.getBean(ReceptionService.class);
            var request = walkIn();
            var first = service.receiveWalkIn("E", "S", "A", request, "CANONICAL-WALKIN");
            assertThat(first.operationState()).isEqualTo("SUCCEEDED");
            assertThat(first.workOrder().status()).isEqualTo("OPEN");
            var appointments = c.getBean(AppointmentService.class);
            var detail = appointments.getAppointment("E", "S", "A", first.appointmentNo());
            assertThat(json.valueToTree(detail).path("workOrderNo").asString())
                    .isEqualTo(first.workOrder().workOrderNo());
            assertThat(service.receiveWalkIn("E", "S", "A", request, "CANONICAL-WALKIN")).isEqualTo(first);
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
            assertThat(sql.queryForList("SELECT status FROM ord_appointment", String.class)).containsExactly("ARRIVED");
            assertThat(sql.queryForList("SELECT action FROM ord_appointment_command ORDER BY id", String.class))
                    .containsExactly("RESERVE", "CONFIRM");
            assertThat(sql.queryForList("SELECT work_order_no FROM bty_work_order", String.class))
                    .containsExactly(first.workOrder().workOrderNo());
        });
    }

    @Test
    void canonicalWalkInRecoversTheConfirmedOriginalWhenTheResponseWasLost() {
        sql.execute("DROP TABLE bty_appointment_operation");
        business().withPropertyValues("shop.booking.rsv-canonical.enabled=true").run(c -> {
            login(LoginUser.merchant("A", "operator"));
            owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseExecuteAction = "CONFIRM";
            var service = c.getBean(ReceptionService.class);
            var request = walkIn();
            var first = service.receiveWalkIn("E", "S", "A", request, "CANONICAL-WALKIN-RECOVERY");
            assertThat(first.operationState()).isEqualTo("PENDING");
            sql.update("UPDATE bty_reception_operation SET next_retry_at=? WHERE operation_no=?",
                    T0, first.operationNo());
            SecurityContextHolder.clearContext();
            assertThat(c.getBean(ReceptionRecovery.class).scanReport().attempted()).isOne();
            login(LoginUser.merchant("A", "operator"));
            var result = service.receiveWalkIn("E", "S", "A", request, "CANONICAL-WALKIN-RECOVERY");
            assertThat(result.operationState()).isEqualTo("SUCCEEDED");
            assertThat(result.operationNo()).isEqualTo(first.operationNo());
            assertThat(result.appointmentNo()).isEqualTo(first.appointmentNo());
            assertThat(owner.accepts).hasSize(2);
        });
    }

    @Test void createCrossingResourceStartCannotAcceptCommand() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            sql.execute("CREATE TRIGGER fail_root BEFORE INSERT ON ord_appointment FOR EACH ROW "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled root rollback'");
            try {
                assertThatThrownBy(() -> c.getBean(ReceptionService.class)
                        .receiveWalkIn("E", "S", "A", walkIn(), "HEAD-WAIT")).isInstanceOf(RuntimeException.class);
            } finally { sql.execute("DROP TRIGGER fail_root"); }
            var original = sql.queryForMap("SELECT * FROM bty_reception_operation");
            assertThat(original.get("phase")).isEqualTo("RECEIVED");
            // 服务定义归商品域后不再锁定义头（TDD §2.8 P5，按版本号乐观核对），原来「等头锁时跨过资源开始」
            // 的停顿没有了；这里直接让恢复发生在跨过开始之后，结论不变：不受理，要求改约
            revokedActor = "A";
            clockAt = start.minusMinutes(3).toInstant();
            login(LoginUser.merchant("B", "second"));
            var result = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", (String) original.get("operation_no"));
            assertThat(owner.accepts).isEmpty();
            assertThat(result.state()).isEqualTo("PENDING");
            assertThat(result.failureCode()).isEqualTo("ARRIVAL_REQUIRES_RESCHEDULE");
            for (String table : List.of("ord_appointment", "ord_appointment_revision", "bty_appointment_operation")) {
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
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
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            sql.execute("CREATE TRIGGER fail_draft BEFORE INSERT ON bty_service_submission FOR EACH ROW "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled scope rollback'");
            try {
                assertThatThrownBy(() -> c.getBean(ReceptionService.class)
                        .receiveWalkIn("E", "S", "A", walkIn(), "CROSS-START")).isInstanceOf(RuntimeException.class);
            } finally { sql.execute("DROP TRIGGER fail_draft"); }
            var original = sql.queryForMap("SELECT * FROM bty_reception_operation");
            assertThat(original.get("phase")).isEqualTo("TO_OPEN");
            assertThat(sql.queryForObject("SELECT work_order_no FROM ord_appointment", String.class)).isNotBlank();
            var reserved = c.getBean(AppointmentService.class)
                    .getAppointment("E", "S", "A", (String) original.get("appointment_no"));
            assertThat(json.valueToTree(reserved).has("workOrderNo")).isFalse();
            clockAt = start.minusMinutes(3).minusSeconds(1).toInstant();
            owner.onQueryHold = () -> clockAt = start.minusMinutes(3).toInstant();
            var recovered = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", (String) original.get("operation_no"));
            assertThat(recovered.state()).isEqualTo("PENDING");
            assertThat(recovered.failureCode()).isEqualTo("ARRIVAL_REQUIRES_RESCHEDULE");
            for (String table : List.of("bty_work_order", "bty_service_task",
                    "bty_service_submission")) {
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
            }
            var latest = sql.queryForMap("SELECT * FROM bty_reception_operation");
            for (String field : List.of("operation_no", "actor_no", "key_hash", "request_hash", "frozen_payload",
                    "appointment_no", "appointment_operation_no")) {
                assertThat(latest.get(field)).isEqualTo(original.get(field));
            }
            assertThat(latest.get("phase")).isEqualTo("TO_OPEN");
            // Ordinary 052 retains its existing before-end rule, independent of the 048 frozen-start contract.
            long revision = sql.queryForObject("SELECT version FROM ord_appointment", Long.class);
            var ordinary = c.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A",
                    recovered.appointmentNo(), new OpenAppointmentWorkOrderReq(revision, List.of()), "ORDINARY-052");
            assertThat(ordinary.operationState()).isEqualTo("SUCCEEDED");
        });
    }
    @ParameterizedTest
    @ValueSource(strings = {"prd_service_definition", "ind_store_policy"})
    void changedLocalDefinitionBeforeCreateDoesNotReserveResources(String changedHead) {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            sql.execute("CREATE TRIGGER fail_root BEFORE INSERT ON ord_appointment FOR EACH ROW "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled root rollback'");
            try {
                assertThatThrownBy(() -> c.getBean(ReceptionService.class)
                        .receiveWalkIn("E", "S", "A", walkIn(), "CHANGED-HEAD")).isInstanceOf(RuntimeException.class);
            } finally { sql.execute("DROP TRIGGER fail_root"); }
            var original = sql.queryForMap("SELECT * FROM bty_reception_operation");
            assertThat(original.get("phase")).isEqualTo("RECEIVED");
            sql.update("UPDATE " + changedHead + " SET status='DISABLED',version=version+1");
            // 服务定义：停用即不再是「现在的定义」，按版本号的乐观核对不通过
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", (String) original.get("operation_no")))
                    .isInstanceOf(BizException.class);
            assertThat(owner.accepts).isEmpty();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment", Integer.class)).isZero();
            var latest = sql.queryForMap("SELECT * FROM bty_reception_operation");
            assertThat(latest.get("phase")).isEqualTo("RECEIVED");
            assertThat(latest.get("frozen_payload")).isEqualTo(original.get("frozen_payload"));
            assertThat(latest.get("derived_key_hash")).isEqualTo(original.get("derived_key_hash"));
        });
    }
    @Test void slowBatchRetainsPerItemLeaseAndCompletionBackoff() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.freezeOnly = true;
            var service = c.getBean(ReceptionService.class);
            var first = service.receiveWalkIn("E", "S", "A", walkIn(), "SLOW-1");
            var second = service.receiveWalkIn("E", "S", "A", walkIn(), "SLOW-2");
            clockAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(2);
            Instant initial = clockAt;
            List<LocalDateTime> claimedLeases = new ArrayList<>();
            owner.onReconcile = binding -> {
                var lease = sql.queryForObject("SELECT lease_until FROM bty_reception_operation "
                        + "WHERE appointment_no=?", LocalDateTime.class, binding.sourceNo());
                claimedLeases.add(lease);
                clockAt = clockAt.plusSeconds(binding.sourceNo().equals(first.appointmentNo()) ? 31 : 61);
            };
            owner.brokenSource = second.appointmentNo();
            SecurityContextHolder.clearContext();
            var run = new ReceptionRecoveryJob(c.getBean(ReceptionRecovery.class)).run(null);
            assertThat(run.status()).isEqualTo(JobStatus.FAILED);
            assertThat(run.detail()).contains("attempted=2 completed=0 pending=1 failed=1");
            assertThat(run.error()).isEqualTo("RECEPTION_RECOVERY_FAILED");
            assertThat(claimedLeases).containsExactly(LocalDateTime.ofInstant(initial.plusSeconds(30), ZoneOffset.UTC),
                    LocalDateTime.ofInstant(initial.plusSeconds(61), ZoneOffset.UTC));
            assertThat(sql.queryForObject("SELECT next_retry_at FROM bty_reception_operation WHERE operation_no=?",
                    LocalDateTime.class, first.operationNo()))
                    .isEqualTo(LocalDateTime.ofInstant(initial.plusSeconds(61), ZoneOffset.UTC));
            assertThat(sql.queryForObject("SELECT next_retry_at FROM bty_reception_operation WHERE operation_no=?",
                    LocalDateTime.class, second.operationNo()))
                    .isEqualTo(LocalDateTime.ofInstant(initial.plusSeconds(152), ZoneOffset.UTC));
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_reception_operation WHERE lease_until IS NOT NULL",
                    Integer.class)).isZero();
        });
    }
    @ParameterizedTest
    @ValueSource(ints = {500, 503})
    void releaseProofPermissionFailureIsNotConvertedToPending(int serverStatus) {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.reject = "CONFIRM";
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RELEASE-DENIED");
            long revision = sql.queryForObject("SELECT version FROM ord_appointment", Long.class);
            var cancelled = c.getBean(AppointmentService.class).cancelAppointment("E", "S", "A",
                    pending.appointmentNo(), new CancelAppointmentReq(revision, "CUSTOMER_REQUEST"), "REAL-RELEASE");
            assertThat(cancelled.operationState()).isEqualTo("SUCCEEDED");
            var original = sql.queryForMap("SELECT * FROM bty_reception_operation");
            owner.onQueryHold = () -> { throw BizException.of(ErrorCode.FORBIDDEN); };
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo()))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            assertThat(sql.queryForMap("SELECT * FROM bty_reception_operation")).isEqualTo(original);
            owner.onQueryHold = () -> { throw BizException.of(ErrorCode.PLAN_CAPABILITY_REQUIRED); };
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo()))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PLAN_CAPABILITY_REQUIRED));
            assertThat(sql.queryForMap("SELECT * FROM bty_reception_operation")).isEqualTo(original);
            owner.onQueryHold = () -> { throw new ServiceCallException(CallOutcome.REMOTE_ERROR,
                    "PLATFORM", 403, "controlled forbidden"); };
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo()))
                    .isInstanceOf(ServiceCallException.class);
            assertThat(sql.queryForMap("SELECT * FROM bty_reception_operation")).isEqualTo(original);
            // InternalServiceResponses maps unenumerated capability BizExceptions to an empty HTTP 500.
            owner.onQueryHold = () -> { throw new ServiceCallException(CallOutcome.REMOTE_ERROR,
                    "PLATFORM", serverStatus, "controlled explicit owner failure"); };
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo()))
                    .isInstanceOf(ServiceCallException.class);
            assertThat(sql.queryForMap("SELECT * FROM bty_reception_operation")).isEqualTo(original);
            owner.onQueryHold = () -> { throw new ServiceCallException(CallOutcome.TIMEOUT,
                    "PLATFORM", 0, "controlled timeout"); };
            var unavailable = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo());
            assertThat(unavailable.state()).isEqualTo("PENDING");
            assertThat(unavailable.failureCode()).isEqualTo("RESOURCE_RELEASE_REQUIRED");
        });
    }
    @Test void confirmedWalkInCreatesOneAppointmentScope() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator"));
            owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            var service = c.getBean(ReceptionService.class);
            WalkInVO result = assertDoesNotThrow(() -> service.receiveWalkIn("E", "S", "A", walkIn(), "WALK"));
            assertThat(result.operationState()).isEqualTo("SUCCEEDED");
            assertThat(result.startAt()).isEqualTo(start);
            assertThat(result.workOrder().status()).isEqualTo("OPEN");
            assertThat(result.workOrder().sourceState()).isEqualTo("UNBOUND");
            assertThat(result.workOrder().taskNos()).hasSize(1);
            for (String table : List.of("ord_appointment", "bty_work_order",
                    "bty_service_task", "bty_service_submission")) {
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isOne();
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
    @Test void unknownAcceptLeavesNoScopeAndReplaysPersistedCommand() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseAccept = true;
            var service = c.getBean(ReceptionService.class);
            var pending = assertDoesNotThrow(() -> service.receiveWalkIn("E", "S", "A", walkIn(), "WALK"));
            assertThat(pending.operationState()).isEqualTo("PENDING"); assertThat(pending.workOrder()).isNull();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_service_task", Integer.class)).isZero();
            var original = owner.accepts.values().iterator().next();
            var result = service.receiveWalkIn("E", "S", "A", walkIn(), "WALK");
            assertThat(result.operationState()).isEqualTo("SUCCEEDED");
            assertThat(result.operationNo()).isEqualTo(pending.operationNo());
            assertThat(result.appointmentNo()).isEqualTo(pending.appointmentNo());
            assertThat(owner.replayed).contains(original);
            assertThat(owner.sequence.get()).isEqualTo(3);
        });
    }
    @Test void operationQueryIsPureScopedReadAndSecondEmployeeRecoversOriginal() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseAccept = true;
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RECOVER");
            String frozen = sql.queryForObject(
                    "SELECT frozen_payload FROM bty_reception_operation WHERE operation_no=?",
                    String.class, pending.operationNo());
            int calls = owner.accepts.size();
            var query = c.getBean(ServiceOperationQueryService.class);
            var state = assertDoesNotThrow(() -> query.getOperation("E", "S", "A", pending.operationNo()));
            assertThat(state.state()).isEqualTo("PENDING"); assertThat(state.action()).isEqualTo("RECEIVE_WALK_IN");
            assertThat(owner.accepts).hasSize(calls);
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            var result = assertDoesNotThrow(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", pending.operationNo()));
            assertThat(result.state()).isEqualTo("SUCCEEDED");
            assertThat(result.operationNo()).isEqualTo(pending.operationNo());
            assertThat(sql.queryForObject("SELECT actor_no FROM bty_reception_operation WHERE operation_no=?",
                    String.class, pending.operationNo())).isEqualTo("A");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isOne();
            assertThat(owner.actors).contains("B");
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
    @Test void reserveRejectionIsFinalButConfirmRejectionRequiresRealRelease() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.reject = "RESERVE";
            var rejected = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "REJECT");
            assertThat(rejected.operationState()).isEqualTo("REJECTED");
            assertThat(rejected.recoveryAction()).isNull();
            owner.reject = "CONFIRM";
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RELEASE");
            assertThat(pending.operationState()).isEqualTo("PENDING");
            assertThat(pending.recoveryAction()).isEqualTo("AUTHENTICATED_CANCEL");
            assertThat(sql.queryForObject("SELECT hold_no FROM ord_appointment WHERE appointment_no=?", String.class,
                    pending.appointmentNo())).isNotBlank();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
        });
    }
    @Test void recoveryJobReportsPersistedRejectionAsCompleted() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.reject = "RESERVE";
            owner.loseExecuteAction = "RESERVE";
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RESERVE-REJECT");
            SecurityContextHolder.clearContext();
            var run = new ReceptionRecoveryJob(c.getBean(ReceptionRecovery.class)).run(null);
            assertThat(run.status()).isEqualTo(JobStatus.SUCCESS);
            assertThat(run.detail()).contains("attempted=1 completed=1 pending=0 failed=0");
            assertThat(sql.queryForObject("SELECT phase FROM bty_reception_operation WHERE operation_no=?",
                    String.class, pending.operationNo())).isEqualTo("REJECTED");
        });
    }
    @Test void backgroundReconcilesOnlyAcceptedOriginalCommands() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseExecuteAction = "CONFIRM";
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "BACKGROUND");
            assertThat(pending.operationState()).isEqualTo("PENDING");
            int accepted = owner.accepts.size(); int actors = owner.actors.size();
            SecurityContextHolder.clearContext();
            assertThat(c.getBean(ReceptionRecovery.class).scan()).isOne();
            assertThat(sql.queryForObject("SELECT phase FROM bty_reception_operation WHERE operation_no=?",
                    String.class, pending.operationNo())).isEqualTo("TO_ARRIVE");
            assertThat(sql.queryForObject("SELECT checked_in_at FROM ord_appointment WHERE appointment_no=?",
                    String.class, pending.appointmentNo())).isNull();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
            assertThat(owner.accepts).hasSize(accepted); assertThat(owner.actors).hasSize(actors);
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            assertThat(c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", pending.operationNo()).state()).isEqualTo("SUCCEEDED");
        });
    }
    @Test
    void expectedRecoveryFailureEmitsAttributedWarningAndKeepsIntentRecoverable() {
        var logger = (Logger) LoggerFactory.getLogger(ReceptionRecovery.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            business()
                    .run(
                            c -> {
                                clockAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
                                login(LoginUser.merchant("A", "operator"));
                                owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
                                owner.loseExecuteAction = "CONFIRM";
                                var pending =
                                        c.getBean(ReceptionService.class)
                                                .receiveWalkIn(
                                                        "E",
                                                        "S",
                                                        "A",
                                                        walkIn(),
                                                        "EXPECTED-WARNING");
                                assertThat(pending.operationState()).isEqualTo("PENDING");
                                String originalSql =
                                        "SELECT"
                                            + " key_hash,request_hash,derived_key_hash,appointment_operation_no"
                                            + " FROM bty_reception_operation WHERE operation_no=?";
                                var original = sql.queryForMap(originalSql, pending.operationNo());
                                String commandSql =
                                        "SELECT operation_no,state,SHA2(accept_payload,256) AS"
                                            + " payload_hash,SHA2(receipt,256) AS receipt_hash FROM"
                                            + " bty_appointment_operation ORDER BY operation_no";
                                var commands = sql.queryForList(commandSql);
                                String payloadHash =
                                        sql.queryForObject(
                                                "SELECT SHA2(frozen_payload,256) FROM"
                                                    + " bty_reception_operation WHERE"
                                                    + " operation_no=?",
                                                String.class,
                                                pending.operationNo());
                                var receipts = new ArrayList<>(owner.receipts.values());
                                assertThat(receipts)
                                        .anySatisfy(
                                                receipt -> {
                                                    assertThat(receipt.binding().action())
                                                            .isEqualTo("CONFIRM");
                                                    assertThat(receipt.status())
                                                            .isEqualTo("SUCCEEDED");
                                                });
                                int accepted = owner.accepts.size();
                                int actors = owner.actors.size();
                                owner.brokenSource = pending.appointmentNo();
                                SecurityContextHolder.clearContext();
                                var recovery = c.getBean(ReceptionRecovery.class);
                                assertThat(recovery.scan()).isOne();
                                var warnings =
                                        appender.list.stream()
                                                .filter(event -> event.getLevel() == Level.WARN)
                                                .toList();
                                assertThat(warnings).hasSize(1);
                                var warning = warnings.getFirst();
                                assertThat(warning.getLoggerName())
                                        .isEqualTo(ReceptionRecovery.class.getName());
                                assertThat(warning.getMessage())
                                        .isEqualTo(
                                                "Reception reconciliation deferred operation={}"
                                                    + " failure={}");
                                assertThat(warning.getArgumentArray())
                                        .containsExactly(
                                                pending.operationNo(), "IllegalStateException");
                                assertThat(warning.getFormattedMessage())
                                        .isEqualTo(
                                                "Reception reconciliation deferred operation="
                                                        + pending.operationNo()
                                                        + " failure=IllegalStateException");
                                assertThat(warning.getFormattedMessage())
                                        .doesNotContain(
                                                "cr1_", "EXPECTED-WARNING", "unavailable original");
                                assertThat(warning.getThrowableProxy()).isNull();
                                var failed =
                                        sql.queryForMap(
                                                "SELECT"
                                                    + " phase,failure_code,lease_until,next_retry_at"
                                                    + " FROM bty_reception_operation WHERE"
                                                    + " operation_no=?",
                                                pending.operationNo());
                                assertThat(failed.get("phase")).isEqualTo("TO_BOOK");
                                assertThat(failed.get("failure_code")).isNull();
                                assertThat(failed.get("lease_until")).isNull();
                                assertThat(
                                                sql.queryForObject(
                                                        "SELECT"
                                                            + " TIMESTAMPDIFF(SECOND,?,next_retry_at)"
                                                            + " FROM bty_reception_operation WHERE"
                                                            + " operation_no=?",
                                                        Integer.class,
                                                        LocalDateTime.ofInstant(
                                                                clockAt, ZoneOffset.UTC),
                                                        pending.operationNo()))
                                        .isEqualTo(60);
                                assertThat(sql.queryForMap(originalSql, pending.operationNo()))
                                        .isEqualTo(original);
                                assertThat(sql.queryForList(commandSql)).isEqualTo(commands);
                                assertThat(
                                                sql.queryForObject(
                                                        "SELECT SHA2(frozen_payload,256) FROM"
                                                            + " bty_reception_operation WHERE"
                                                            + " operation_no=?",
                                                        String.class,
                                                        pending.operationNo()))
                                        .isEqualTo(payloadHash);
                                assertThat(owner.receipts.values())
                                        .containsExactlyElementsOf(receipts);
                                assertThat(owner.reconciled)
                                        .containsExactly(pending.appointmentNo());
                                assertThat(owner.accepts).hasSize(accepted);
                                assertThat(owner.actors).hasSize(actors);
                                assertThat(SecurityContextHolder.getContext().getAuthentication())
                                        .isNull();
                                assertThat(
                                                sql.queryForObject(
                                                        "SELECT COUNT(*) FROM bty_work_order",
                                                        Integer.class))
                                        .isZero();
                                assertThat(recovery.scan()).isZero();

                                owner.brokenSource = null;
                                clockAt = clockAt.plusSeconds(61);
                                assertThat(recovery.scan()).isOne();
                                assertThat(
                                                sql.queryForObject(
                                                        "SELECT phase FROM bty_reception_operation"
                                                            + " WHERE operation_no=?",
                                                        String.class,
                                                        pending.operationNo()))
                                        .isEqualTo("TO_ARRIVE");
                                assertThat(
                                                sql.queryForObject(
                                                        "SELECT lease_until FROM"
                                                            + " bty_reception_operation WHERE"
                                                            + " operation_no=?",
                                                        String.class,
                                                        pending.operationNo()))
                                        .isNull();
                                assertThat(sql.queryForMap(originalSql, pending.operationNo()))
                                        .isEqualTo(original);
                                assertThat(owner.accepts).hasSize(accepted);
                                assertThat(owner.actors).hasSize(actors);
                                assertThat(SecurityContextHolder.getContext().getAuthentication())
                                        .isNull();
                                assertThat(
                                                sql.queryForObject(
                                                        "SELECT COUNT(*) FROM bty_work_order",
                                                        Integer.class))
                                        .isZero();
                                login(LoginUser.merchant("A", "operator"));
                                assertThat(
                                                c.getBean(ServiceOperationRecoveryService.class)
                                                        .recoverOperation(
                                                                "E",
                                                                "S",
                                                                "A",
                                                                pending.operationNo())
                                                        .state())
                                        .isEqualTo("SUCCEEDED");
                                assertThat(sql.queryForMap(originalSql, pending.operationNo()))
                                        .isEqualTo(original);
                                assertThat(
                                                sql.queryForObject(
                                                        "SELECT COUNT(*) FROM"
                                                            + " bty_reception_operation",
                                                        Integer.class))
                                        .isOne();
                                assertThat(
                                                sql.queryForObject(
                                                        "SELECT COUNT(*) FROM bty_work_order",
                                                        Integer.class))
                                        .isOne();
                                assertThat(owner.accepts).hasSize(accepted);
                                assertThat(
                                                appender.list.stream()
                                                        .filter(
                                                                event ->
                                                                        event.getLevel()
                                                                                == Level.WARN))
                                        .hasSize(1);
                            });
        } finally {
            SecurityContextHolder.clearContext();
            clockAt = null;
            owner.brokenSource = null;
            owner.loseExecuteAction = null;
            owner.loseQuery = false;
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test void recoverySkipsSixtyFiveUserBlockedRows() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            var service = c.getBean(ReceptionService.class);
            for (int i = 0; i < 65; i++) {
                owner.loseAccept = true;
                service.receiveWalkIn("E", "S", "A", walkIn(), "BLOCKED" + i);
            }
            owner.freezeOnly = true;
            var eligible = service.receiveWalkIn("E", "S", "A", walkIn(), "ELIGIBLE");
            SecurityContextHolder.clearContext();
            assertThat(c.getBean(ReceptionRecovery.class).scan()).isOne();
            assertThat(owner.reconciled).containsExactly(eligible.appointmentNo());
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
        });
    }
    @Test void resourceRetriesRotateBeyondFirstFifty() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.freezeOnly = true;
            for (int i = 0; i < 60; i++) {
                c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "ROTATE" + i);
            }
            SecurityContextHolder.clearContext();
            var recovery = c.getBean(ReceptionRecovery.class);
            assertThat(recovery.scan()).isEqualTo(50);
            assertThat(recovery.scan()).isEqualTo(10);
            assertThat(owner.reconciled).hasSize(60).doesNotHaveDuplicates();
            String first = owner.reconciled.getFirst();
            sql.update("UPDATE bty_reception_operation SET next_retry_at=DATE_SUB(UTC_TIMESTAMP(),INTERVAL 1 SECOND),"
                    + "lease_until=DATE_ADD(UTC_TIMESTAMP(),INTERVAL 5 MINUTE) WHERE appointment_no=?", first);
            assertThat(recovery.scan()).isZero();
            sql.update("UPDATE bty_reception_operation SET lease_until=NULL WHERE appointment_no=?", first);
            owner.brokenSource = first;
            assertThat(recovery.scan()).isOne();
            assertThat(sql.queryForObject("SELECT TIMESTAMPDIFF(SECOND,UTC_TIMESTAMP(),next_retry_at) "
                    + "FROM bty_reception_operation WHERE appointment_no=?", Integer.class, first)).isBetween(58, 60);

            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_reception_operation WHERE lease_until IS NOT NULL",
                    Integer.class)).isZero();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
        });
    }
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void releasedOriginalHoldClosesRejectedWalkInOnlyAfterVerifiedRelease(boolean canonical) {
        if (canonical) {
            sql.execute("DROP TABLE bty_appointment_operation");
        }
        business().withPropertyValues("shop.booking.rsv-canonical.enabled=" + canonical).run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.reject = "CONFIRM";
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RELEASE-CLOSE");
            var recovery = c.getBean(ServiceOperationRecoveryService.class);
            assertThat(recovery.recoverOperation("E", "S", "A", pending.operationNo()).state()).isEqualTo("PENDING");
            long revision = sql.queryForObject("SELECT version FROM ord_appointment WHERE appointment_no=?",
                    Long.class, pending.appointmentNo());
            sql.update("UPDATE ord_appointment SET status='CANCELLED' WHERE appointment_no=?", pending.appointmentNo());
            assertThat(recovery.recoverOperation("E", "S", "A", pending.operationNo()).state()).isEqualTo("PENDING");
            sql.update("UPDATE ord_appointment SET status='HELD' WHERE appointment_no=?", pending.appointmentNo());
            owner.reject = null; owner.loseExecuteAction = "RELEASE";
            var cancel = c.getBean(AppointmentService.class).cancelAppointment("E", "S", "A", pending.appointmentNo(),
                    new CancelAppointmentReq(revision, "resource rejected"), "CANCEL-ORIGINAL");
            assertThat(recovery.recoverOperation("E", "S", "A", pending.operationNo()).state()).isEqualTo("PENDING");
            assertThat(recovery.recoverOperation("E", "S", "A", cancel.operationNo()).state()).isEqualTo("SUCCEEDED");
            var h = owner.hold;
            owner.queryHoldOverride = new ResourceBookingPort.Hold("WRONG", h.status(), h.version(), h.leaseRevision(),
                    h.sourceRevision(), h.ownerVersion(), h.planHash());
            assertThat(recovery.recoverOperation("E", "S", "A", pending.operationNo()).state()).isEqualTo("PENDING");
            owner.queryHoldOverride = null;
            int accepts = owner.accepts.size();
            assertThat(recovery.recoverOperation("E", "S", "A", pending.operationNo()).state()).isEqualTo("REJECTED");
            assertThat(owner.accepts).hasSize(accepts);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
        });
    }
    @Test void openOperationRecoveryRetainsOriginalNamespaceAndCanonical() {
        business().run(c -> {
            var appointment = create(c);
            login(LoginUser.merchant("A", "operator"));
            var arrived = c.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(appointment.appointmentNo(), appointment.revision()), "ARRIVE-C");
            owner.loseAccept = true;
            var pending = c.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A",
                    appointment.appointmentNo(), new OpenAppointmentWorkOrderReq(arrived.revision(), List.of(),
                            start.plusHours(1)), "OPEN-C");
            assertThat(pending.operationState()).isEqualTo("PENDING");
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            var result = assertDoesNotThrow(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", pending.operationNo()));
            assertThat(result.state()).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForObject("SELECT actor_no FROM bty_reception_operation WHERE operation_no=?",
                    String.class, pending.operationNo())).isEqualTo("A");
            assertThat(owner.actors.getLast()).isEqualTo("B");
        });
    }
    @Test void invalidBindingsCannotOccupyFirstBatch() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.freezeOnly = true;
            var service = c.getBean(ReceptionService.class);
            for (int i = 0; i < 65; i++) { service.receiveWalkIn("E", "S", "A", walkIn(), "INVALID" + i); }
            sql.update("UPDATE bty_appointment_operation SET receipt=JSON_SET(receipt,'$.binding.commandHash',?)",
                    "f".repeat(64));
            var valid = service.receiveWalkIn("E", "S", "A", walkIn(), "VALID");
            SecurityContextHolder.clearContext();
            assertThat(c.getBean(ReceptionRecovery.class).scan()).isOne();
            assertThat(owner.reconciled).containsExactly(valid.appointmentNo());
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
    @ValueSource(strings = {"ord_appointment", "ord_appointment_revision", "bty_appointment_operation",
            "bty_reception_operation"})
    void atomicCreatePreparationRollsBackWithoutHalfLinks(String failedTable) {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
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
            // 预约侧任一表失败：预约侧整体回滚、不留半截。接待操作在行业库（B-5，ReceptionSteps）：预约侧先提交，
            // 挂接接待操作失败时预约侧已在、接待操作仍是「已受理」，由下面的恢复按冻结的号认出预约、补上挂接
            for (String table : List.of("ord_appointment", "ord_appointment_revision", "bty_appointment_operation")) {
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                        .as(table).isEqualTo(outerLink ? 1 : 0);
            }
            assertThat(owner.accepts).isEmpty();
            var original = sql.queryForMap("SELECT operation_no,phase,appointment_no,appointment_operation_no "
                    + "FROM bty_reception_operation");
            assertThat(original.get("phase")).isEqualTo("RECEIVED");
            assertThat(original.get("appointment_no")).isNull();
            assertThat(original.get("appointment_operation_no")).isNull();
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            var recovered = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "B", (String) original.get("operation_no"));
            assertThat(recovered.state()).isEqualTo("SUCCEEDED");
        });
    }
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void finalScopeAndTypedResultRollBackTogetherThenSecondEmployeeOpens(CapturedOutput output) {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            sql.execute("CREATE TRIGGER fail_draft BEFORE INSERT ON bty_service_submission FOR EACH ROW "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='controlled scope rollback'");
            try {
                assertThatThrownBy(() -> c.getBean(ReceptionService.class)
                        .receiveWalkIn("E", "S", "A", walkIn(), "SCOPE-ATOMIC")).isInstanceOf(RuntimeException.class);
            } finally { sql.execute("DROP TRIGGER fail_draft"); }
            for (String table : List.of("bty_work_order", "bty_service_task",
                    "bty_service_submission")) {
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isZero();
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
        roomQuantities = true; clockAt = Instant.now();
        var duration = new PublishServiceDefinitionVersionReq.Duration(17, 80, 4);
        var rule = new PublishServiceDefinitionVersionReq.Requirement("ROOM", "ROOM", null, 1, 0, 0, 17,
                "ANY_QUALIFIED");
        // 同一商品 G 的 SKU2 按 SKU 覆盖（TDD §2.8 P5）
        new TestServiceDefinitionPort(sql).publish(new ai.neargo.shop.spi.product.ServiceDefinitionPort.Publish("E", "S", "SKU2", true, 1,
                new ai.neargo.shop.spi.product.ServiceDefinitionPort.Timing(duration.minutes(), duration.bufferBeforeMin(),
                        duration.bufferAfterMin()), null, null, List.of(new ai.neargo.shop.spi.product.ServiceDefinitionPort.Requirement(null,
                        rule.roleCode(), rule.resourceType(), rule.skillGoodsNo(), rule.qty(), rule.sequenceNo(),
                        rule.offsetMin(), rule.durationMin(), rule.selectionRule())), null, "SEED"));
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            var req = new ReceiveWalkInReq("S", walkIn().customerRef(), null,
                    List.of(new AppointmentItemReq("SKU", 1), new AppointmentItemReq("SKU2", 1)), List.of(), null);
            var result = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", req, "DEFAULT");
            // Second service has a larger before buffer; every raw window must still be strictly future.
            var expected = Instant.ofEpochSecond(Math.floorDiv(clockAt.plus(3, ChronoUnit.MINUTES)
                    .getEpochSecond(), 300) * 300 + 300).atOffset(ZoneOffset.UTC);
            assertThat(result.startAt()).isEqualTo(expected);
            assertThat(result.workOrder().taskNos()).hasSize(2);
            owner.accepts.values().forEach(a -> assertThat(ResourcePlanContract.decode(a.frozenPayload()).demands())
                    .allSatisfy(d -> assertThat(d.intervals())
                            .allSatisfy(i -> assertThat(i.startAt()).isAfter(clockAt))));
            var offGrid = new ReceiveWalkInReq("S", walkIn().customerRef(), null, walkIn().items(), List.of(),
                    start.plusSeconds(1));
            assertThatThrownBy(() -> c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", offGrid, "GRID"))
                    .isInstanceOf(BizException.class);
        });
    }
    @Test void expiredSelectedPlanRequiresRescheduleWithoutRematching() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseAccept = true;
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "EXPIRE");
            String before = sql.queryForObject("SELECT frozen_payload FROM bty_reception_operation", String.class);
            clockAt = start.toInstant();
            var result = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo());
            assertThat(result.state()).isEqualTo("PENDING");
            assertThat(result.failureCode()).isEqualTo("ARRIVAL_REQUIRES_RESCHEDULE");
            assertThat(sql.queryForObject("SELECT frozen_payload FROM bty_reception_operation", String.class))
                    .isEqualTo(before);
            assertThat(owner.accepts).hasSize(1); assertThat(owner.replayed).isEmpty();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
        });
    }
    @Test void unknownConfirmRestartsWithOriginalCommandAndCurrentEmployee() {
        String[] original = new String[3];
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseExecuteAction = "CONFIRM";
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RESTART");
            original[0] = pending.operationNo(); original[1] = pending.appointmentNo();
            original[2] = sql.queryForObject("SELECT accept_payload FROM bty_appointment_operation", String.class);
            assertThat(pending.operationState()).isEqualTo("PENDING");
            assertThat(sql.queryForObject("SELECT applying_key FROM ord_appointment_revision WHERE applying_key IS NOT NULL",
                    String.class)).isNotBlank(); // 在途闸门在修订上（4-4b-2）
        });
        business().run(c -> {
            revokedActor = "A"; login(LoginUser.merchant("B", "second"));
            owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            int calls = owner.accepts.size();
            var result = c.getBean(ServiceOperationRecoveryService.class).recoverOperation("E", "S", "B", original[0]);
            assertThat(result.state()).isEqualTo("SUCCEEDED");
            assertThat(result.appointmentNo()).isEqualTo(original[1]);
            assertThat(owner.accepts).hasSize(calls);
            assertThat(sql.queryForObject("SELECT accept_payload FROM bty_appointment_operation", String.class))
                    .isEqualTo(original[2]);
        });
    }
    @Test void expiredConfirmedCommandStillReconcilesWithoutArrival() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseExecuteAction = "CONFIRM";
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "EXPIRED-CONFIRM");
            clockAt = start.toInstant();
            var result = c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo());
            assertThat(result.failureCode()).isEqualTo("ARRIVAL_REQUIRES_RESCHEDULE");
            assertThat(sql.queryForObject("SELECT state FROM bty_appointment_operation", String.class))
                    .isEqualTo("SUCCEEDED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
        });
    }
    @Test void innerAppointmentRecoveryCannotBypassCustomerPermission() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseAccept = true;
            c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "INNER");
            String inner = sql.queryForObject("SELECT appointment_operation_no FROM bty_reception_operation",
                    String.class);
            customerAllowed = false;
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", inner)).isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            assertThat(owner.replayed).isEmpty();
        });
    }
    @Test void originalReplayChecksRequestNamespaceAndCurrentGrants() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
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
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseAccept = true;
            var pending = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "BAD-PREVIEW");
            sql.update("UPDATE ord_appointment_revision SET actor_no='WRONG'");
            assertThatThrownBy(() -> c.getBean(ServiceOperationRecoveryService.class)
                    .recoverOperation("E", "S", "A", pending.operationNo())).isInstanceOf(BizException.class);
            assertThat(owner.replayed).isEmpty();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
        });
    }
    @Test void concurrentOriginalKeyCreatesOnlyOnePreparationChain() {
        business().run(c -> {
            owner.authority = c.getBean(ResourceSourceAuthorityPort.class); owner.freezeOnly = true;
            var gate = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var results = List.of(1, 2).stream().map(i -> pool.submit(() -> {
                    login(LoginUser.merchant("A", "operator")); gate.await(10, TimeUnit.SECONDS);
                    return c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RACE");
                })).toList();
                gate.countDown();
                var first = results.getFirst().get(20, TimeUnit.SECONDS);
                var second = results.getLast().get(20, TimeUnit.SECONDS);
                assertThat(first.operationNo()).isEqualTo(second.operationNo());
                assertThat(first.appointmentNo()).isEqualTo(second.appointmentNo());
            }
            for (String table : List.of("bty_reception_operation", "ord_appointment", "ord_appointment_revision",
                    "bty_appointment_operation")) {
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).isOne();
            }
        });
    }
    @Test void backgroundReserveTerminalWaitsForAuthenticatedConfirm() {
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            owner.loseExecuteAction = "RESERVE";
            c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "RESERVE-BACKGROUND");
            SecurityContextHolder.clearContext();
            assertThat(c.getBean(ReceptionRecovery.class).scan()).isOne();
            assertThat(owner.accepts).hasSize(1);
            assertThat(sql.queryForObject("SELECT receipt FROM bty_appointment_operation", String.class)).isNull();
            assertThat(sql.queryForObject("SELECT phase FROM bty_reception_operation", String.class))
                    .isEqualTo("TO_BOOK");
            sql.update("UPDATE bty_reception_operation SET next_retry_at=DATE_SUB(UTC_TIMESTAMP(),INTERVAL 1 SECOND)");
            assertThat(c.getBean(ReceptionRecovery.class).scan()).isZero();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
        });
    }
    @Test void walkInPreservesRepeatedPhysicalResourceUnits() {
        roomQuantities = true;
        var rule = new PublishServiceDefinitionVersionReq.Requirement("MAIN", "ROOM", null, 2, 0, 0, 17,
                "ANY_QUALIFIED");
        sql.update("UPDATE prd_fulfillment_requirement SET resource_type='ROOM',skill_goods_no=NULL,qty=2");
        business().run(c -> {
            login(LoginUser.merchant("A", "operator")); owner.authority = c.getBean(ResourceSourceAuthorityPort.class);
            var result = c.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", walkIn(), "ROOM-UNITS");
            var detail = c.getBean(WorkOrderService.class).getWorkOrder("E", "S", "A",
                    result.workOrder().workOrderNo());
            assertThat(detail.tasks().getFirst().assignments()).hasSize(2);
            assertThat(detail.tasks().getFirst().assignments().stream().map(a -> a.resourceNo())).containsOnly("ROOM1");
        });
    }
}
