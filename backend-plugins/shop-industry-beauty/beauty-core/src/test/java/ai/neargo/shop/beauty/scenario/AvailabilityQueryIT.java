package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AvailabilityQuery;
import ai.neargo.shop.beauty.dto.AvailabilityVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.service.AppointmentAvailabilityService;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * 店里按天查可约时段（TDD-美业代客预约可选时段；真实 MySQL 与占用引擎）。门店在台北；预约开始是台北 18:00，服务 17 分钟，
 * 连前后准备占 17:55–18:25。技师 P1、P2 整天有班。
 */
class AvailabilityQueryIT extends StoreSaleFixture {
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private static final AppointmentItemReq SKU = new AppointmentItemReq("SKU", 1);
    private final LocalDate day = start.atZoneSameInstant(TAIPEI).toLocalDate();

    private static OffsetDateTime midnight(LocalDate date) {
        return date.atStartOfDay(TAIPEI).toOffsetDateTime();
    }

    private AvailabilityVO query(ApplicationContext context, LocalDate date, String personnelNo, String appointmentNo,
            AppointmentItemReq... items) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(AppointmentAvailabilityService.class).queryAvailability("E", "S", "A",
                new AvailabilityQuery("S", List.of(items), midnight(date), midnight(date.plusDays(1)), personnelNo,
                        appointmentNo, 30));
    }

    private static List<LocalTime> times(AvailabilityVO found) {
        assertThat(found.complete()).isTrue();
        return found.candidates().stream().map(c -> c.startAt().atZoneSameInstant(TAIPEI).toLocalTime()).toList();
    }

    private static LocalTime[] at(String... values) {
        return List.of(values).stream().map(LocalTime::parse).toArray(LocalTime[]::new);
    }

    private void off(ApplicationContext context, String personnelNo, String from, String to) {
        login(LoginUser.merchant("A", "operator"));
        context.getBean(ScheduleExceptionService.class).create("E", "S", "A",
                new CreateScheduleExceptionReq(personnelNo, day, day, from, to, "原因"), "OFF" + personnelNo + from);
    }

    private static void fails(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    /** AC1、AC4：一次查完一整天；请假、停约、别人的占用（连前后准备）都扣掉，不指定技师时有人有空就能约。 */
    @Test
    void dayFollowsShiftsLeaveClosureAndBookings() {
        business().run(context -> {
            bookWith(context, "P1", start, "BOOK");
            off(context, "P2", "10:00", "12:00");
            off(context, null, "20:00", "21:00");

            assertThat(times(query(context, day, "P1", null, SKU)))
                    .contains(at("01:00", "10:30", "17:30", "18:30", "19:30", "21:30", "23:00"))
                    .doesNotContain(at("18:00", "20:00", "20:30", "21:00"));
            assertThat(times(query(context, day, "P2", null, SKU)))
                    .contains(at("09:30", "12:30", "18:00"))
                    .doesNotContain(at("10:00", "10:30", "11:00", "11:30", "12:00", "20:00"));
            assertThat(times(query(context, day, null, null, SKU))).contains(at("10:30", "18:00"))
                    .doesNotContain(at("20:00", "20:30"));
            // 两项接着做要更久：19:30 起的第二项会压到停约
            assertThat(times(query(context, day, "P1", null, SKU, SKU))).contains(at("17:00", "19:00"))
                    .doesNotContain(at("17:30", "19:30"));
        });
    }

    /** AC3：改约时自己原来占的不算，别人的照算。 */
    @Test
    void ownBookingIsNotInTheWay() {
        business().run(context -> {
            String own = bookWith(context, "P1", start, "OWN").appointmentNo();
            bookWith(context, "P1", start.plusHours(1), "OTHER");

            assertThat(times(query(context, day, "P1", null, SKU))).doesNotContain(at("18:00", "19:00"));
            assertThat(times(query(context, day, "P1", own, SKU))).contains(at("18:00")).doesNotContain(at("19:00"));
        });
    }

    /** 第三批 AC4、AC5：两项各指定一个人，时段与带同一份指派的试算能过的一样；改约时自己占的不算；不带时不限人。 */
    @Test
    void perItemAssignmentsListWhatThePreviewAccepts() {
        business().run(context -> {
            String own = bookWith(context, "P1", start, "OWN").appointmentNo();
            off(context, "P1", "09:00", "11:00");
            off(context, "P2", "14:00", "16:00");
            var assignments = List.of(new AppointmentAssignmentReq(0, "REQ", null, "P1"),
                    new AppointmentAssignmentReq(1, "REQ", null, "P2"));
            var appointments = context.getBean(AppointmentService.class);
            long revision = appointmentRevision(own);
            login(LoginUser.merchant("A", "operator"));
            var listed = context.getBean(AppointmentAvailabilityService.class).queryAvailability("E", "S", "A",
                    new AvailabilityQuery("S", List.of(SKU, SKU), midnight(day), midnight(day.plusDays(1)), null, own,
                            30, assignments));
            assertThat(listed.candidates()).allSatisfy(found -> assertThat(found.assignments())
                    .extracting(each -> each.personnelNo()).containsExactly("P1", "P2"));
            List<LocalTime> accepted = new ArrayList<>();
            for (var at = midnight(day); at.isBefore(midnight(day.plusDays(1))); at = at.plusMinutes(30)) {
                try {
                    appointments.previewAppointmentChange("E", "S", "A", own,
                            new PreviewAppointmentChangeReq(revision, List.of(SKU, SKU), at, assignments));
                    accepted.add(at.atZoneSameInstant(TAIPEI).toLocalTime());
                } catch (BizException refused) {
                    assertThat(refused.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                }
            }
            assertThat(times(listed)).isEqualTo(accepted).contains(at("18:00", "13:00"))
                    .doesNotContain(at("10:00", "14:00", "15:00"));
            assertThat(times(query(context, day, null, own, SKU, SKU))).contains(at("10:00", "14:00"));
        });
    }

    /** AC1、AC3：列出来的时段与改约试算能过的一样，不多也不少。 */
    @Test
    void listedTimesAreExactlyWhatCanBeRescheduledTo() {
        business().run(context -> {
            String own = bookWith(context, "P1", start, "OWN").appointmentNo();
            bookWith(context, "P1", start.plusHours(1), "OTHER");
            off(context, "P1", "09:00", "11:00");
            off(context, null, "20:00", "21:00");
            var listed = times(query(context, day, "P1", own, SKU));

            var appointments = context.getBean(AppointmentService.class);
            long revision = appointmentRevision(own);
            List<LocalTime> accepted = new ArrayList<>();
            for (var at = midnight(day); at.isBefore(midnight(day.plusDays(1))); at = at.plusMinutes(30)) {
                try {
                    appointments.previewAppointmentChange("E", "S", "A", own, new PreviewAppointmentChangeReq(revision,
                            List.of(SKU), at, List.of(new AppointmentAssignmentReq(0, "REQ", null, "P1"))));
                    accepted.add(at.atZoneSameInstant(TAIPEI).toLocalTime());
                } catch (BizException refused) {
                    assertThat(refused.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                }
            }
            assertThat(listed).isNotEmpty().isEqualTo(accepted);
        });
    }

    /** AC2：今天已过的、超出可预约天数（30 天）的不出现，也不报错。 */
    @Test
    void pastAndTooFarTimesAreLeftOut() {
        business().run(context -> {
            var today = LocalDate.now(TAIPEI);
            var before = Instant.now();
            assertThat(query(context, today, null, null, SKU).candidates())
                    .allSatisfy(c -> assertThat(c.startAt().toInstant()).isAfter(before));
            assertThat(times(query(context, today.plusDays(5), null, null, SKU))).contains(at("12:00", "18:00"));
            assertThat(query(context, today.plusDays(30), null, null, SKU).candidates())
                    .allSatisfy(c -> assertThat(c.startAt().toInstant())
                            .isBefore(Instant.now().plus(java.time.Duration.ofDays(30))));
            assertThat(times(query(context, today.plusDays(32), null, null, SKU))).isEmpty();
        });
    }

    /** AC3：只能让出本店还有效的那一笔。 */
    @Test
    void onlyAConfirmedAppointmentOfThisStore() {
        business().run(context -> {
            String own = bookWith(context, "P1", start, "OWN").appointmentNo();
            fails(ErrorCode.NOT_FOUND, () -> query(context, day, "P1", "NOPE", SKU));
            login(LoginUser.merchant("A", "operator"));
            context.getBean(AppointmentService.class).cancelAppointment("E", "S", "A", own,
                    new CancelAppointmentReq(appointmentRevision(own), "改天"), "CANCEL");
            fails(ErrorCode.CONFLICT, () -> query(context, day, "P1", own, SKU));
        });
    }

    /** 第三批 AC4：指派对不上项目、重复的，与试算一样拒绝。 */
    @Test
    void assignmentsMustFitTheItems() {
        business().run(context -> {
            login(LoginUser.merchant("A", "operator"));
            var service = context.getBean(AppointmentAvailabilityService.class);
            var one = new AppointmentAssignmentReq(0, "REQ", null, "P1");
            for (var wrong : List.of(List.of(one, one), List.of(new AppointmentAssignmentReq(1, "REQ", null, "P1")))) {
                fails(ErrorCode.BAD_REQUEST, () -> service.queryAvailability("E", "S", "A", new AvailabilityQuery("S",
                        List.of(SKU), start, start.plusHours(1), null, null, null, wrong)));
            }
        });
    }

    /** AC2：步长不给是五分钟；不是五的倍数、超过一小时的拒绝。 */
    @Test
    void stepIsAMultipleOfFive() {
        assertThat(step(null).stepMinutes()).isEqualTo(5);
        for (int wrong : new int[] {0, 7, 65}) fails(ErrorCode.BAD_REQUEST, () -> step(wrong));
    }

    private AvailabilityQuery step(Integer minutes) {
        return new AvailabilityQuery("S", List.of(SKU), start, start.plusHours(1), null, null, minutes);
    }
}
