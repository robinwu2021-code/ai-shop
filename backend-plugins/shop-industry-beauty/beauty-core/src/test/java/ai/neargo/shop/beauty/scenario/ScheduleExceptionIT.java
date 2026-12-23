package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.AffectedAppointmentQuery;
import ai.neargo.shop.beauty.dto.AffectedAppointmentVO;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PublicAvailabilityQuery;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.ScheduleExceptionVO;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.dto.UpdateWeeklyScheduleReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.AppointmentAvailabilityService;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.StoreResourceService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.beauty.service.impl.ScheduleExceptionServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreResourceServiceImpl;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 请假、停约与受影响的预约（TDD-美业请假与停用技师；真实 MySQL，设完用真实匹配去约、去开工）。预约在台北 18:00；服务 17 分钟，前后另占几分钟准备与收尾。 */
class ScheduleExceptionIT extends StoreSaleFixture {
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private static final AffectedAppointmentQuery PENDING = new AffectedAppointmentQuery(null, null, null, null, null);
    private final LocalDate day = start.atZoneSameInstant(TAIPEI).toLocalDate();
    /** 人员已停用。 */
    private boolean suspended;
    /** 任职到这时为止；键是人员号。 */
    private final Map<String, Instant> leaving = new HashMap<>();

    @BeforeEach
    void employmentsCanEnd() {
        var seeded = employments;
        employments = new StaffEmploymentFactsPort() {
            @Override
            public OwnerFacts owner(String tenantNo, String entityNo, Set<String> storeNos) {
                return seeded.owner(tenantNo, entityNo, storeNos);
            }

            @Override
            public List<Employment> employments(EmploymentQuery query) {
                return seeded.employments(query).stream().map(e -> new Employment(e.personnelNo(),
                        suspended && "P1".equals(e.personnelNo()) ? "SUSPENDED" : e.personnelStatus(),
                        e.assignmentNo(), e.storeNo(), e.status(), e.publicVisible(), e.validFrom(),
                        leaving.get(e.personnelNo()))).toList();
            }
        };
    }

    /** AC1：请了假的那位约不到，别的技师照常。 */
    @Test
    void technicianOnLeaveIsNotOfferedWhileOthersAre() {
        business().run(context -> {
            leave(context, "P1", day, day, "00:00", "00:00");
            unavailable(() -> bookWith(context, "P1", start, "P1"));
            assertThat(bookWith(context, "P2", start, "P2").status()).isEqualTo("CONFIRMED");
        });
    }

    /** AC1：一天里的一段只挡这一段；连续几天每天都挡，之外的日子照常；跨夜的段算到次日。 */
    @Test
    void leaveCoversPartOfADayOrSeveralDays() {
        business().run(context -> {
            leave(context, "P1", day, day.plusDays(1), "17:00", "19:00");
            unavailable(() -> bookWith(context, "P1", start, "DAY1"));
            unavailable(() -> bookWith(context, "P1", start.plusDays(1), "DAY2"));
            assertThat(bookWith(context, "P1", start.plusMinutes(65), "AFTER").status()).isEqualTo("CONFIRMED");
            assertThat(bookWith(context, "P1", start.plusDays(2), "DAY3").status()).isEqualTo("CONFIRMED");

            leave(context, "P2", day, day, "20:00", "18:05"); // 当晚到次日 18:05
            unavailable(() -> bookWith(context, "P2", start.plusDays(1), "NIGHT"));
            assertThat(bookWith(context, "P2", start.plusDays(1).plusMinutes(10), "LATER").status())
                    .isEqualTo("CONFIRMED");
        });
    }

    /** AC2：停约之后顾客自助预约、可约查询、现场开单、加项都排不出人。 */
    @Test
    void closedStoreTakesNoAppointmentWalkInOrAddedItem() {
        business().run(context -> {
            var opened = arrive(context, book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo());
            assertThat(candidates(context)).isPositive();
            leave(context, null, day, day, "00:00", "00:00");

            assertThat(candidates(context)).isZero();
            unavailable(() -> bookWith(context, "P2", start, "ONLINE"));
            login(LoginUser.merchant("A", "operator"));
            unavailable(() -> context.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A",
                    new ReceiveWalkInReq("S", "cr1_" + "c".repeat(43), null, List.of(new AppointmentItemReq("SKU", 1)),
                            List.of(), start.plusHours(1)), "WALKIN"));
            unavailable(() -> context.getBean(WorkOrderItemService.class).addItem("E", "S", "A", opened.workOrderNo(),
                    new AddWorkOrderItemReq(workOrderRevision(opened), "SKU", "P2", start.plusHours(1)), "ADD"));
        });
    }

    /** AC3：有预约也能请假，预约原样不动。 */
    @Test
    void leaveIsSavedWhileBookingsStand() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK");
            var saved = leave(context, "P1", day, day, "00:00", "00:00");
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("CONFIRMED");
            assertThat(reserved()).isPositive();
            assertThat(affected(context, PENDING)).singleElement().satisfies(value -> {
                assertThat(value.appointmentNo()).isEqualTo(booked.appointmentNo());
                assertThat(value.startAt()).isEqualTo(start.toInstant());
                assertThat(value.personnelNo()).isEqualTo("P1");
                assertThat(value.cause()).isEqualTo(AffectedAppointmentVO.STAFF_LEAVE);
            });
            assertThat(service(context).list("E", "S")).containsExactly(saved);
            assertThat(saved.timezone()).isEqualTo("Asia/Taipei");
        });
    }

    /** AC3：保存之前按日期时刻查，得到会受影响的那几笔；段外的、别人的不算；不给原因。 */
    @Test
    void affectedBookingsAreKnownBeforeSaving() {
        business().run(context -> {
            var first = bookWith(context, "P1", start, "ONE").appointmentNo();
            var second = bookWith(context, "P2", start.plusHours(1), "TWO").appointmentNo();
            assertThat(numbers(affected(context, period(null, "17:00", "19:05")))).containsExactly(first, second);
            assertThat(numbers(affected(context, period(null, "17:00", "18:55")))).containsExactly(first);
            assertThat(numbers(affected(context, period("P2", "00:00", "00:00")))).containsExactly(second);
            assertThat(affected(context, period("P1", "18:25", "19:00"))).isEmpty();
            assertThat(affected(context, period(null, "17:00", "18:55"))).singleElement()
                    .satisfies(value -> assertThat(value.cause()).isNull());
            assertThat(affected(context, PENDING)).isEmpty();
        });
    }

    /** AC4：请了假或停了约，已约的客人来了照样开单、收款、开工、做完。 */
    @Test
    void bookedCustomerCanStillBeServedDuringLeaveOrClosure() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK");
            leave(context, "P1", day, day, "00:00", "00:00");
            leave(context, null, day, day, "00:00", "00:00");
            var opened = arrive(context, booked.appointmentNo());
            paid(context, resubmit(context, opened.workOrderNo(), "SALE", List.of(taskAt(1))).storeOrder()
                    .storeOrderNo(), 1000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            assertThat(taskStatus(taskAt(1))).isEqualTo("IN_SERVICE");
            finishAt(context, opened.workOrderNo(), taskAt(1), 5);
            assertThat(taskStatus(taskAt(1))).isEqualTo("DONE");
        });
    }

    /** AC5：撤掉后马上能约；重复撤直接成功；撤不存在的 404。 */
    @Test
    void cancelledLeaveIsBookableAgain() {
        business().run(context -> {
            var saved = leave(context, "P1", day, day, "00:00", "00:00");
            unavailable(() -> bookWith(context, "P1", start, "BLOCKED"));
            service(context).cancel("E", "S", saved.exceptionNo());
            service(context).cancel("E", "S", saved.exceptionNo());
            assertThat(service(context).list("E", "S")).isEmpty();
            assertThat(bookWith(context, "P1", start, "BACK").status()).isEqualTo("CONFIRMED");
            fails(ErrorCode.NOT_FOUND, () -> service(context).cancel("E", "S", "GONE"));
            fails(ErrorCode.NOT_FOUND, () -> service(context).cancel("E", "S", "W1")); // 每周班表不从这里撤
        });
    }

    /** AC5：重叠的两条各管各的，撤一条另一条还在。 */
    @Test
    void overlappingLeavesAreCancelledOneByOne() {
        business().run(context -> {
            var whole = leave(context, "P1", day, day, "00:00", "00:00");
            var evening = leave(context, "P1", day, day, "17:00", "19:00");
            service(context).cancel("E", "S", whole.exceptionNo());
            unavailable(() -> bookWith(context, "P1", start, "EVENING"));
            service(context).cancel("E", "S", evening.exceptionNo());
            assertThat(bookWith(context, "P1", start, "BACK").status()).isEqualTo("CONFIRMED");
        });
    }

    /** AC5：同一个请求键只记一条；内容不同的算冲突。 */
    @Test
    void sameKeyCreatesOnce() {
        business().run(context -> {
            var request = new CreateScheduleExceptionReq("P1", day, day, "10:00", "12:00", "請假");
            var first = service(context).create("E", "S", "A", request, "SAME");
            assertThat(service(context).create("E", "S", "A", request, "SAME")).isEqualTo(first);
            assertThat(count("SELECT COUNT(*) FROM rsv_schedule_rule WHERE rule_type='LEAVE'")).isOne();
            fails(ErrorCode.CONFLICT, () -> service(context).create("E", "S", "A",
                    new CreateScheduleExceptionReq("P1", day, day, "10:00", "13:00", "請假"), "SAME"));
        });
    }

    /** 首日早于当地今天 400；人不在本店 404；在本店没有班表的不用请假；结束了的不再列出。 */
    @Test
    void leaveNeedsAScheduleAndAFutureDay() {
        business().run(context -> {
            var today = LocalDate.now(TAIPEI);
            fails(ErrorCode.BAD_REQUEST, () -> leave(context, "P1", today.minusDays(1), day, "00:00", "00:00"));
            fails(ErrorCode.NOT_FOUND, () -> leave(context, "GONE", day, day, "00:00", "00:00"));
            sql.update("UPDATE rsv_schedule_rule SET status='INACTIVE' WHERE rule_no='W2'");
            conflict(() -> leave(context, "P2", day, day, "00:00", "00:00"), ScheduleExceptionServiceImpl.NO_SCHEDULE);

            leave(context, "P1", day, day, "17:00", "19:00");
            clockAt = start.plusMinutes(59).toInstant();
            assertThat(service(context).list("E", "S")).hasSize(1);
            clockAt = start.plusHours(1).toInstant();
            assertThat(service(context).list("E", "S")).isEmpty();
        });
    }

    /** AC6：停用之前查得到他在本店今后所有的预约；做完的、别人的、过去的不算。 */
    @Test
    void futureBookingsOfOnePersonAreListed() {
        business().run(context -> {
            var near = bookWith(context, "P1", start, "NEAR").appointmentNo();
            var far = bookWith(context, "P1", start.plusDays(20), "FAR").appointmentNo();
            bookWith(context, "P2", start, "OTHER");
            var his = new AffectedAppointmentQuery("P1", null, null, null, null);
            assertThat(numbers(affected(context, his))).containsExactly(near, far);
            assertThat(affected(context, new AffectedAppointmentQuery("NOBODY", null, null, null, null))).isEmpty();
            clockAt = start.plusDays(1).toInstant();
            assertThat(numbers(affected(context, his))).containsExactly(far);
        });
    }

    /** AC7：停用后他的预约一直列着；未到店的改给别人、已到店的开单时换人都成功，列表随之清空。 */
    @Test
    void suspendedTechnicianLeavesHisBookingsListedUntilMoved() {
        business().run(context -> {
            var first = bookWith(context, "P1", start, "ONE").appointmentNo();
            var second = bookWith(context, "P1", start.plusHours(2), "TWO").appointmentNo();
            assertThat(affected(context, PENDING)).isEmpty();
            suspended = true;
            assertThat(affected(context, PENDING)).extracting(AffectedAppointmentVO::cause)
                    .containsExactly(AffectedAppointmentVO.STAFF_LEFT, AffectedAppointmentVO.STAFF_LEFT);

            moveTo(context, first, "P2", start);
            assertThat(numbers(affected(context, PENDING))).containsExactly(second);

            var arrival = context.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(second, appointmentRevision(second)), "ARRIVE");
            context.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A", second,
                    new OpenAppointmentWorkOrderReq(arrival.revision(),
                            List.of(new AppointmentAssignmentReq(0, "REQ", null, "P2"))), "OPEN");
            assertThat(affected(context, PENDING)).isEmpty();
            assertThat(count("SELECT COUNT(DISTINCT resource_no) FROM rsv_booking_unit WHERE released_at IS NULL"))
                    .isOne();
        });
    }

    /** AC7：任职到期的也算，只列到期之后的；几个原因取靠后的那个。 */
    @Test
    void endedEmploymentIsListedFromItsLastDay() {
        business().run(context -> {
            bookWith(context, "P1", start, "BEFORE");
            var after = bookWith(context, "P1", start.plusDays(2), "AFTER").appointmentNo();
            leaving.put("P1", start.plusDays(1).toInstant());
            assertThat(numbers(affected(context, PENDING))).containsExactly(after);
            leave(context, null, day, day.plusDays(2), "00:00", "00:00");
            assertThat(affected(context, PENDING)).extracting(AffectedAppointmentVO::cause)
                    .containsExactly(AffectedAppointmentVO.STORE_CLOSED, AffectedAppointmentVO.STAFF_LEFT);
        });
    }

    /** AC7：改期、取消、做完之后自己消失；开了单还没做的仍在，并带着服务单号。 */
    @Test
    void handledBookingsDisappear() {
        withTechnician().run(context -> {
            var moved = bookWith(context, "P1", start.plusHours(2), "MOVED").appointmentNo();
            var cancelled = bookWith(context, "P1", start.plusHours(3), "CANCELLED").appointmentNo();
            var served = book(context, 1, CreateMyAppointmentReq.AT_STORE, "SERVED").appointmentNo();
            leave(context, "P1", day, day, "00:00", "00:00");
            assertThat(numbers(affected(context, PENDING))).containsExactly(served, moved, cancelled);

            moveTo(context, moved, "P1", start.plusDays(1));
            context.getBean(AppointmentService.class).cancelAppointment("E", "S", "A", cancelled,
                    new CancelAppointmentReq(appointmentRevision(cancelled), "技師請假"), "CANCEL");
            WorkOrderVO opened = arrive(context, served);
            assertThat(affected(context, PENDING)).singleElement().satisfies(value ->
                    assertThat(value.workOrderNo()).isEqualTo(opened.workOrderNo()));

            String task = sql.queryForObject("SELECT task_no FROM bty_service_task", String.class);
            paid(context, resubmit(context, opened.workOrderNo(), "SALE", List.of(task)).storeOrder().storeOrderNo(),
                    1000);
            startAt(context, opened.workOrderNo(), task, 1);
            finishAt(context, opened.workOrderNo(), task, 5);
            assertThat(affected(context, PENDING)).isEmpty();
        });
    }

    /** TDD-美业全店排程与超时 AC6：服务中的工单，还没开工的后一项遇到请假要列出来；已开工的那一项不列。 */
    @Test
    void laterItemOfARunningVisitIsListed() {
        withTechnician().run(context -> {
            var booked = book(context, 2, CreateMyAppointmentReq.ONLINE, "TWO");
            paid(context, booked.payment().storeOrderNo(), 2000);
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            assertThat(appointmentStatus(booked.appointmentNo())).isEqualTo("IN_SERVICE");
            leave(context, "P1", day, day, "00:00", "00:00");
            assertThat(affected(context, PENDING)).singleElement().satisfies(value -> {
                assertThat(value.appointmentNo()).isEqualTo(booked.appointmentNo());
                assertThat(value.workOrderNo()).isEqualTo(opened.workOrderNo());
                assertThat(value.cause()).isEqualTo(AffectedAppointmentVO.STAFF_LEAVE);
            });
            finishAt(context, opened.workOrderNo(), taskAt(1), 18);
            startAt(context, opened.workOrderNo(), taskAt(2), 25);
            assertThat(affected(context, PENDING)).isEmpty();
        });
    }

    /** 同上 AC5：拖过了下一位的开始就列；前一位做完、提前结束、下一位改约就不列；带条件的查法不看超时。 */
    @Test
    void nextCustomerIsListedWhileThePreviousOverruns() {
        withTechnician().run(context -> {
            var served = book(context, 1, CreateMyAppointmentReq.ONLINE, "SERVED");
            paid(context, served.payment().storeOrderNo(), 1000);
            var next = bookWith(context, "P1", start.plusMinutes(30), "NEXT").appointmentNo();
            var later = bookWith(context, "P1", start.plusMinutes(60), "LATER").appointmentNo();
            bookWith(context, "P2", start.plusMinutes(30), "ELSEWHERE");
            var opened = arrive(context, served.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            clockAt = start.toInstant().plusSeconds(24 * 60);
            assertThat(affected(context, PENDING)).as("超过预计结束、还没碰到下一位").isEmpty();

            clockAt = start.toInstant().plusSeconds(26 * 60);
            assertThat(affected(context, PENDING)).singleElement().satisfies(value -> {
                assertThat(value.appointmentNo()).isEqualTo(next);
                assertThat(value.personnelNo()).isEqualTo("P1");
                assertThat(value.cause()).isEqualTo(AffectedAppointmentVO.OVERRUN);
            });
            assertThat(numbers(affected(context, new AffectedAppointmentQuery("P1", null, null, null, null))))
                    .containsExactly(next, later);
            assertThat(affected(context, period("P1", "10:00", "11:00"))).isEmpty();

            var off = leave(context, "P1", day, day, "00:00", "00:00");
            assertThat(affected(context, PENDING)).extracting(AffectedAppointmentVO::cause)
                    .containsOnly(AffectedAppointmentVO.STAFF_LEAVE);
            service(context).cancel("E", "S", off.exceptionNo());

            moveTo(context, next, "P2", start.plusHours(3));
            assertThat(affected(context, PENDING)).isEmpty();
            clockAt = start.toInstant().plusSeconds(56 * 60);
            assertThat(numbers(affected(context, PENDING))).containsExactly(later);
            finishAt(context, opened.workOrderNo(), taskAt(1), 57);
            assertThat(affected(context, PENDING)).isEmpty();
        });
    }

    /** 同上 AC5、AC10：前一位拖过了下一位的整段，提前结束后下一位照样开得了工，预计结束从此刻按时长算。 */
    @Test
    void nextCustomerStartsLateAfterAWholeSlotOverrun() {
        withTechnician().run(context -> {
            var served = book(context, 1, CreateMyAppointmentReq.ONLINE, "SERVED");
            paid(context, served.payment().storeOrderNo(), 1000);
            var next = book(context, 1, CreateMyAppointmentReq.ONLINE, "NEXT", start.plusMinutes(30));
            paid(context, next.payment().storeOrderNo(), 1000);
            var first = arrive(context, served.appointmentNo());
            String running = first.taskNos().getFirst();
            startAt(context, first.workOrderNo(), running, 1);
            clockAt = start.toInstant().plusSeconds(28 * 60);
            var second = arrive(context, next.appointmentNo());
            String waiting = second.taskNos().getFirst();
            conflict(() -> startAt(context, second.workOrderNo(), waiting, 70), "CAPACITY_UNAVAILABLE");
            assertThat(numbers(affected(context, PENDING))).containsExactly(next.appointmentNo());

            context.getBean(ServiceTaskWorkflowService.class).stopTask("E", "S", "A", first.workOrderNo(), running,
                    new StopServiceTaskReq(taskRevision(running).expectedTaskRevision(), new java.math.BigDecimal("0.5"), "顧客離開"), "STOP");
            assertThat(affected(context, PENDING)).isEmpty();
            startAt(context, second.workOrderNo(), waiting, 71);
            assertThat(sql.queryForObject("SELECT expected_end_at FROM rsv_booking_segment WHERE actual_end_at IS NULL",
                    java.time.LocalDateTime.class)).isEqualTo(start.plusMinutes(71 + 24).toLocalDateTime());
        });
    }

    /** AC8：只管本店：T 店的停约、请假挡不到 S 店，S 店也撤不了、看不到。 */
    @Test
    void anotherStoreIsUntouched() {
        business().run(context -> {
            var closed = service(context).create("E", "T", "A",
                    new CreateScheduleExceptionReq(null, day, day, "00:00", "00:00", "盤點"), "T-CLOSED");
            sql.update("INSERT INTO rsv_schedule_rule (tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,"
                    + "timezone,start_minute,end_minute,end_day_offset,valid_from,valid_to,available,status) VALUES "
                    + "('MAIN','E','T-LEAVE','LEAVE','R1','T','Asia/Taipei',0,0,1,?,?,0,'ACTIVE')", day, day);
            assertThat(bookWith(context, "P1", start, "BOOK").status()).isEqualTo("CONFIRMED");
            assertThat(affected(context, PENDING)).isEmpty();
            assertThat(service(context).list("E", "S")).isEmpty();
            fails(ErrorCode.NOT_FOUND, () -> service(context).cancel("E", "S", closed.exceptionNo()));
            assertThat(service(context).list("E", "T")).hasSize(2);
        });
    }

    /** AC8：没有查看预约权限的看不到受影响列表。 */
    @Test
    void affectedListNeedsBookingAccess() {
        business().run(context -> {
            allowed = false;
            fails(ErrorCode.FORBIDDEN, () -> affected(context, PENDING));
        });
    }

    /** AC9：那天请了假，改每周班表时已约的单照样受保护。 */
    @Test
    void weeklyScheduleStillProtectsBookingsOnLeaveDays() {
        business().run(context -> {
            book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK");
            leave(context, "P1", day, day, "00:00", "00:00");
            leave(context, null, day, day, "00:00", "00:00");
            var schedules = context.getBean(StoreResourceService.class);
            long revision = schedules.schedule("E", "S", "P1", null).revision();
            conflict(() -> schedules.updateSchedule("E", "S", new UpdateWeeklyScheduleReq("P1", null, revision,
                    List.of(new UpdateWeeklyScheduleReq.Rule(List.of(1, 2, 3, 4, 5, 6, 7), "09:00", "12:00")))),
                    StoreResourceServiceImpl.BOOKINGS_AFFECTED);
        });
    }

    // ------------------------------------------------------------------ 共用

    private static ScheduleExceptionService service(ApplicationContext context) {
        return context.getBean(ScheduleExceptionService.class);
    }

    private ScheduleExceptionVO leave(ApplicationContext context, String personnelNo, LocalDate from, LocalDate to,
            String startTime, String endTime) {
        return service(context).create("E", "S", "A",
                new CreateScheduleExceptionReq(personnelNo, from, to, startTime, endTime, "原因"),
                personnelNo + from + to + startTime + endTime);
    }

    private AffectedAppointmentQuery period(String personnelNo, String startTime, String endTime) {
        return new AffectedAppointmentQuery(personnelNo, day, day, startTime, endTime);
    }

    private List<AffectedAppointmentVO> affected(ApplicationContext context, AffectedAppointmentQuery query) {
        login(LoginUser.merchant("A", "operator"));
        return service(context).affected("E", "S", "A", query);
    }

    private static List<String> numbers(List<AffectedAppointmentVO> values) {
        return values.stream().map(AffectedAppointmentVO::appointmentNo).toList();
    }

    private int candidates(ApplicationContext context) {
        return context.getBean(AppointmentAvailabilityService.class).queryPublicAvailability(
                new PublicAvailabilityQuery("S", List.of(new AppointmentItemReq("SKU", 1)), start.plusHours(1),
                        start.plusHours(2))).candidates().size();
    }

    /** 店里改约：换技师或换时间。 */
    private void moveTo(ApplicationContext context, String appointmentNo, String personnelNo, OffsetDateTime at) {
        login(LoginUser.merchant("A", "operator"));
        var appointments = context.getBean(AppointmentService.class);
        long revision = appointmentRevision(appointmentNo);
        var preview = appointments.previewAppointmentChange("E", "S", "A", appointmentNo,
                new PreviewAppointmentChangeReq(revision, List.of(new AppointmentItemReq("SKU", 1)), at,
                        List.of(new AppointmentAssignmentReq(0, "REQ", null, personnelNo))));
        appointments.changeAppointment("E", "S", "A", appointmentNo,
                new ChangeAppointmentReq(preview.previewNo(), revision, "技師請假", null), "MOVE-" + appointmentNo);
    }

    private static void unavailable(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(BizException.class);
    }

    private static void fails(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }
}
