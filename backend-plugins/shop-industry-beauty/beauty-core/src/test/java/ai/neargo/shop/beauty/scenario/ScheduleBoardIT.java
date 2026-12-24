package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO.Occupancy;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO.Off;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO.Span;
import ai.neargo.shop.beauty.service.ScheduleBoardService;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 全店排程（TDD-美业全店排程与超时 AC1–AC4；真实 MySQL 与占用引擎）。门店在台北；预约开始是台北 18:00，服务 17 分钟，
 * 连前后准备共占 21 分钟、五分钟格算 30 分钟（17:55–18:25）。技师 P1、P2 整天有班。
 */
class ScheduleBoardIT extends StoreSaleFixture {
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private final LocalDate day = start.atZoneSameInstant(TAIPEI).toLocalDate();
    private final Instant midnight = day.atStartOfDay(TAIPEI).toInstant();
    private final Instant nextMidnight = day.plusDays(1).atStartOfDay(TAIPEI).toInstant();

    private ScheduleBoardVO board(ApplicationContext context, LocalDate date) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(ScheduleBoardService.class).board("E", "S", "A", date);
    }

    private static ScheduleBoardVO.Resource of(ScheduleBoardVO board, String resource) {
        return board.resources().stream().filter(row -> row.resourceNo().equals(resource)).findFirst().orElseThrow();
    }

    private Instant minute(int value) {
        return start.toInstant().plusSeconds(value * 60L);
    }

    private void off(ApplicationContext context, String personnelNo, LocalDate date, String from, String to) {
        login(LoginUser.merchant("A", "operator"));
        context.getBean(ScheduleExceptionService.class).create("E", "S", "A",
                new CreateScheduleExceptionReq(personnelNo, date, date, from, to, "私人原因"), "OFF" + personnelNo + from);
    }

    private static void fails(ErrorCode code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    /** AC1：班次、请假、停约、已约各在各的位置；空闲是扣掉它们之后剩下的；换一天只看那一天。 */
    @Test
    void dayShowsShiftsOffsBookingsAndIdleTime() {
        business().run(context -> {
            var booked = bookWith(context, "P1", start, "BOOK").appointmentNo();
            off(context, "P2", day, "10:00", "12:00");
            off(context, null, day, "20:00", "21:00");
            clockAt = midnight;

            var board = board(context, day);
            assertThat(board.date()).isEqualTo(day);
            assertThat(board.zoneId()).isEqualTo("Asia/Taipei");
            assertThat(board.resources()).extracting(ScheduleBoardVO.Resource::personnelNo).containsExactly("P1", "P2");
            var closed = new Off(ScheduleBoardVO.CLOSED, hour(20), hour(21));

            var first = of(board, "R1");
            assertThat(first.active()).isTrue();
            assertThat(first.shifts()).containsExactly(new Span(midnight, nextMidnight));
            assertThat(first.offs()).containsExactly(closed);
            assertThat(first.occupancies()).containsExactly(new Occupancy(booked, null, "SKU", ScheduleBoardVO.BOOKED,
                    minute(-5), minute(25), false));
            assertThat(first.idle()).containsExactly(new Span(midnight, minute(-5)), new Span(minute(25), hour(20)),
                    new Span(hour(21), nextMidnight));

            var second = of(board, "R2");
            assertThat(second.offs()).containsExactly(new Off(ScheduleBoardVO.LEAVE, hour(10), hour(12)), closed);
            assertThat(second.occupancies()).isEmpty();
            assertThat(second.idle()).containsExactly(new Span(midnight, hour(10)), new Span(hour(12), hour(20)),
                    new Span(hour(21), nextMidnight));

            var other = of(board(context, day.plusDays(1)), "R1");
            assertThat(other.occupancies()).isEmpty();
            assertThat(other.idle()).containsExactly(new Span(nextMidnight, nextMidnight.plusSeconds(86400)));
        });
    }

    private Instant hour(int value) {
        return midnight.plusSeconds(value * 3600L);
    }

    /** AC1：服务中、暂停都算正在做，占到预计结束；过了预计结束标超时、占到此刻；做完用实际起止。没传日期就是今天。 */
    @Test
    void runningOverrunAndFinishedServices() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 1000);
            var opened = arrive(context, booked.appointmentNo());
            String task = taskAt(1);
            startAt(context, opened.workOrderNo(), task, 1);
            var running = new Occupancy(booked.appointmentNo(), opened.workOrderNo(), "SKU", ScheduleBoardVO.IN_USE,
                    minute(1), minute(21), false);
            assertThat(of(board(context, null), "R1").occupancies()).containsExactly(running);
            assertThat(of(board(context, null), "R1").idle().getFirst().startAt()).isEqualTo(minute(25));

            clockAt = minute(6);
            context.getBean(ServiceTaskWorkflowService.class).pauseTask("E", "S", "A", opened.workOrderNo(), task,
                    taskRevision(task), "K-PAUSE");
            assertThat(of(board(context, null), "R1").occupancies()).containsExactly(running);

            startAt(context, opened.workOrderNo(), task, 32);
            assertThat(of(board(context, null), "R1").occupancies()).containsExactly(new Occupancy(
                    booked.appointmentNo(), opened.workOrderNo(), "SKU", ScheduleBoardVO.IN_USE, minute(1), minute(32),
                    true));
            assertThat(of(board(context, day.plusDays(1)), "R1").occupancies()).isEmpty();

            finishAt(context, opened.workOrderNo(), task, 40);
            clockAt = minute(41);
            assertThat(of(board(context, null), "R1").occupancies()).containsExactly(new Occupancy(
                    booked.appointmentNo(), opened.workOrderNo(), "SKU", ScheduleBoardVO.DONE, minute(1), minute(40),
                    false));
            assertThat(of(board(context, null), "R1").idle().getFirst().startAt()).isEqualTo(minute(45));

            clockAt = minute(60 * 24);
            assertThat(of(board(context, day), "R1").idle()).isEmpty();
        });
    }

    /** AC1：跨夜的班在两天各裁一段；当天既没班也没占用的不列。 */
    @Test
    void nightShiftIsCutAtLocalMidnight() {
        business().run(context -> {
            sql.update("UPDATE rsv_schedule_rule SET timezone='Asia/Taipei',start_minute=1320,end_minute=120,"
                    + "weekday_mask=? WHERE resource_no='R1'", 1 << (day.getDayOfWeek().getValue() - 1));
            sql.update("UPDATE rsv_schedule_rule SET status='INACTIVE' WHERE resource_no='R2'");
            clockAt = midnight.minusSeconds(3600);
            var board = board(context, day);
            assertThat(board.resources()).singleElement().satisfies(row -> {
                assertThat(row.shifts()).containsExactly(new Span(hour(22), nextMidnight));
                assertThat(row.idle()).containsExactly(new Span(hour(22), nextMidnight));
            });
            assertThat(of(board(context, day.plusDays(1)), "R1").shifts())
                    .containsExactly(new Span(nextMidnight, hour(26)));
            assertThat(board(context, day.plusDays(2)).resources()).isEmpty();
        });
    }

    /** AC2：每段空闲的两头都约得上，占着的约不上。 */
    @Test
    void idleTimeIsExactlyWhatCanBeBooked() {
        business().run(context -> {
            bookWith(context, "P1", start, "BOOK");
            off(context, "P1", day, "20:00", "21:00");
            clockAt = minute(-120);
            var idle = of(board(context, day), "R1").idle();
            assertThat(idle).hasSize(3);
            // 一项服务占五分钟格 30 分钟，从开始前 5 分钟算起
            assertThat(bookWith(context, "P1", at(idle.get(1).startAt().plusSeconds(300)), "HEAD").status())
                    .isEqualTo("CONFIRMED");
            assertThat(bookWith(context, "P1", at(idle.get(1).endAt().minusSeconds(1500)), "TAIL").status())
                    .isEqualTo("CONFIRMED");
            assertThatThrownBy(() -> bookWith(context, "P1", at(idle.get(0).endAt()), "BUSY"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> bookWith(context, "P1", at(idle.get(2).startAt()), "OFF"))
                    .isInstanceOf(BizException.class);
        });
    }

    private static java.time.OffsetDateTime at(Instant value) {
        return value.atOffset(java.time.ZoneOffset.UTC);
    }

    /** AC2：资源多到一次算不完时分批，一个不少；房间与技师都在，技师排前面。 */
    @Test
    void manyResourcesAreReadInBatches() {
        business().run(context -> {
            rooms();
            for (int n = 10; n < 45; n++) {
                String room = "X" + n;
                sql.update("INSERT INTO rsv_resource (tenant_no,entity_no,resource_no,store_no,resource_type,name,"
                        + "capacity,status) VALUES ('MAIN','E',?,'S','ROOM',?,1,'ACTIVE')", room, room);
                sql.update("INSERT INTO rsv_schedule_rule (tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,"
                        + "timezone,weekday_mask,start_minute,end_minute,end_day_offset,valid_from,status) VALUES "
                        + "('MAIN','E',?,'WEEKLY',?,'S','UTC',127,0,0,1,'2020-01-01','ACTIVE')", "W" + room, room);
            }
            clockAt = midnight;
            var board = board(context, day);
            assertThat(board.resources()).hasSize(39)
                    .allSatisfy(row -> assertThat(row.idle()).containsExactly(new Span(midnight, nextMidnight)));
            assertThat(board.resources().subList(0, 3)).extracting(ScheduleBoardVO.Resource::resourceType)
                    .containsExactly("STAFF", "STAFF", "ROOM");
            assertThat(of(board, "ROOM1").capacity()).isEqualTo(2);
        });
    }

    /** AC3：停用的技师当天还有预约就列着，没有班次与空闲；预约挪走就不列了。 */
    @Test
    void inactiveTechnicianStaysWhileHeHasBookings() {
        business().run(context -> {
            bookWith(context, "P1", start, "BOOK");
            sql.update("UPDATE rsv_resource SET status='SUSPENDED' WHERE resource_no='R1'");
            var row = of(board(context, day), "R1");
            assertThat(row.active()).isFalse();
            assertThat(row.shifts()).isEmpty();
            assertThat(row.idle()).isEmpty();
            assertThat(row.occupancies()).extracting(Occupancy::state).containsExactly(ScheduleBoardVO.BOOKED);
            assertThat(board(context, day.plusDays(1)).resources()).extracting(ScheduleBoardVO.Resource::resourceNo)
                    .containsExactly("R2");
        });
    }

    /** AC4：没有查看预约权限的看不到；请假原因不在返回里；别的店的占用不显示，但那段也不算空闲；日期太远 400。 */
    @Test
    void boardNeedsBookingAccessAndStaysInTheStore() {
        business().run(context -> {
            bookWith(context, "P1", start, "BOOK");
            off(context, "P1", day, "10:00", "12:00");
            clockAt = midnight;
            assertThat(json.writeValueAsString(board(context, day))).doesNotContain("私人原因");
            sql.update("UPDATE bty_appointment SET store_no='T'");
            sql.update("UPDATE rsv_booking SET store_no='T'");
            sql.update("UPDATE rsv_booking_unit SET store_no='T'");
            var row = of(board(context, day), "R1");
            assertThat(row.occupancies()).isEmpty();
            assertThat(row.idle()).extracting(Span::startAt, Span::endAt).contains(tuple(hour(12), minute(-5)),
                    tuple(minute(25), nextMidnight));
            fails(ErrorCode.BAD_REQUEST, () -> board(context, day.plusDays(40)));
            allowed = false;
            fails(ErrorCode.FORBIDDEN, () -> board(context, day));
        });
    }

    /** AC9：技师只看到自己那一行，与全店排程里的一样；不要看预约的权限；没关联技师、替别人看都不行；没有安排的人是空的。 */
    @Test
    void technicianSeesOnlyHisOwnDay() {
        withTechnician().run(context -> {
            bookWith(context, "P1", start, "BOOK1");
            bookWith(context, "P2", start, "BOOK2");
            clockAt = midnight;
            var all = board(context, day);
            var service = context.getBean(ScheduleBoardService.class);
            allowed = false;
            var mine = service.mine("E", "S", "A", day);
            assertThat(mine.resources()).containsExactly(of(all, "R1"));
            assertThat(mine.resources().getFirst().occupancies()).hasSize(1);
            linkedPersonnel = "P2";
            assertThat(service.mine("E", "S", "A", null).resources()).containsExactly(of(all, "R2"));
            linkedPersonnel = "P9";
            assertThat(service.mine("E", "S", "A", day).resources()).isEmpty();
            fails(ErrorCode.FORBIDDEN, () -> service.mine("E", "S", "B", day));
            fails(ErrorCode.BAD_REQUEST, () -> service.mine("E", "S", "A", day.plusDays(40)));
            linkedPersonnel = null;
            fails(ErrorCode.FORBIDDEN, () -> service.mine("E", "S", "A", day));
        });
    }
}
