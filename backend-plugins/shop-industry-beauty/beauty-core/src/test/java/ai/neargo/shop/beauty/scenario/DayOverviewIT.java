package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AppointmentPaymentVO;
import ai.neargo.shop.beauty.dto.AppointmentQuery;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.DayOverviewVO;
import ai.neargo.shop.beauty.dto.MyAppointmentQuery;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.DayOverviewService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;

/** 当日概览与预约列表的批量付款状态（TDD-美业当日概览与服务历史 AC1、AC2、AC4；真实 MySQL）。门店在台北，预约开始是台北 18:00。 */
class DayOverviewIT extends StoreSaleFixture {
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private final LocalDate day = start.atZoneSameInstant(TAIPEI).toLocalDate();
    private final LocalDateTime midnight = day.atStartOfDay(TAIPEI).withZoneSameInstant(ZoneOffset.UTC)
            .toLocalDateTime();

    private DayOverviewVO overview(ApplicationContext context, LocalDate date) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(DayOverviewService.class).get("E", "S", "A", date);
    }

    /** AC4：一位客人从约好到做完，各时刻落在哪个数里。 */
    @Test
    void countsFollowAVisitFromBookingToFinish() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 1000);
            bookWith(context, "P1", start.plusHours(1), "LATER");
            bookWith(context, "P1", start.plusDays(1), "TOMORROW");
            clockAt = start.toInstant();
            assertThat(overview(context, null)).isEqualTo(
                    new DayOverviewVO(day, "Asia/Taipei", 2, 2, 0, 0, 0, 0));

            var opened = arrive(context, booked.appointmentNo());
            assertThat(overview(context, null)).isEqualTo(
                    new DayOverviewVO(day, "Asia/Taipei", 2, 1, 1, 1, 0, 0));
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            assertThat(overview(context, null)).isEqualTo(
                    new DayOverviewVO(day, "Asia/Taipei", 2, 1, 1, 0, 1, 0));
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            assertThat(overview(context, null)).isEqualTo(
                    new DayOverviewVO(day, "Asia/Taipei", 2, 1, 1, 0, 0, 1));
            assertThat(overview(context, day.plusDays(1))).isEqualTo(
                    new DayOverviewVO(day.plusDays(1), "Asia/Taipei", 1, 1, 0, 0, 0, 0));
        });
    }

    /** AC4：预约按开始时间、来客按到店时间算当天；已取消、占着没确认的不算预约，爽约的算；别的门店不算。 */
    @Test
    void dayBoundariesAndStatusesCount() {
        business().run(context -> {
            clockAt = start.toInstant();
            row("FIRST", "S", "CONFIRMED", midnight, null);
            row("BEFORE", "S", "CONFIRMED", midnight.minusMinutes(1), null);
            row("AFTER", "S", "CONFIRMED", midnight.plusDays(1), null);
            row("HELD", "S", "HELD", midnight.plusHours(9), null);
            row("CANCELLED", "S", "CANCELLED", midnight.plusHours(9), null);
            row("NO_SHOW", "S", "NO_SHOW", midnight.plusHours(9), null);
            row("OTHER", "S2", "ARRIVED", midnight.plusHours(9), midnight.plusHours(9));
            // 昨晚 23:50 的预约，过了零点才到
            row("LATE", "S", "ARRIVED", midnight.minusMinutes(10), midnight.plusMinutes(5));
            // 昨晚到店，今天才做完：算昨天的客人
            row("OVERNIGHT", "S", "COMPLETED", midnight.minusMinutes(30), midnight.minusMinutes(30));
            // 到店后取消：来过，但不是预约，也不在做
            row("LEFT", "S", "CANCELLED", midnight.plusHours(10), midnight.plusHours(10));

            assertThat(overview(context, day)).isEqualTo(new DayOverviewVO(day, "Asia/Taipei", 2, 1, 2, 1, 0, 0));
        });
    }

    private void row(String number, String store, String status, LocalDateTime startAt, LocalDateTime checkedInAt) {
        seed("bty_appointment", "appointment_no", number, "store_no", store, "source", "PHONE", "status", status,
                "start_at", startAt, "end_at", startAt.plusHours(1), "timezone", "Asia/Taipei", "hold_no", "H" + number,
                "policy_version_no", "PV", "checked_in_at", checkedInAt);
    }

    /** 没有看预约的权限 403；超出前后 31 天 400。 */
    @Test
    void permissionAndRange() {
        business().run(context -> {
            assertThatThrownBy(() -> overview(context, LocalDate.ofInstant(Instant.now(), TAIPEI).plusDays(32)))
                    .isInstanceOfSatisfying(BizException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
            allowed = false;
            assertThatThrownBy(() -> overview(context, day)).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        });
    }

    /** AC1、AC2：一页一行与一页四行，行业库查询次数相同、零售只读一次；每行与详情里的付款状态相同，零售查不到时只给本地已知的。 */
    @Test
    void appointmentListsReadPaymentsInOneGo() {
        business().run(context -> {
            var booked = new ArrayList<MyAppointmentVO>();
            for (int i = 0; i < 3; i++) {
                booked.add(book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK" + i, start.plusHours(i)));
            }
            booked.add(book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK3", start.plusHours(3)));
            paid(context, booked.get(1).payment().storeOrderNo(), 1000);
            login(LoginUser.consumer("USR1", "customer"));
            var service = context.getBean(AppointmentService.class);
            service.listMyAppointments("USR1", new MyAppointmentQuery(null, null, null, 1, 1, null));

            retailLists.set(0);
            int one = queries(context, () -> assertThat(service.listMyAppointments("USR1",
                    new MyAppointmentQuery(null, null, null, 2, 1, null)).records()).hasSize(1));
            assertThat(retailLists).hasValue(1);
            var all = new ArrayList<MyAppointmentVO>();
            int four = queries(context, () -> all.addAll(service.listMyAppointments("USR1",
                    new MyAppointmentQuery(null, null, null, 1, 20, null)).records()));
            assertThat(retailLists).hasValue(2);
            assertThat(four).isEqualTo(one);
            assertThat(all).hasSize(4).allSatisfy(row -> assertThat(row.payment())
                    .isEqualTo(service.getMyAppointment("USR1", row.appointmentNo()).payment()));
            assertThat(all.getFirst().payment()).isNull();
            assertThat(all.get(2).payment()).isEqualTo(new AppointmentPaymentVO(
                    booked.get(1).payment().storeOrderNo(), TradeState.PAID, "TWD", 1000L, 1000L));

            onRetailRead = () -> { throw new IllegalStateException("retail down"); };
            assertThat(service.listMyAppointments("USR1", new MyAppointmentQuery(null, null, null, 1, 20, null)).records()
                    .get(2).payment()).isEqualTo(new AppointmentPaymentVO(
                            booked.get(1).payment().storeOrderNo(), TradeState.PAID, null, null, 1000L));

            login(LoginUser.merchant("A", "operator"));
            int merchantOne = queries(context, () -> service.listAppointments("E", "S", "A", page(1)));
            int merchantFour = queries(context, () -> service.listAppointments("E", "S", "A", page(20)));
            assertThat(merchantFour).isEqualTo(merchantOne);
            assertThat(service.listAppointments("E", "S", "A", page(20)).records()).hasSize(4).allSatisfy(
                    row -> assertThat(row).usingRecursiveComparison().ignoringFields("customer", "items", "workOrderNo",
                            "workOrderStatus", "paymentState").isEqualTo(
                            service.getAppointment("E", "S", "A", row.appointmentNo()).appointment()));
        });
    }

    private static AppointmentQuery page(int size) {
        return new AppointmentQuery(null, null, null, null, null, 1, size, null, null);
    }
}
