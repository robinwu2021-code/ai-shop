package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.CancellationVO;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.ReceptionExceptionReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.dto.ResolveReceptionExceptionReq;
import ai.neargo.shop.beauty.dto.StaleAppointmentVO;
import ai.neargo.shop.beauty.dto.TradeExceptionVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.StaleAppointmentService;
import ai.neargo.shop.beauty.service.TradeExceptionService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.spi.notify.BusinessNotice;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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

    /** AC6、AC9：签到后没开单的，过了时段不能开单、不能记爽约，顾客也不能自己取消；商家能取消，之后消失。 */
    @Test
    void arrivedWithoutWorkOrderIsSettledByCancelling() {
        business().run(context -> {
            String number = arrivedOnly(context, "BOOK", start);
            neglected(number);
            long revision = appointmentRevision(number);
            var service = context.getBean(AppointmentService.class);

            refused(() -> service.openWorkOrderFromAppointment("E", "S", "A", number,
                    new OpenAppointmentWorkOrderReq(revision, List.of()), "OPEN"));
            refused(() -> service.recordNoShow("E", "S", "A", number, new RecordNoShowReq(revision, "走了", null),
                    "NO_SHOW"));
            login(LoginUser.consumer("USR1", "customer"));
            refused(() -> service.cancelMyAppointment("USR1", number, new CancelAppointmentReq(revision, "走了"),
                    "MINE"));
            assertThat(stale(context)).containsExactly(number + ":NOT_OPENED");

            login(LoginUser.merchant("A", "operator"));
            var reception = context.getBean(ReceptionService.class);
            String issue = reception.coordinateReceptionException("E", "S", "A", new ReceptionExceptionReq(number,
                    "UNAVAILABLE", "KEEP_WAITING", "等不到", revision), "ISSUE").requestNo();
            var cancelled = cancel(context, number, revision, "CANCEL");
            assertThat(cancelled.status()).isEqualTo(BtyAppointment.CANCELLED);
            assertThat(stale(context)).isEmpty();
            assertThat(cancel(context, number, revision, "CANCEL")).isEqualTo(cancelled);
            refused(() -> cancel(context, number, revision, "AGAIN"));
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision WHERE appointment_no=? AND action='CANCEL'",
                    number)).isOne();
            assertThat(audits).filteredOn(line -> line.contains("BEAUTY_APPOINTMENT_CANCEL")).hasSize(1);
            // 登记过的接待异常不跟着了结，与取消已确认的预约一样，由店里自己了结
            assertThat(reception.listReceptionExceptions("E", "S", "A", true, number)).hasSize(1);
            reception.resolveReceptionException("E", "S", "A", new ResolveReceptionExceptionReq(issue,
                    ResolveReceptionExceptionReq.CANCELLED, null));
            assertThat(reception.listReceptionExceptions("E", "S", "A", true, number)).isEmpty();
        });
    }

    /** AC9、AC10：当天签到后走了，取消就放出时段，同一位技师同一时间能再约；报表仍算来过，不算取消。 */
    @Test
    void cancelledAfterArrivalFreesTheSlotAndStillCountsAsVisited() {
        business().run(context -> {
            String number = arrivedOnly(context, "BOOK", start);
            assertThatThrownBy(() -> book(context, 1, CreateMyAppointmentReq.AT_STORE, "TAKEN", start))
                    .isInstanceOf(BizException.class);
            login(LoginUser.merchant("A", "operator"));
            assertThat(context.getBean(AppointmentService.class).getAppointment("E", "S", "A", number)
                    .availableActions()).containsExactly("CANCEL");
            cancel(context, number, appointmentRevision(number), "CANCEL");
            assertThat(context.getBean(AppointmentService.class).getAppointment("E", "S", "A", number)
                    .availableActions()).isEmpty();

            var counted = context.getBean(BeautyMappers.AppointmentMapper.class).reportStatusCounts("E", "S",
                    start.toLocalDateTime().minusDays(1), start.toLocalDateTime().plusDays(1));
            assertThat(counted).singleElement().satisfies(row -> assertThat(row.values())
                    .extracting(String::valueOf).containsExactlyInAnyOrder(BtyAppointment.ARRIVED, "1"));
            assertThat(sql.queryForObject("SELECT checked_in_at FROM bty_appointment WHERE appointment_no=?",
                    LocalDateTime.class, number)).isNotNull();

            assertThat(book(context, 1, CreateMyAppointmentReq.AT_STORE, "NEXT", start).status())
                    .isEqualTo(BtyAppointment.CONFIRMED);
        });
    }

    /** 6.15：签到后取消，顾客和原来派到的技师各收一条，重复提交不再发。 */
    @Test
    void cancellingAfterArrivalNotifiesTheCustomerOnce() {
        var sent = new CopyOnWriteArrayList<BusinessNotice>();
        noticed(sent).run(context -> {
            String booked = arrivedOnly(context, "BOOK", start);
            long revision = appointmentRevision(booked);
            sent.clear();
            cancel(context, booked, revision, "CANCEL");
            cancel(context, booked, revision, "CANCEL");
            refused(() -> cancel(context, booked, revision, "AGAIN"));
            assertThat(sent).hasSize(2).allSatisfy(notice -> assertThat(notice.bizNo()).isEqualTo(booked));
            assertThat(sent.get(0)).satisfies(notice -> {
                assertThat(notice.scene()).isEqualTo(BusinessNotice.SERVICE_APPOINTMENT);
                assertThat(notice.title()).isEqualTo("預約已取消");
                assertThat(notice.customerUserNo()).isEqualTo("USR1");
            });
            assertThat(sent.get(1)).satisfies(notice -> {
                assertThat(notice.scene()).isEqualTo(BusinessNotice.SERVICE_TASK);
                assertThat(notice.title()).isEqualTo("這個預約不用你做了");
                assertThat(notice.personnelNos()).containsExactly("P1");
            });
        });
    }

    /** 6.15：现场开单的人就在店里，不发预约通知，只在开好单时告诉技师；单没开成就取消，谁都不通知。 */
    @Test
    void walkInsGetNoAppointmentNotices() {
        var sent = new CopyOnWriteArrayList<BusinessNotice>();
        noticed(sent).run(context -> {
            login(LoginUser.merchant("A", "operator"));
            walkIn(context, start, "OPENED");
            assertThat(sent).singleElement().satisfies(notice -> {
                assertThat(notice.title()).isEqualTo("顧客已到店，可以開始服務");
                assertThat(notice.personnelNos()).containsExactly("P1");
            });

            sent.clear();
            String number = walkInWithoutWorkOrder(context);
            cancel(context, number, appointmentRevision(number), "CANCEL");
            assertThat(appointmentStatus(number)).isEqualTo(BtyAppointment.CANCELLED);
            assertThat(sent).isEmpty();
        });
    }

    private ApplicationContextRunner noticed(List<BusinessNotice> sent) {
        return business().withBean(EventPublisher.class, () -> new EventPublisher() {
            @Override
            public void publish(DomainEvent event) {
                throw new AssertionError("通知要带稳定的通知号");
            }

            @Override
            public void publish(String eventNo, DomainEvent event) {
                sent.add((BusinessNotice) event);
            }
        });
    }

    private void walkIn(ApplicationContext context, OffsetDateTime at, String key) {
        context.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", new ReceiveWalkInReq("S",
                customerReference, null, List.of(new AppointmentItemReq("SKU", 1)), List.of(), at), key);
    }

    /** 现场开单停在「已到店、服务单号还没写上」：认得出顾客，只是单没开成。 */
    private String walkInWithoutWorkOrder(ApplicationContext context) {
        sql.execute("CREATE TRIGGER fail_open BEFORE UPDATE ON bty_appointment FOR EACH ROW "
                + "BEGIN IF NEW.work_order_no IS NOT NULL THEN SIGNAL SQLSTATE '45000' "
                + "SET MESSAGE_TEXT='controlled open rollback'; END IF; END");
        try {
            assertThatThrownBy(() -> walkIn(context, start.plusHours(2), "BROKEN"))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            sql.execute("DROP TRIGGER fail_open");
        }
        var row = sql.queryForMap("SELECT appointment_no, status, customer_ref, work_order_no FROM bty_appointment "
                + "ORDER BY id DESC LIMIT 1");
        assertThat(row).containsEntry("status", BtyAppointment.ARRIVED).containsEntry("customer_ref", "USR1")
                .containsEntry("work_order_no", null);
        return (String) row.get("appointment_no");
    }

    /** AC9：开了单的照旧拒绝，说得出原因，顾客还没付的那张单也不动；没付的预约取消时一起取消，付过的留着、进待办。 */
    @Test
    void openedIsRefusedAndMoneyFollowsTheUsualCancellation() {
        business().run(context -> {
            var opened = book(context, 1, CreateMyAppointmentReq.ONLINE, "OPENED", start);
            arrive(context, opened.appointmentNo());
            login(LoginUser.merchant("A", "operator"));
            conflict(() -> cancel(context, opened.appointmentNo(), appointmentRevision(opened.appointmentNo()), "C1"),
                    BeautyReasons.WORK_ORDER_OPENED);
            assertThat(cancels).isEmpty();
            assertThat(appointmentStatus(opened.appointmentNo())).isEqualTo(BtyAppointment.ARRIVED);

            var unpaid = book(context, 1, CreateMyAppointmentReq.ONLINE, "UNPAID", start.plusHours(2));
            checkIn(context, unpaid.appointmentNo());
            cancel(context, unpaid.appointmentNo(), appointmentRevision(unpaid.appointmentNo()), "C2");
            assertThat(cancels).hasSize(1);

            var prepaid = book(context, 1, CreateMyAppointmentReq.ONLINE, "PREPAID", start.plusHours(4));
            paid(context, prepaid.payment().storeOrderNo(), 1000);
            checkIn(context, prepaid.appointmentNo());
            cancel(context, prepaid.appointmentNo(), appointmentRevision(prepaid.appointmentNo()), "C3");
            assertThat(cancels).hasSize(1);
            assertThat(context.getBean(TradeExceptionService.class).list("E", "S", "A")).singleElement()
                    .satisfies(item -> {
                        assertThat(item.kind()).isEqualTo(TradeExceptionVO.PAID_UNUSED);
                        assertThat(item.appointmentNo()).isEqualTo(prepaid.appointmentNo());
                    });
        });
    }

    /** AC11：取消和开单同时到，只成一个；取消成了就没有服务单，开单成了预约仍是已到店。 */
    @Test
    void cancellingAndOpeningTogetherOnlyOneWins() {
        business().run(context -> {
            String number = arrivedOnly(context, "BOOK", start);
            long revision = appointmentRevision(number);
            var ready = new CountDownLatch(2);
            var go = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2);
                    var connection = database.industryHandle().getConnection()) {
                connection.setAutoCommit(false);
                try (var lock = connection.prepareStatement(
                        "SELECT id FROM bty_appointment WHERE appointment_no=? FOR UPDATE")) {
                    lock.setString(1, number);
                    lock.executeQuery().close();
                }
                var cancelling = pool.submit(() -> wins(ready, go, () -> cancel(context, number, revision, "CANCEL")));
                var opening = pool.submit(() -> wins(ready, go, () -> context.getBean(AppointmentService.class)
                        .openWorkOrderFromAppointment("E", "S", "A", number,
                                new OpenAppointmentWorkOrderReq(revision, List.of()), "OPEN")));
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                go.countDown();
                // 两边都读过「已到店、没开单」，停在预约的锁上，再一起放开
                Thread.sleep(1500);
                assertThat(cancelling.isDone() || opening.isDone()).isFalse();
                connection.commit();
                boolean cancelled = cancelling.get(20, TimeUnit.SECONDS);
                assertThat(cancelled ^ opening.get(20, TimeUnit.SECONDS)).isTrue();
                assertThat(appointmentStatus(number)).isEqualTo(cancelled ? BtyAppointment.CANCELLED
                        : BtyAppointment.ARRIVED);
                assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isEqualTo(cancelled ? 0 : 1);
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
        });
    }

    private boolean wins(CountDownLatch ready, CountDownLatch go, Runnable call) throws InterruptedException {
        login(LoginUser.merchant("A", "operator"));
        ready.countDown();
        go.await();
        try {
            call.run();
            return true;
        } catch (BizException lost) {
            assertThat(lost.errorCode()).isEqualTo(ErrorCode.CONFLICT);
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void checkIn(ApplicationContext context, String number) {
        login(LoginUser.merchant("A", "operator"));
        context.getBean(ReceptionService.class).checkIn("E", "S", "A", request(number, appointmentRevision(number)),
                "ARRIVE-" + number);
    }

    /** 约好并签到，没开服务单。 */
    private String arrivedOnly(ApplicationContext context, String key, OffsetDateTime at) {
        String number = book(context, 1, CreateMyAppointmentReq.AT_STORE, key, at).appointmentNo();
        checkIn(context, number);
        return number;
    }

    private CancellationVO cancel(ApplicationContext context, String number, long revision, String key) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(AppointmentService.class).cancelAppointment("E", "S", "A", number,
                new CancelAppointmentReq(revision, "走了"), key);
    }

    private static void refused(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
}
