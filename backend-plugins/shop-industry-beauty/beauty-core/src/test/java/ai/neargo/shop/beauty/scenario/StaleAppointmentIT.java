package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.dto.StaleAppointmentVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.StaleAppointmentService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

/** 隔天没收尾的预约（TDD-美业隔天没收尾的单；真实 MySQL）。门店在台北，UTC 16:00 是当地零点。 */
class StaleAppointmentIT extends StoreSaleFixture {
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private final LocalDate today = start.atZoneSameInstant(TAIPEI).toLocalDate();
    /** 门店当地今天零点，UTC。 */
    private final LocalDateTime midnight = today.atStartOfDay(TAIPEI).withZoneSameInstant(ZoneOffset.UTC)
            .toLocalDateTime();

    private PageData<StaleAppointmentVO> page(ApplicationContext context, int page, int size) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(StaleAppointmentService.class).list("E", "S", "A", page, size);
    }

    private List<String> stale(ApplicationContext context) {
        return page(context, 1, 100).records().stream()
                .map(row -> row.appointment().appointmentNo() + ":" + row.kind()).toList();
    }

    private void at(LocalDateTime utc) {
        clockAt = utc.toInstant(ZoneOffset.UTC);
    }

    private void row(String number, String store, String status, LocalDateTime startAt, LocalDateTime endAt) {
        seed("bty_appointment", "appointment_no", number, "store_no", store, "source", "PHONE", "status", status,
                "start_at", startAt, "end_at", endAt, "timezone", "Asia/Taipei", "hold_no", "H" + number,
                "policy_version_no", "PV");
    }

    /** AC1、AC5：一笔从没签到走到关单，隔天看停在哪一步就是哪一种；当天看都不算，关了单就消失。 */
    @Test
    void eachUnfinishedStepIsItsOwnKind() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 1000);
            String number = booked.appointmentNo();
            var tomorrow = midnight.plusDays(1).plusHours(9);

            at(midnight.plusDays(1).minusMinutes(1));
            assertThat(stale(context)).isEmpty();
            at(tomorrow);
            assertThat(stale(context)).containsExactly(number + ":" + StaleAppointmentVO.NOT_ARRIVED);

            clockAt = null;
            var arrival = context.getBean(ReceptionService.class).checkIn("E", "S", "A", request(number,
                    appointmentRevision(number)), "ARRIVE");
            at(tomorrow);
            assertThat(stale(context)).containsExactly(number + ":" + StaleAppointmentVO.NOT_OPENED);

            clockAt = null;
            String order = context.getBean(AppointmentService.class).openWorkOrderFromAppointment("E", "S", "A",
                    number, new OpenAppointmentWorkOrderReq(arrival.revision(), List.of()), "OPEN").workOrderNo();
            at(tomorrow);
            assertThat(page(context, 1, 20).records()).singleElement().satisfies(row -> {
                assertThat(row.kind()).isEqualTo(StaleAppointmentVO.NOT_FINISHED);
                assertThat(row.appointment().workOrderNo()).isEqualTo(order);
                assertThat(row.appointment().paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
            });

            // 昨天没开工的，今天补做、关单
            startAt(context, order, taskAt(1), 60 * 15);
            at(tomorrow);
            assertThat(stale(context)).containsExactly(number + ":" + StaleAppointmentVO.NOT_FINISHED);
            finishAt(context, order, taskAt(1), 60 * 15 + 20);
            assertThat(stale(context)).containsExactly(number + ":" + StaleAppointmentVO.NOT_CLOSED);
            context.getBean(ServiceTaskWorkflowService.class).closeWorkOrder("E", "S", "A", order,
                    new CloseWorkOrderReq(sql.queryForObject("SELECT version FROM bty_work_order", Long.class)),
                    "CLOSE");
            assertThat(stale(context)).isEmpty();
        });
    }

    /** AC2：按门店当地零点切天，不按 UTC；跨零点的预约，计划结束了才算。 */
    @Test
    void dayTurnsAtStoreMidnightAndCrossMidnightWaitsForItsEnd() {
        business().run(context -> {
            row("EVENING", "S", BtyAppointment.CONFIRMED, midnight.minusHours(2), midnight.minusHours(1));
            row("CROSS", "S", BtyAppointment.ARRIVED, midnight.minusMinutes(30), midnight.plusMinutes(30));
            row("EARLY", "S", BtyAppointment.CONFIRMED, midnight, midnight.plusMinutes(10));

            at(midnight.minusMinutes(1));
            assertThat(stale(context)).isEmpty();
            at(midnight);
            assertThat(stale(context)).containsExactly("EVENING:NOT_ARRIVED");
            at(midnight.plusMinutes(29));
            assertThat(stale(context)).containsExactly("EVENING:NOT_ARRIVED");
            at(midnight.plusMinutes(30));
            assertThat(stale(context)).containsExactly("CROSS:NOT_OPENED", "EVENING:NOT_ARRIVED");
            // UTC 零点是当地早上八点，还是同一天
            at(midnight.plusHours(8));
            assertThat(stale(context)).containsExactly("CROSS:NOT_OPENED", "EVENING:NOT_ARRIVED");
        });
    }

    /** AC1、AC3、AC4：已了结的、别店的不列；再早也列；新的在前，分页，查询次数不随行数变。 */
    @Test
    void onlyOpenOnesOfThisStoreNewestFirst() {
        business().run(context -> {
            var past = midnight.minusHours(5);
            row("LONG_AGO", "S", BtyAppointment.CONFIRMED, past.minusDays(400), past.minusDays(400).plusHours(1));
            row("A2", "S", BtyAppointment.CONFIRMED, past.minusDays(2), past.minusDays(2).plusHours(1));
            row("A1", "S", BtyAppointment.CONFIRMED, past, past.plusHours(1));
            for (String done : List.of(BtyAppointment.HELD, BtyAppointment.COMPLETED, BtyAppointment.CANCELLED,
                    BtyAppointment.NO_SHOW)) {
                row(done, "S", done, past, past.plusHours(1));
            }
            row("OTHER", "S2", BtyAppointment.CONFIRMED, past, past.plusHours(1));
            at(midnight.plusHours(9));

            assertThat(stale(context)).containsExactly("A1:NOT_ARRIVED", "A2:NOT_ARRIVED", "LONG_AGO:NOT_ARRIVED");
            var second = page(context, 2, 2);
            assertThat(second.total()).isEqualTo(3);
            assertThat(second.records()).extracting(row -> row.appointment().appointmentNo())
                    .containsExactly("LONG_AGO");
            assertThat(queries(context, () -> page(context, 1, 100)))
                    .isEqualTo(queries(context, () -> page(context, 1, 1)));

            allowed = false;
            assertThatThrownBy(() -> page(context, 1, 20)).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        });
    }

    /** 把整笔预约挪到两天前，像前天约的、一直没人管。 */
    private void neglected(String number) {
        sql.update("UPDATE bty_appointment SET start_at=?, end_at=? WHERE appointment_no=?",
                LocalDateTime.now(ZoneOffset.UTC).minusDays(2),
                LocalDateTime.now(ZoneOffset.UTC).minusDays(2).plusMinutes(30), number);
    }

    /** AC6：没签到的记爽约；没收款也没开工的撤单。都从列表消失。 */
    @Test
    void neglectedOnesCanBeSettledTheUsualWay() {
        business().run(context -> {
            var missed = book(context, 1, CreateMyAppointmentReq.AT_STORE, "MISSED", start);
            var opened = book(context, 1, CreateMyAppointmentReq.AT_STORE, "OPENED", start.plusHours(2));
            String order = arrive(context, opened.appointmentNo()).workOrderNo();
            neglected(missed.appointmentNo());
            neglected(opened.appointmentNo());
            assertThat(stale(context)).containsExactlyInAnyOrder(missed.appointmentNo() + ":NOT_ARRIVED",
                    opened.appointmentNo() + ":NOT_FINISHED");

            context.getBean(AppointmentService.class).recordNoShow("E", "S", "A", missed.appointmentNo(),
                    new RecordNoShowReq(appointmentRevision(missed.appointmentNo()), "沒來", null), "NO_SHOW");
            context.getBean(WorkOrderItemService.class).cancel("E", "S", "A", order, new CancelWorkOrderReq(
                    sql.queryForObject("SELECT version FROM bty_work_order", Long.class), List.of(), "沒做"), "VOID");
            assertThat(stale(context)).isEmpty();
        });
    }

    /** AC6：签到后没开单的，过了时段开单、取消、记爽约都不行（TDD §1 的提案定了要改这一条）。 */
    @Test
    void arrivedWithoutWorkOrderCannotBeSettledYet() {
        business().run(context -> {
            String number = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo();
            login(LoginUser.merchant("A", "operator"));
            context.getBean(ReceptionService.class).checkIn("E", "S", "A",
                    request(number, appointmentRevision(number)), "ARRIVE");
            neglected(number);
            long revision = appointmentRevision(number);
            var service = context.getBean(AppointmentService.class);

            refused(() -> service.openWorkOrderFromAppointment("E", "S", "A", number,
                    new OpenAppointmentWorkOrderReq(revision, List.of()), "OPEN"));
            refused(() -> service.cancelAppointment("E", "S", "A", number,
                    new CancelAppointmentReq(revision, "走了"), "CANCEL"));
            refused(() -> service.recordNoShow("E", "S", "A", number, new RecordNoShowReq(revision, "走了", null),
                    "NO_SHOW"));
            assertThat(stale(context)).containsExactly(number + ":NOT_OPENED");
        });
    }

    private static void refused(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
}
