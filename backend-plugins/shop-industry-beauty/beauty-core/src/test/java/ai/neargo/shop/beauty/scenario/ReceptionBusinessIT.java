package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.config.BeautyDefinitionConfiguration;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CheckInProof;
import ai.neargo.shop.beauty.dto.CheckInReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.MyCheckInReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.ReceptionExceptionReq;
import ai.neargo.shop.beauty.dto.ReceptionExceptionVO;
import ai.neargo.shop.beauty.dto.ReceptionIdentityProof;
import ai.neargo.shop.beauty.dto.ResolveReceptionExceptionReq;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceDefinitionService;
import ai.neargo.shop.beauty.service.impl.AppointmentCoordinator;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.ReceptionCoordinator;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 接待（签到、到店后改、接待异常）在行业库：真 MySQL、真资源预约引擎（{@code rsv_*} 与 {@code bty_appointment*} 同库）。
 * 商品目录、人员资格、身份与权限是受控夹具。「被占用」一律用另一张真实预约制造。
 */
class ReceptionBusinessIT extends ReceptionFixture {
    @Test void checkInKeepsScheduleHoldAndNoTasks() {
        business().run(c -> {
            var appointments = c.getBean(AppointmentService.class);
            var p = appointments.previewMyAppointment("USR1", preview(1));
            var root = appointments.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(),
                    List.of(), null), "CREATE");
            String hold = sql.queryForObject("SELECT hold_no FROM bty_appointment", String.class);
            login(LoginUser.merchant("A", "operator"));
            var req = new CheckInReq(root.appointmentNo(),
                    new ReceptionIdentityProof("cr1_" + "c".repeat(43), null, null), root.revision());
            var reception = c.getBean(ReceptionService.class);
            var arrived = assertDoesNotThrow(() -> reception.checkIn("E", "S", "A", req, "ARRIVE"));
            assertThat(arrived.status()).isEqualTo("ARRIVED");
            assertThat(arrived.timing()).isEqualTo("EARLY");
            assertThat(arrived.plannedStartAt()).isEqualTo(p.startAt());
            // 签到不动占用：预约单与引擎里还是那一条已确认的当前占用，也没有新的变更
            assertThat(sql.queryForObject("SELECT hold_no FROM bty_appointment", String.class)).isEqualTo(hold);
            assertThat(sql.queryForMap("SELECT hold_no, status, is_current FROM rsv_booking"))
                    .containsEntry("hold_no", hold).containsEntry("status", "CONFIRMED");
            assertThat(changes()).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_service_task", Integer.class)).isZero();
            assertThat(reception.checkIn("E", "S", "A", req, "ARRIVE")).isEqualTo(arrived);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_reception_operation", Integer.class)).isOne();
            // 到店时刻就是这次受理时定的那个（TDD §2.6 第 12 项：重做靠它认出是这次标的）
            assertThat(arrived.checkedInAt()).isEqualTo(java.time.LocalDateTime.parse(json.readTree(
                    sql.queryForObject("SELECT frozen_payload FROM bty_reception_operation", String.class))
                    .get("arriveAt").asText()).atOffset(java.time.ZoneOffset.UTC));
        });
    }

    @Test void anonymousAppointmentNamesTheMissingIdentityInsteadOfBadRequest() {
        business().run(c -> {
            var appointments = c.getBean(AppointmentService.class);
            var p = appointments.previewMyAppointment("USR1", preview(1));
            var root = appointments.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(),
                    List.of(), null), "CREATE");
            login(LoginUser.merchant("A", "operator"));
            var reception = c.getBean(ReceptionService.class);
            // 代客预约时既没选会员也没登记临客：只有 BTG 占位
            sql.update("UPDATE bty_appointment SET customer_ref=NULL, guest_ref='BTG0000000000000001'"
                    + " WHERE appointment_no=?", root.appointmentNo());
            for (var proof : java.util.Arrays.asList(null,
                    new ReceptionIdentityProof(null, "BTG0000000000000001", "t".repeat(43)))) {
                assertThatThrownBy(() -> reception.checkIn("E", "S", "A",
                        new CheckInReq(root.appointmentNo(), proof, root.revision()), "ANON-" + (proof == null)))
                        .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode())
                                .isEqualTo(ErrorCode.BEAUTY_IDENTITY_REQUIRED));
            }
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class))
                    .isEqualTo("CONFIRMED");
        });
    }

    @Test void consumerNeedsOwnIdentityAndLiveStoreChallenge() {
        business().run(c -> {
            var appointments = c.getBean(AppointmentService.class);
            var p = appointments.previewMyAppointment("USR1", preview(1));
            var root = appointments.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(),
                    List.of(), null), "CREATE");
            var reception = c.getBean(ReceptionService.class);
            login(LoginUser.merchant("A", "operator"));
            var challenge = reception.issueArrivalChallenge("E", "S", "A", "CODE");
            login(LoginUser.consumer("USR1", "customer"));
            var req = new MyCheckInReq(root.appointmentNo(),
                    new CheckInProof("mc1_" + "m".repeat(43), challenge.code()), root.revision());
            proofUser = "OTHER";
            assertThatThrownBy(() -> reception.checkInMyAppointment("USR1", req, "ARRIVE"))
                    .isInstanceOf(BizException.class);
            proofUser = "USR1";
            var result = assertDoesNotThrow(() -> reception.checkInMyAppointment("USR1", req, "ARRIVE"));
            assertThat(result.status()).isEqualTo("ARRIVED");
        });
    }
    /** 第二批 AC7、AC8：没了结的列得出；了结记下怎么办、谁、几时，重复提交不改；别人换个说法再了结要说清。 */
    @Test void exceptionIsListedAndResolvedOnce() {
        business().run(c -> {
            var root = create(c);
            login(LoginUser.merchant("A", "operator"));
            var reception = c.getBean(ReceptionService.class);
            var asked = new ReceptionExceptionReq(root.appointmentNo(), "LATE", "REQUEST_RESCHEDULE", "塞车",
                    root.revision());
            var raised = reception.coordinateReceptionException("E", "S", "A", asked, "EX");
            assertThat(reception.listReceptionExceptions("E", "S", "A", true, null)).singleElement().satisfies(row -> {
                assertThat(row.exception()).isEqualTo(raised);
                assertThat(row.kind()).isEqualTo("LATE");
                assertThat(row.proposal()).isEqualTo("REQUEST_RESCHEDULE");
                assertThat(row.reason()).isEqualTo("塞车");
                assertThat(row.createdBy()).isEqualTo("A");
                assertThat(row.createdAt()).isNotNull();
                assertThat(row.appointmentStatus()).isEqualTo("CONFIRMED");
            });
            assertThat(reception.listReceptionExceptions("E", "OTHER-S", "A", true, null)).isEmpty();

            var kept = new ResolveReceptionExceptionReq(raised.requestNo(), ResolveReceptionExceptionReq.KEPT, "等了十分钟");
            var done = reception.resolveReceptionException("E", "S", "A", kept);
            assertThat(done.state()).isEqualTo(ReceptionExceptionVO.RESOLVED);
            assertThat(done.resolvedBy()).isEqualTo("A");
            assertThat(done.resolvedAt()).isNotNull();
            assertThat(reception.resolveReceptionException("E", "S", "A", kept)).isEqualTo(done);
            assertThatThrownBy(() -> reception.resolveReceptionException("E", "S", "A",
                    new ResolveReceptionExceptionReq(raised.requestNo(), ResolveReceptionExceptionReq.CANCELLED, null)))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.args()).contains(BeautyReasons.EXCEPTION_RESOLVED));
            assertThat(reception.listReceptionExceptions("E", "S", "A", true, null)).isEmpty();
            assertThat(reception.listReceptionExceptions("E", "S", "A", false, root.appointmentNo()))
                    .singleElement().satisfies(row -> assertThat(row.exception()).isEqualTo(done));
            assertThat(reception.coordinateReceptionException("E", "S", "A", asked, "EX")).isEqualTo(done);
            assertThatThrownBy(() -> reception.resolveReceptionException("E", "S", "A",
                    new ResolveReceptionExceptionReq("NONE", ResolveReceptionExceptionReq.KEPT, null)))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            allowed = false;
            assertThatThrownBy(() -> reception.resolveReceptionException("E", "S", "A", kept))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test void exceptionReplayIsAtomicWithAction() {
        business().run(c -> {
            var appointments = c.getBean(AppointmentService.class);
            var p = appointments.previewMyAppointment("USR1", preview(1));
            var root = appointments.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(),
                    List.of(), null), "CREATE");
            login(LoginUser.merchant("A", "operator"));
            var req = new ReceptionExceptionReq(root.appointmentNo(), "LATE", "REQUEST_RESCHEDULE",
                    "private-reason", root.revision());
            var reception = c.getBean(ReceptionService.class);
            var result = assertDoesNotThrow(() -> reception.coordinateReceptionException("E", "S", "A", req, "EX"));
            assertThat(result.state()).isEqualTo("PENDING_REVIEW");
            assertThat(result.affectedTaskNos()).isEmpty();
            assertThat(reception.coordinateReceptionException("E", "S", "A", req, "EX")).isEqualTo(result);
            // 申请整笔记在接待操作行上：申请号就是接待操作号，原因在冻结参数里
            assertThat(result.requestNo()).isEqualTo(result.operationNo());
            assertThat(sql.queryForObject("SELECT frozen_payload FROM bty_reception_operation WHERE action="
                    + "'RECEPTION_EXCEPTION'", String.class)).contains("private-reason", "REQUEST_RESCHEDULE");
            // 申请只核对、不改预约：没有新的变更，占用不动
            assertThat(changes()).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking WHERE is_current=1", Integer.class)).isOne();
        });
    }

    @Test void reassignsCheckedInWithFrozenRules() {
        business().run(c -> {
            var appointments = c.getBean(AppointmentService.class);
            var p = appointments.previewMyAppointment("USR1", preview(2));
            var root = appointments.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(),
                    List.of(), null), "CREATE");
            login(LoginUser.merchant("A", "operator"));
            var arrived = c.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    new CheckInReq(root.appointmentNo(),
                            new ReceptionIdentityProof("cr1_" + "c".repeat(43), null, null), root.revision()),
                                    "ARRIVE");
            definition(17, 9, 12, List.of(), "REQ2");
            quotePrice = 5000;
            var changed = assertDoesNotThrow(() -> c.getBean(ReceptionCoordinator.class).reassign("E", "S", "A",
                    root.appointmentNo(), arrived.revision(), List.of(new AppointmentAssignmentReq(0, "REQ",
                            "R2", "P2"),
                            new AppointmentAssignmentReq(1, "REQ", "R2", "P2")), start.plusMinutes(60), "REASSIGN"));
            assertThat(changed.state()).isEqualTo("SUCCEEDED");
            var fresh = appointments.getAppointment("E", "S", "A", root.appointmentNo());
            assertThat(fresh.items()).allSatisfy(item -> {
                assertThat(item.definitionVersionNo()).isEqualTo("1");
                assertThat(item.durationMin()).isEqualTo(17); assertThat(item.priceMinor()).isEqualTo(1000);
            });
            assertThat(fresh.assignments().getFirst().startAt()).isEqualTo(start.plusMinutes(57));
            assertThat(fresh.assignments().getFirst().endAt()).isEqualTo(start.plusMinutes(81));
            assertThat(sql.queryForObject("SELECT checked_in_at FROM bty_appointment", java.time.LocalDateTime.class))
                    .isEqualTo(arrived.checkedInAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
            assertThat(changed.action()).isEqualTo("RECEPTION_CHANGE");
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("ARRIVED");
            assertThat(actions()).containsExactly("CREATE/SUPERSEDED", "RECEPTION_CHANGE/CONFIRMED");
            // 到店后改在同一事务里换掉占用：旧占用按改约释放，新占用挂在预约单上
            assertThat(sql.queryForList("SELECT CONCAT(status,'/',COALESCE(termination_reason,'-')) FROM rsv_booking "
                    + "ORDER BY id", String.class)).containsExactly("RELEASED/RESCHEDULED", "CONFIRMED/-");
            assertThat(sql.queryForObject("SELECT b.is_current FROM rsv_booking b JOIN bty_appointment a "
                    + "ON a.hold_no=b.hold_no", Integer.class)).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_work_order", Integer.class)).isZero();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_item", Integer.class)).isEqualTo(4);
            // 到店后店里换成 P2 来做，顾客原来指定的还是 P1
            assertThat(sql.queryForList("SELECT requested_personnel_no FROM bty_appointment_item "
                    + "WHERE status='CONFIRMED'", String.class)).containsExactly("P1", "P1");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"KEEP", "CHANGE_RESOURCE", "CHANGE_TIME"})
    void receptionRetainsRepeatedResourceUnits(String change) {
        rooms();
        business().withUserConfiguration(BeautyDefinitionConfiguration.class)
                .withBean(ServiceProductFactsPort.class, () -> (entity, store, sku) -> {
                    outside();
                    return new ServiceProductFactsPort.Fact(entity, store, sku, "G", 1000, 17, 7L, 0L);
                }).run(c -> {
                    login(LoginUser.merchant("A", "operator"));
                    var published = c.getBean(ServiceDefinitionService.class).publishDefinitionVersion("E", "S", "A",
                            new PublishServiceDefinitionVersionReq("SKU", 1L,
                                    new PublishServiceDefinitionVersionReq.Duration(17, 3, 4), List.of(
                                            new PublishServiceDefinitionVersionReq.Requirement("MAIN", "STAFF", "G",
                                                    1, 0, 0, 17, "ANY_QUALIFIED"),
                                            new PublishServiceDefinitionVersionReq.Requirement("ROOM", "ROOM", null,
                                                    2, 0, 0, 17, "ANY_QUALIFIED"))), "PUBLISH-QUANTITY");
                    var root = create(c);
                    login(LoginUser.merchant("A", "operator"));
                    var originalDetail = c.getBean(AppointmentService.class).getAppointment("E", "S", "A",
                            root.appointmentNo());
                    assertThat(originalDetail.items()).allSatisfy(item -> assertThat(item.definitionVersionNo())
                            .isEqualTo(published.definitionVersionNo()));
                    assertThat(originalDetail.assignments().stream().map(a -> a.resourceNo()))
                            .containsExactlyInAnyOrder("R1", "ROOM1", "ROOM1");
                    login(LoginUser.merchant("A", "operator"));
                    var arrived = c.getBean(ReceptionService.class).checkIn("E", "S", "A",
                            request(root.appointmentNo(), root.revision()), "ARRIVE");
                    var coordinator = c.getBean(ReceptionCoordinator.class);
                    var original = originalDetail.assignments().stream().map(a -> new AppointmentAssignmentReq(0,
                            a.requirementNo(), a.resourceNo(), a.personnelNo())).toList();
                    assertThatThrownBy(() -> coordinator.reassign("E", "S", "A", root.appointmentNo(),
                            arrived.revision(), original, start, "EXPLICIT-DUPLICATE"))
                            .isInstanceOf(BizException.class);
                    var requested = new ArrayList<AppointmentAssignmentReq>();
                    if ("CHANGE_RESOURCE".equals(change)) {
                        requested.addAll(original);
                        var room = requested.stream().filter(a -> "ROOM1".equals(a.resourceNo()))
                                .findFirst().orElseThrow();
                        requested.set(requested.indexOf(room),
                                new AppointmentAssignmentReq(0, room.requirementNo(), "ROOM2", null));
                    }
                    var chosenStart = "CHANGE_TIME".equals(change) ? start.plusHours(1) : start;
                    var result = assertDoesNotThrow(() -> coordinator.reassign("E", "S", "A", root.appointmentNo(),
                            arrived.revision(), requested, chosenStart, "QUANTITY"));
                    if ("KEEP".equals(change)) {
                        assertThat(result).isNull();
                        assertThat(changes()).isOne();
                    } else {
                        assertThat(result).isNotNull();
                        assertThat(result.state()).isEqualTo("SUCCEEDED");
                        assertThat(actions()).containsExactly("CREATE/SUPERSEDED", "RECEPTION_CHANGE/CONFIRMED");
                        var fresh = c.getBean(AppointmentService.class).getAppointment("E", "S", "A",
                                root.appointmentNo());
                        assertThat(fresh.appointment().startAt()).isEqualTo(chosenStart);
                        assertThat(fresh.assignments().stream().map(a -> a.resourceNo())).containsExactlyInAnyOrder(
                                "R1", "ROOM1", "CHANGE_RESOURCE".equals(change) ? "ROOM2" : "ROOM1");
                    }
                });
    }

    @Test void unknownCurrentRevisionOrStaleHoldRejectsCheckIn() {
        business().run(c -> {
            var root = create(c); login(LoginUser.merchant("A", "operator"));
            var req = request(root.appointmentNo(), root.revision()); var service = c.getBean(ReceptionService.class);
            // 预约单指向的当前版本对不上（不存在的修订）：拒绝签到，不留接待操作
            sql.update("UPDATE bty_appointment SET current_revision=99");
            assertThatThrownBy(() -> service.checkIn("E", "S", "A", req, "ARRIVE")).isInstanceOf(BizException.class);
            sql.update("UPDATE bty_appointment SET current_revision=1");
            // 引擎里那条占用已不是当前占用：同样拒绝
            sql.update("UPDATE rsv_booking SET is_current=0");
            assertThatThrownBy(() -> service.checkIn("E", "S", "A", req, "ARRIVE")).isInstanceOf(BizException.class);
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("CONFIRMED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_reception_operation", Integer.class)).isZero();
            sql.update("UPDATE rsv_booking SET is_current=1");
            assertThat(service.checkIn("E", "S", "A", req, "ARRIVE").status()).isEqualTo("ARRIVED");
        });
    }
    @ParameterizedTest @ValueSource(strings = {"EARLY", "ON_TIME", "LATE", "ENDED"})
    void earlyLateAndEndedBoundaries(String timing) {
        business().run(c -> {
            var root = create(c); login(LoginUser.merchant("A", "operator"));
            clockAt = start.toInstant().plusSeconds(switch (timing) {
                case "EARLY" -> -1; case "ON_TIME" -> 0; case "LATE" -> 1; default -> 17 * 60;
            });
            var service = c.getBean(ReceptionService.class); var req = request(root.appointmentNo(), root.revision());
            if ("ENDED".equals(timing)) {
                assertThatThrownBy(() -> service.checkIn("E", "S", "A", req, "ARRIVE"))
                        .isInstanceOfSatisfying(BizException.class, failure -> assertThat(failure.errorCode())
                                .isEqualTo(ErrorCode.BEAUTY_ARRIVAL_REQUIRES_RESCHEDULE));
            } else {
                var result = service.checkIn("E", "S", "A", req, "ARRIVE");
                assertThat(result.timing()).isEqualTo(timing);
                        assertThat(result.checkedInAt().toInstant()).isEqualTo(clockAt);
            }
        });
    }
    @Test void arrivalAndExceptionAuditFailuresRollBackAllLocalEffects() {
        business().run(c -> {
            var root = create(c); login(LoginUser.merchant("A", "operator"));
            var reception = c.getBean(ReceptionService.class); failAt = "ARRIVE";
            assertThatThrownBy(() -> reception.checkIn("E", "S", "A",
                    request(root.appointmentNo(), root.revision()), "ARRIVE")).hasMessage("reception-step-rollback");
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("CONFIRMED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_reception_operation", Integer.class)).isZero();
            failAt = "EXCEPTION";
            assertThatThrownBy(() -> reception.coordinateReceptionException("E", "S", "A",
                    new ReceptionExceptionReq(root.appointmentNo(), "LATE", "KEEP_WAITING", "reason", root.revision()),
                    "EX")).hasMessage("reception-step-rollback");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_reception_operation", Integer.class)).isZero();
            failAt = null;
            assertThat(reception.checkIn("E", "S", "A", request(root.appointmentNo(), root.revision()), "ARRIVE")
                    .status()).isEqualTo("ARRIVED");
        });
    }
    @Test void currentScopeAndPermissionAreRecheckedOnSuccessfulReplay() {
        business().run(c -> {
            var root = create(c); login(LoginUser.merchant("A", "operator"));
            var service = c.getBean(ReceptionService.class); var req = request(root.appointmentNo(), root.revision());
            assertThatThrownBy(() -> service.checkIn("E", "OTHER", "A", req,
                    "ARRIVE")).isInstanceOf(BizException.class);
            service.checkIn("E", "S", "A", req, "ARRIVE"); customerAllowed = false;
            assertThatThrownBy(() -> service.checkIn("E", "S", "A", req, "ARRIVE")).isInstanceOf(BizException.class);
            customerAllowed = true; allowed = false;
            assertThatThrownBy(() -> service.checkIn("E", "S", "A", req, "ARRIVE")).isInstanceOf(BizException.class);
        });
    }
    @Test void replacementRejectsWithoutChangingOldArrangement() {
        var competitor = new AtomicReference<MyAppointmentVO>();
        // 到店后改的试算刚提交、还没改约时，另一位顾客抢先约走了 P2 的那个时段（另一个线程、另一个事务）
        afterPreviewCommit = () -> competitor.set(elsewhere(() -> {
            login(LoginUser.consumer("USR2", "second"));
            var appointments = context.getBean(AppointmentService.class);
            var p = appointments.previewMyAppointment("USR2", new PreviewMyAppointmentReq("S",
                    List.of(new AppointmentItemReq("SKU", 1)), start.plusMinutes(60), "P2"));
            return appointments.createMyAppointment("USR2", new CreateMyAppointmentReq(p.previewNo(), List.of(),
                    null), "COMPETITOR");
        }));
        reception().run(c -> {
            context = c;
            var root = create(c); login(LoginUser.merchant("A", "operator"));
            var arrived = c.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(root.appointmentNo(), root.revision()), "ARRIVE");
            var coordinator = c.getBean(ReceptionCoordinator.class);
            var assignments = List.of(new AppointmentAssignmentReq(0, "REQ", "R2", "P2"));
            String hold = sql.queryForObject("SELECT hold_no FROM bty_appointment WHERE appointment_no=?",
                    String.class, root.appointmentNo());
            armed = true;
            var rejected = coordinator.reassign("E", "S", "A", root.appointmentNo(), arrived.revision(), assignments,
                    start.plusMinutes(60), "REASSIGN");
            assertThat(competitor.get().status()).isEqualTo("CONFIRMED");
            assertThat(rejected.state()).isEqualTo("REJECTED");
            assertThat(sql.queryForObject("SELECT reject_code FROM bty_appointment_revision WHERE change_no=?",
                    String.class, rejected.operationNo())).isEqualTo("CAPACITY_UNAVAILABLE");
            // 被拒：原占用、当前版本、到店状态都不动
            assertThat(sql.queryForMap("SELECT hold_no, current_revision, status FROM bty_appointment "
                    + "WHERE appointment_no=?", root.appointmentNo())).containsEntry("hold_no", hold)
                    .containsEntry("current_revision", 1L).containsEntry("status", "ARRIVED");
            assertThat(c.getBean(AppointmentCoordinator.class)
                    .currentHold(c.getBean(AppointmentPersistence.class).root(root.appointmentNo()))
                    .hold().holdNo()).isEqualTo(hold);
            // 同键重放照原样返回被拒的结果
            assertThat(coordinator.reassign("E", "S", "A", root.appointmentNo(), arrived.revision(), assignments,
                    start.plusMinutes(60), "REASSIGN").operationNo()).isEqualTo(rejected.operationNo());
            login(LoginUser.consumer("USR2", "second"));
            c.getBean(AppointmentService.class).cancelMyAppointment("USR2", competitor.get().appointmentNo(),
                    new CancelAppointmentReq(competitor.get().revision(), "free"), "FREE");
            login(LoginUser.merchant("A", "operator"));
            assertThat(coordinator.reassign("E", "S", "A", root.appointmentNo(), arrived.revision(), assignments,
                    start.plusMinutes(60), "RETRY").state()).isEqualTo("SUCCEEDED");
        });
    }

    @Test void consumerRejectsGuessedExpiredAndForeignStoreChallenges() {
        business().run(c -> {
            var root = create(c); var reception = c.getBean(ReceptionService.class);
            login(LoginUser.merchant("A", "operator"));
            var challenge = reception.issueArrivalChallenge("E", "S", "A", "CODE");
            login(LoginUser.consumer("USR1", "customer"));
            var guessed = new MyCheckInReq(root.appointmentNo(), new CheckInProof("mc1_" + "m".repeat(43),
                    "x".repeat(43)), root.revision());
            assertThatThrownBy(() -> reception.checkInMyAppointment("USR1", guessed, "ARRIVE"))
                    .isInstanceOf(BizException.class);
            var req = new MyCheckInReq(root.appointmentNo(), new CheckInProof("mc1_" + "m".repeat(43),
                    challenge.code()),
                    root.revision());
            sql.update("UPDATE bty_arrival_challenge SET store_no='OTHER'");
            assertThatThrownBy(() -> reception.checkInMyAppointment("USR1", req, "ARRIVE"))
                    .isInstanceOf(BizException.class);
            sql.update("UPDATE bty_arrival_challenge SET store_no='S'");
            clockAt = challenge.expiresAt().toInstant();
            assertThatThrownBy(() -> reception.checkInMyAppointment("USR1", req, "ARRIVE"))
                    .isInstanceOf(BizException.class);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_reception_operation", Integer.class)).isZero();
        });
    }
    @Test void replacementRejectsPartialOffGridPastDisabledAndExistingOrder() {
        business().run(c -> {
            var root = create(c); login(LoginUser.merchant("A", "operator"));
            var arrived = c.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(root.appointmentNo(), root.revision()), "ARRIVE");
            var coordinator = c.getBean(ReceptionCoordinator.class);
            var desired = List.of(new AppointmentAssignmentReq(0, "REQ", "R2", "P2"));
            for (var invalid : List.of(start.plusSeconds(1), start.minusDays(2))) {
                assertThatThrownBy(() -> coordinator.reassign("E", "S", "A", root.appointmentNo(),
                        arrived.revision(), desired, invalid, "INVALID")).isInstanceOf(BizException.class);
            }
            assertThatThrownBy(() -> coordinator.reassign("E", "S", "A", root.appointmentNo(), arrived.revision(),
                    List.of(new AppointmentAssignmentReq(1, "REQ", "R2", "P2")), start, "INVALID"))
                    .isInstanceOf(BizException.class);
            try (var instant = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
                Instant elapsed = start.plusMinutes(1).toInstant(); instant.when(Instant::now).thenReturn(elapsed);
                assertThatThrownBy(() -> coordinator.reassign("E", "S", "A", root.appointmentNo(),
                        arrived.revision(), desired, null, "IMPLICIT")).isInstanceOf(BizException.class);
            }
            sql.update("UPDATE prd_service_definition SET status='INACTIVE'");
            assertThatThrownBy(() -> coordinator.reassign("E", "S", "A", root.appointmentNo(), arrived.revision(),
                    desired, start, "DISABLED")).isInstanceOf(BizException.class);
            sql.update("UPDATE prd_service_definition SET status='ACTIVE'");
            seed("bty_work_order", "work_order_no", "WO", "store_no", "S", "appointment_no", root.appointmentNo(),
                    "customer_ref", "USR1", "status", "OPEN", "scope_revision", 1, "scope_frozen", false);
            // V9.1：开过工单的预约自己记着工单号，预约侧的护栏看的是这一列
            sql.update("UPDATE bty_appointment SET work_order_no='WO' WHERE appointment_no=?", root.appointmentNo());
            assertThatThrownBy(() -> coordinator.reassign("E", "S", "A", root.appointmentNo(), arrived.revision(),
                    desired, start, "HAS-ORDER")).isInstanceOf(BizException.class);
            // 全部在试算或受理前挡下：只有新约那一次变更，占用不动
            assertThat(changes()).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking", Integer.class)).isOne();
        });
    }
    @Test void checkInRacesCancelOnIndependentConnections() {
        business().run(c -> {
            var root = create(c);
            var gate = new CountDownLatch(1);
            var started = new CountDownLatch(2);
            try (var executor = Executors.newFixedThreadPool(2);
                    var connection = database.industryHandle().getConnection()) {
                connection.setAutoCommit(false);
                try (var statement = connection.prepareStatement("SELECT id FROM bty_appointment "
                        + "WHERE appointment_no=? FOR UPDATE")) {
                    statement.setString(1, root.appointmentNo()); statement.executeQuery().close();
                }
                var arrive = executor.submit(() -> {
                    login(LoginUser.merchant("A", "operator")); started.countDown(); gate.await();
                    try { c.getBean(ReceptionService.class).checkIn("E", "S", "A",
                            request(root.appointmentNo(), root.revision()), "ARRIVE"); return true; }
                    catch (BizException rejected) { return false; }
                    finally { SecurityContextHolder.clearContext(); }
                });
                var cancel = executor.submit(() -> {
                    login(LoginUser.merchant("B", "operator")); started.countDown(); gate.await();
                    try { c.getBean(AppointmentService.class).cancelAppointment("E", "S", "B", root.appointmentNo(),
                            new CancelAppointmentReq(root.revision(), "cancel"), "CANCEL"); return true; }
                    catch (BizException rejected) { return false; }
                    finally { SecurityContextHolder.clearContext(); }
                });
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue(); gate.countDown(); connection.commit();
                boolean arrived = arrive.get(15, TimeUnit.SECONDS), cancelled = cancel.get(15, TimeUnit.SECONDS);
                assertThat(arrived ^ cancelled).isTrue();
                assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class))
                        .isEqualTo(arrived ? "ARRIVED" : "CANCELLED");
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
    }

    @Test void replacementBeforeBufferMustAlsoRemainInFuture() {
        sql.update("UPDATE prd_service_definition SET buffer_before_min=10");
        business().run(c -> {
            var root = create(c); login(LoginUser.merchant("A", "operator"));
            var arrived = c.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(root.appointmentNo(), root.revision()), "ARRIVE");
            var nextGrid = Instant.ofEpochSecond((Instant.now().getEpochSecond() / 300 + 1) * 300)
                    .atOffset(ZoneOffset.UTC);
            assertThatThrownBy(() -> c.getBean(ReceptionCoordinator.class).reassign("E", "S", "A",
                    root.appointmentNo(), arrived.revision(),
                    List.of(new AppointmentAssignmentReq(0, "REQ", "R2", "P2")), nextGrid, "BUFFER"))
                    .isInstanceOf(BizException.class);
            assertThat(changes()).isOne();
            assertThat(sql.queryForObject("SELECT current_revision FROM bty_appointment", Long.class))
                    .isOne();
        });
    }
    @Test void exceptionReportsOnlyActualScopedTasksAndLeavesArrangementUntouched() {
        business().run(c -> {
            var root = create(c); login(LoginUser.merchant("A", "operator"));
            workOrder("W", "S"); workOrder("OTHER-W", "OTHER");
            sql.update("UPDATE bty_work_order SET entity_no='OTHER-E' WHERE work_order_no='OTHER-W'");
            sql.update("UPDATE bty_work_order SET appointment_no=? WHERE tenant_no='MAIN' "
                    + "AND entity_no='E' AND store_no='S' AND work_order_no='W'", root.appointmentNo());
            sql.update("UPDATE bty_work_order SET appointment_no=? WHERE tenant_no='MAIN' "
                    + "AND entity_no='OTHER-E' AND store_no='OTHER' AND work_order_no='OTHER-W'", root.appointmentNo());
            task("TASK", "W"); task("FOREIGN-TASK", "OTHER-W"); task("DELETED-TASK", "W");
            sql.update("UPDATE bty_service_task SET entity_no='OTHER-E' WHERE task_no='FOREIGN-TASK'");
            sql.update("UPDATE bty_service_task SET deleted=1 WHERE task_no='DELETED-TASK'");
            var req = new ReceptionExceptionReq(root.appointmentNo(), "CONFLICT", "KEEP_WAITING", "private reason",
                    root.revision());
            var service = c.getBean(ReceptionService.class);
            var result = service.coordinateReceptionException("E", "S", "A", req, "EX");
            assertThat(result.affectedTaskNos()).containsExactly("TASK");
            assertThat(service.coordinateReceptionException("E", "S", "A", req, "EX")).isEqualTo(result);
            assertThat(actions()).containsExactly("CREATE/CONFIRMED");
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment", String.class)).isEqualTo("CONFIRMED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking WHERE is_current=1", Integer.class)).isOne();
        });
    }

    /** 落定过的变更数（修订行有变更号的才是一次变更）。 */
    private int changes() {
        return sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_revision WHERE change_no IS NOT NULL",
                Integer.class);
    }
    /** 落定过的变更，按版本先后：动作/状态。 */
    private List<String> actions() {
        return sql.queryForList("SELECT CONCAT(action,'/',status) FROM bty_appointment_revision "
                + "WHERE change_no IS NOT NULL ORDER BY arrangement_revision", String.class);
    }

    /** 抢占钩子：到店后改的试算行提交之后、改约之前，在另一个线程里跑 {@link #afterPreviewCommit}。 */
    private volatile boolean armed;
    private Runnable afterPreviewCommit;
    private AssertableApplicationContext context;
    private ApplicationContextRunner reception() {
        return business().withInitializer(application -> application.getBeanFactory().addBeanPostProcessor(
                BeautyFailureInjection.afterCall(BeautyMappers.AppointmentArrangementMapper.class, "insert",
                        row -> armed && row instanceof BtyAppointmentArrangement draft
                                && draft.getAppointmentNo() != null,
                        () -> {
                            armed = false;
                            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                                @Override public void afterCommit() { afterPreviewCommit.run(); }
                            });
                        })));
    }
    /** 在另一个线程（自己的登录、自己的事务）里做完再回来。 */
    private static <T> T elsewhere(Callable<T> work) {
        try (var executor = Executors.newSingleThreadExecutor()) {
            return executor.submit(() -> {
                try { return work.call(); } finally { SecurityContextHolder.clearContext(); }
            }).get(30, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }
}
