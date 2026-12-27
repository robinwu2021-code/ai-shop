package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentQuery;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentQuery;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.MyBookingVO;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PublicAvailabilityQuery;
import ai.neargo.shop.beauty.dto.PublicAvailabilityVO;
import ai.neargo.shop.beauty.dto.PublicStaffVO;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.StaffBriefVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.AppointmentAvailabilityService;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.StaffDirectoryService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** 顾客自己约、查、改，与现场开单带会员号（TDD-美业顾客预约后端补齐；真实 MySQL 与占用引擎）。 */
class CustomerBookingIT extends StoreSaleFixture {
    private static final AppointmentItemReq SKU = new AppointmentItemReq("SKU", 1);

    private final GoodsCatalogQueryPort goods = mock(GoodsCatalogQueryPort.class);
    private final StoreDirectoryPort stores = mock(StoreDirectoryPort.class);

    @Override
    ApplicationContextRunner business() {
        when(goods.getGoodsBatch(any(), any(), any())).thenAnswer(call -> {
            outside();
            return List.of(new GoodsCatalogQueryPort.GoodsSummary("G", "E", "S", "剪髮", null, true, "APPROVED", 1));
        });
        when(stores.cards(any())).thenAnswer(call -> {
            outside();
            return Map.of("S", new StoreDirectoryPort.StoreCard("S", "信義店", "E", null, "ACTIVE", true, "", "信義路 1 號", null,
                    null, 0, 0, "02-2345-6789"));
        });
        return super.business().withBean(GoodsCatalogQueryPort.class, () -> goods)
                .withBean(StoreDirectoryPort.class, () -> stores);
    }

    private void customer(String user) {
        login(LoginUser.consumer(user, "customer"));
    }

    private static void fails(ErrorCode code, String reason, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(code);
            if (reason != null) assertThat(failure.args()).containsExactly(reason);
        });
    }

    private PublicAvailabilityQuery times(String personnelNo, String appointmentNo, AppointmentItemReq... items) {
        return new PublicAvailabilityQuery("S", List.of(items), start.minusHours(1), start.plusHours(2), personnelNo, 30,
                appointmentNo);
    }

    private static List<OffsetDateTime> starts(PublicAvailabilityVO found) {
        assertThat(found.complete()).isTrue();
        return found.candidates().stream().map(each -> each.startAt()).toList();
    }

    private static List<MyAppointmentVO> mine(ApplicationContext context, int page, int size) {
        return context.getBean(AppointmentService.class)
                .listMyAppointments("USR1", new MyAppointmentQuery(null, null, null, page, size, null)).records();
    }

    /** AC1：不登录也查得到；整单指定、按项指定都算，按项的优先；不公开的技师约不到。 */
    @Test
    void customersCanAskForATechnician() {
        business().run(context -> {
            bookWith(context, "P1", start, "BOOK");
            SecurityContextHolder.clearContext();
            var service = context.getBean(AppointmentAvailabilityService.class);
            assertThat(starts(service.queryPublicAvailability(times("P1", null, SKU))))
                    .contains(start.plusMinutes(30)).doesNotContain(start);
            var other = service.queryPublicAvailability(times("P2", null, SKU));
            assertThat(starts(other)).contains(start);
            assertThat(other.candidates()).allSatisfy(each -> assertThat(each.assignments()).singleElement()
                    .satisfies(who -> assertThat(who.personnelNo()).isEqualTo("P2")));
            var perItem = service.queryPublicAvailability(times("P2", null, new AppointmentItemReq("SKU", 1, "P1"), SKU));
            assertThat(starts(perItem)).doesNotContain(start);
            assertThat(perItem.candidates()).isNotEmpty().allSatisfy(each -> assertThat(each.assignments())
                    .extracting(who -> who.personnelNo()).containsExactly("P1", "P2"));

            hiddenStaff = java.util.Set.of("P2");
            assertThat(starts(service.queryPublicAvailability(times("P2", null, SKU)))).isEmpty();
        });
    }

    /** AC2：不登录看得到名单；不公开的、一项都不会的不列。 */
    @Test
    void publicStaffListOnlyHasPeopleACustomerCanPick() {
        business().run(context -> {
            SecurityContextHolder.clearContext();
            var service = context.getBean(StaffDirectoryService.class);
            assertThat(service.listPublic("S")).extracting(PublicStaffVO::personnelNo).containsExactly("P1", "P2");
            assertThat(service.listPublic("S").getFirst()).satisfies(who -> {
                assertThat(who.name()).isEqualTo("P1");
                assertThat(who.services()).extracting(StaffBriefVO.Skill::goodsNo).containsExactly("G");
            });
            hiddenStaff = java.util.Set.of("P1");
            assertThat(service.listPublic("S")).extracting(PublicStaffVO::personnelNo).containsExactly("P2");
            hiddenStaff = java.util.Set.of();
            sql.update("DELETE FROM rsv_personnel_skill WHERE personnel_no='P2'");
            assertThat(service.listPublic("S")).extracting(PublicStaffVO::personnelNo).containsExactly("P1");
            catalogStatus = "CLOSED";
            fails(ErrorCode.NOT_FOUND, null, () -> service.listPublic("S"));
        });
    }

    /** AC5：改约时自己占的不算，别人的照算；只能用于本人还能改的预约。 */
    @Test
    void ownTimeIsFreeWhenRescheduling() {
        business().run(context -> {
            String own = bookWith(context, "P1", start, "OWN").appointmentNo();
            bookWith(context, "P1", start.plusHours(1), "OTHER");
            var service = context.getBean(AppointmentAvailabilityService.class);
            assertThat(starts(service.queryPublicAvailability(times("P1", null, SKU))))
                    .doesNotContain(start, start.plusHours(1));
            assertThat(starts(service.queryMyAvailability("USR1", times("P1", own, SKU)))).contains(start)
                    .doesNotContain(start.plusHours(1));

            context.getBean(AppointmentService.class).cancelMyAppointment("USR1", own,
                    new CancelAppointmentReq(appointmentRevision(own), "改天"), "CANCEL");
            fails(ErrorCode.CONFLICT, null, () -> service.queryMyAvailability("USR1", times("P1", own, SKU)));
        });
    }

    /** AC6：别人的预约号、预览号与不存在的回得一模一样，什么都没变。 */
    @Test
    void someoneElsesNumbersLookLikeTheyDoNotExist() {
        business().run(context -> {
            customersMayPay();
            String theirs = bookWith(context, "P1", start, "OWN").appointmentNo();
            long revision = appointmentRevision(theirs);
            var service = context.getBean(AppointmentService.class);
            var availability = context.getBean(AppointmentAvailabilityService.class);
            String preview = service.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S", List.of(SKU),
                    start.plusHours(3), "P1")).previewNo();
            customer("USR2");
            for (String number : List.of(theirs, "BTA-NONE")) {
                fails(ErrorCode.NOT_FOUND, null, () -> service.getMyAppointment("USR2", number));
                fails(ErrorCode.NOT_FOUND, null, () -> availability.queryMyAvailability("USR2", times("P1", number, SKU)));
                fails(ErrorCode.NOT_FOUND, null, () -> service.previewMyAppointmentChange("USR2", number,
                        new PreviewMyAppointmentChangeReq(revision, start.plusHours(2), List.of(SKU), "P1")));
                fails(ErrorCode.NOT_FOUND, null, () -> service.cancelMyAppointment("USR2", number,
                        new CancelAppointmentReq(revision, "x"), "CANCEL"));
                fails(ErrorCode.NOT_FOUND, null, () -> service.payMyAppointment("USR2", number, "PAY"));
            }
            for (String number : List.of(preview, "BTPR-NONE")) {
                fails(ErrorCode.NOT_FOUND, null, () -> service.createMyAppointment("USR2",
                        new CreateMyAppointmentReq(number, List.of(), null), "CREATE"));
            }
            assertThat(service.listMyAppointments("USR2", new MyAppointmentQuery(null, null, null, 1, 20, null)).records())
                    .isEmpty();
            assertThat(appointmentRevision(theirs)).isEqualTo(revision);
            assertThat(appointmentStatus(theirs)).isEqualTo("CONFIRMED");
        });
    }

    /** AC3、AC4：清单每行的内容与详情一致，查询次数与行数无关。 */
    @Test
    void listTellsWhatWasBookedAndWhatCanBeDone() {
        business().run(context -> {
            customersMayPay();
            var unpaid = book(context, 2, CreateMyAppointmentReq.ONLINE, "UNPAID", start);
            var paid = book(context, 1, CreateMyAppointmentReq.ONLINE, "PAID", start.plusHours(1));
            paid(context, paid.payment().storeOrderNo(), 1000);
            var atStore = book(context, 1, CreateMyAppointmentReq.AT_STORE, "STORE", start.plusHours(2));
            var gone = book(context, 1, CreateMyAppointmentReq.AT_STORE, "GONE", start.plusHours(3));
            var service = context.getBean(AppointmentService.class);
            service.cancelMyAppointment("USR1", gone.appointmentNo(),
                    new CancelAppointmentReq(gone.revision(), "改天"), "CANCEL");
            mine(context, 1, 1);

            int one = queries(context, () -> assertThat(mine(context, 3, 1)).hasSize(1));
            var all = new ArrayList<MyAppointmentVO>();
            int four = queries(context, () -> all.addAll(mine(context, 1, 20)));
            assertThat(four).isEqualTo(one);
            assertThat(all).hasSize(4).allSatisfy(row -> {
                var detail = service.getMyAppointment("USR1", row.appointmentNo());
                assertThat(detail.booking()).isEqualTo(row.booking());
                assertThat(detail.availableActions()).isEqualTo(row.booking().availableActions());
            });

            // 不给排序是倒序，给了是正序
            var ascending = service.listMyAppointments("USR1", new MyAppointmentQuery(null, null, null, 1, 20,
                    AppointmentQuery.START_ASC)).records();
            assertThat(ascending).extracting(MyAppointmentVO::appointmentNo).containsExactlyElementsOf(
                    all.reversed().stream().map(MyAppointmentVO::appointmentNo).toList());

            assertThat(row(all, unpaid)).satisfies(found -> {
                assertThat(found.storeName()).isEqualTo("信義店");
                assertThat(found.address()).isEqualTo("信義路 1 號");
                assertThat(found.storePhone()).isEqualTo("02-2345-6789");
                assertThat(found.cancelUntil()).isBefore(start);
                assertThat(found.cancelBlockedReason()).isNull();
                assertThat(found.startAt()).isEqualTo(start);
                assertThat(found.endAt()).isAfter(start);
                assertThat(found.items()).hasSize(2).allSatisfy(item -> {
                    assertThat(item.serviceName()).isEqualTo("剪髮");
                    assertThat(item.staff()).containsExactly(new AppointmentSummaryVO.Staff("P1", "P1"));
                });
                assertThat(found.priceMinor()).isEqualTo(2000);
                assertThat(found.currency()).isEqualTo("TWD");
                assertThat(found.timezone()).isEqualTo("Asia/Taipei");
                assertThat(found.paymentState()).isEqualTo(AppointmentSummaryVO.UNPAID);
                assertThat(found.availableActions())
                        .containsExactly(MyBookingVO.CHANGE, MyBookingVO.CANCEL, MyBookingVO.PAY);
            });
            assertThat(row(all, paid)).satisfies(found -> {
                assertThat(found.paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
                assertThat(found.availableActions()).containsExactly(MyBookingVO.CHANGE);
                assertThat(found.cancelBlockedReason()).isEqualTo(BeautyReasons.APPOINTMENT_PAID_CONTACT_STORE);
            });
            assertThat(row(all, atStore).availableActions())
                    .containsExactly(MyBookingVO.CHANGE, MyBookingVO.CANCEL, MyBookingVO.PAY);
            assertThat(row(all, gone)).satisfies(found -> {
                assertThat(found.paymentState()).isNull();
                assertThat(found.availableActions()).isEmpty();
                assertThat(found.cancelUntil()).isNull();
                assertThat(found.cancelBlockedReason()).isNull();
            });
        });
    }

    private static MyBookingVO row(List<MyAppointmentVO> rows, MyAppointmentVO booked) {
        return rows.stream().filter(row -> row.appointmentNo().equals(booked.appointmentNo())).findFirst().orElseThrow()
                .booking();
    }

    /** 开了单，本人从预约详情拿得到服务单号、看得到账单；没开单、作废了没有（TDD-美业顾客自助付款与加项确认 AC14）。 */
    @Test
    void detailLeadsToTheWorkOrder() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            String kept = bookWith(context, "P1", start, "KEPT").appointmentNo();
            String dropped = bookWith(context, "P2", start, "DROPPED").appointmentNo();
            assertThat(workOrderNo(context, kept)).isNull();

            String order = arrive(context, kept).workOrderNo();
            assertThat(workOrderNo(context, kept)).isEqualTo(order);
            assertThat(context.getBean(CustomerCheckoutService.class).bill("USR1", order).workOrderNo())
                    .isEqualTo(order);
            // 商家才看得到的几项照旧不给
            assertThat(service.getMyAppointment("USR1", kept).appointment()).satisfies(seen -> {
                assertThat(seen.workOrderStatus()).isNull();
                assertThat(seen.customer()).isNull();
                assertThat(seen.customerState()).isNull();
            });
            assertThat(json.writeValueAsString(mine(context, 1, 20))).doesNotContain(order);
            customer("USR2");
            fails(ErrorCode.NOT_FOUND, null, () -> service.getMyAppointment("USR2", kept));

            var voided = arrive(context, dropped);
            context.getBean(WorkOrderItemService.class).cancel("E", "S", "A", voided.workOrderNo(),
                    new CancelWorkOrderReq(sql.queryForObject("SELECT version FROM bty_work_order WHERE work_order_no=?",
                            Long.class, voided.workOrderNo()), List.of(), "不做了"), "VOID");
            assertThat(sql.queryForObject("SELECT status FROM bty_work_order WHERE work_order_no=?", String.class,
                    voided.workOrderNo())).isEqualTo("VOIDED");
            assertThat(workOrderNo(context, dropped)).isNull();

            sql.update("UPDATE bty_work_order SET status='CLOSED' WHERE work_order_no=?", order);
            assertThat(workOrderNo(context, kept)).isEqualTo(order);
        });
    }

    private String workOrderNo(ApplicationContext context, String appointmentNo) {
        customer("USR1");
        return context.getBean(AppointmentService.class).getMyAppointment("USR1", appointmentNo).appointment()
                .workOrderNo();
    }

    /** AC3、AC7：过了免费取消的时间就不给「取消」，硬提交说得出原因；到店开了单只剩付款，付清后什么都没有。 */
    @Test
    void lateCancellationAndArrival() {
        business().run(context -> {
            customersMayPay();
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK", start);
            var service = context.getBean(AppointmentService.class);
            freeCancelBefore(10080);
            assertThat(mine(context, 1, 20).getFirst().booking()).satisfies(found -> {
                assertThat(found.availableActions()).containsExactly(MyBookingVO.CHANGE, MyBookingVO.PAY);
                assertThat(found.cancelUntil()).isEqualTo(start.minusMinutes(10080));
                assertThat(found.cancelBlockedReason()).isEqualTo(BeautyReasons.SELF_CANCEL_CLOSED);
            });
            fails(ErrorCode.CONFLICT, BeautyReasons.SELF_CANCEL_CLOSED, () -> service.cancelMyAppointment("USR1",
                    booked.appointmentNo(), new CancelAppointmentReq(booked.revision(), "x"), "CANCEL"));

            // 门店不让顾客自己取消：没有截止时间
            allowSelfCancel(false);
            assertThat(mine(context, 1, 20).getFirst().booking()).satisfies(found -> {
                assertThat(found.cancelUntil()).isNull();
                assertThat(found.cancelBlockedReason()).isEqualTo(BeautyReasons.SELF_CANCEL_CLOSED);
            });
            allowSelfCancel(true);

            // 开单要核对规则没变，改回来
            freeCancelBefore(60);
            arrive(context, booked.appointmentNo());
            customer("USR1");
            assertThat(mine(context, 1, 20).getFirst().booking()).satisfies(found -> {
                assertThat(found.priceMinor()).isEqualTo(1000);
                assertThat(found.availableActions()).containsExactly(MyBookingVO.PAY);
            });
            paid(context, booked.payment().storeOrderNo(), 1000);
            customer("USR1");
            assertThat(mine(context, 1, 20).getFirst().booking()).satisfies(found -> {
                assertThat(found.paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
                assertThat(found.availableActions()).isEmpty();
            });
        });
    }

    /** 向零售单张查询的次数；批量读单（取金额）不算。 */
    private int asked(Runnable body) {
        var calls = new AtomicInteger();
        onRetailRead = calls::incrementAndGet;
        int lists = retailLists.get();
        body.run();
        onRetailRead = () -> {};
        return calls.get() - (retailLists.get() - lists);
    }

    /** 付完回来、通知还没到：打开那笔就是已付，不再给「付款」；清单不问零售，付清后也不再问（TDD-美业顾客自助付款与加项确认 AC16）。 */
    @Test
    void openingABookingAsksRetailFirst() {
        business().run(context -> {
            customersMayPay();
            var service = context.getBean(AppointmentService.class);
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK", start);
            String order = booked.payment().storeOrderNo();
            retailMoves(order, View.PAID, 1000);

            assertThat(asked(() -> assertThat(mine(context, 1, 20).getFirst().booking().paymentState())
                    .isEqualTo(AppointmentSummaryVO.UNPAID))).isZero();
            assertThat(asked(() -> assertThat(service.getMyAppointment("USR1", booked.appointmentNo()))
                    .satisfies(seen -> {
                        assertThat(seen.payment().tradeState()).isEqualTo(TradeState.PAID);
                        assertThat(seen.payment().paidMinor()).isEqualTo(1000);
                        assertThat(seen.booking().paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
                        assertThat(seen.availableActions()).containsExactly(MyBookingVO.CHANGE);
                        assertThat(seen.appointment().revision())
                                .isEqualTo(appointmentRevision(booked.appointmentNo()));
                    }))).isOne();
            assertThat(tradeState(order)).isEqualTo(TradeState.PAID);
            assertThat(asked(() -> service.getMyAppointment("USR1", booked.appointmentNo()))).isZero();
        });
    }

    /** AC16：零售问不到，照本地进度回待付、照给「付款」，不报错。 */
    @Test
    void retailOutOfReachLeavesTheBookingUnpaid() {
        business().run(context -> {
            customersMayPay();
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK", start);
            retailMoves(booked.payment().storeOrderNo(), View.PAID, 1000);
            var tried = new AtomicInteger();
            onRetailRead = () -> {
                tried.incrementAndGet();
                throw new IllegalStateException("controlled retail outage");
            };
            assertThat(context.getBean(AppointmentService.class).getMyAppointment("USR1", booked.appointmentNo()))
                    .satisfies(seen -> {
                        assertThat(seen.payment().tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
                        assertThat(seen.booking().paymentState()).isEqualTo(AppointmentSummaryVO.UNPAID);
                        assertThat(seen.availableActions()).contains(MyBookingVO.PAY);
                    });
            // 查进度一次、取金额一次，两次都没问到
            assertThat(tried).hasValue(2);
        });
    }

    /** AC16：别人的预约回 10404、不问零售；没有线上付的、商家端看详情也不问。 */
    @Test
    void onlyTheOwnersUnpaidBookingAsksRetail() {
        business().run(context -> {
            customersMayPay();
            var service = context.getBean(AppointmentService.class);
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK", start);
            var atStore = bookWith(context, "P2", start, "STORE");
            retailMoves(booked.payment().storeOrderNo(), View.PAID, 1000);
            assertThat(asked(() -> service.getMyAppointment("USR1", atStore.appointmentNo()))).isZero();
            customer("USR2");
            assertThat(asked(() -> fails(ErrorCode.NOT_FOUND, null,
                    () -> service.getMyAppointment("USR2", booked.appointmentNo())))).isZero();
            login(LoginUser.merchant("A", "operator"));
            assertThat(asked(() -> service.getAppointment("E", "S", "A", booked.appointmentNo()))).isZero();
            assertThat(tradeState(booked.payment().storeOrderNo())).isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    /** AC16：零售那张已取消的，预约还在、能再付一张；已全额退款的，预约跟着取消，版本与动作都是新的。 */
    @Test
    void retailCancelledOrRefundedShowsOnTheBooking() {
        business().run(context -> {
            customersMayPay();
            var service = context.getBean(AppointmentService.class);
            var dropped = book(context, 1, CreateMyAppointmentReq.ONLINE, "DROPPED", start);
            retailMoves(dropped.payment().storeOrderNo(), View.CANCELLED, 0);
            assertThat(service.getMyAppointment("USR1", dropped.appointmentNo())).satisfies(seen -> {
                assertThat(seen.payment().tradeState()).isEqualTo(TradeState.CANCELLED);
                assertThat(seen.appointment().status()).isEqualTo("CONFIRMED");
                assertThat(seen.booking().paymentState()).isEqualTo(AppointmentSummaryVO.UNPAID);
                assertThat(seen.availableActions())
                        .containsExactly(MyBookingVO.CHANGE, MyBookingVO.CANCEL, MyBookingVO.PAY);
            });
            assertThat(service.payMyAppointment("USR1", dropped.appointmentNo(), "AGAIN").storeOrderNo())
                    .isNotEqualTo(dropped.payment().storeOrderNo());

            var refunded = book(context, 1, CreateMyAppointmentReq.ONLINE, "REFUNDED", start.plusHours(2));
            retailMoves(refunded.payment().storeOrderNo(), View.REFUNDED, 1000);
            assertThat(service.getMyAppointment("USR1", refunded.appointmentNo())).satisfies(seen -> {
                assertThat(seen.payment().tradeState()).isEqualTo(TradeState.REFUNDED);
                assertThat(seen.appointment().status()).isEqualTo("CANCELLED");
                assertThat(seen.appointment().revision()).isGreaterThan(refunded.revision())
                        .isEqualTo(appointmentRevision(refunded.appointmentNo()));
                assertThat(seen.availableActions()).isEmpty();
            });
        });
    }

    /** AC16：到店时这张单没挂上服务单，看预约查到已付时一并挂上，不等恢复任务。 */
    @Test
    void payingAfterArrivalAlsoAttachesTheOrder() {
        business().run(context -> {
            loseResponse = true;
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK", start);
            var opened = arrive(context, booked.appointmentNo());
            loseResponse = false;
            // 单在零售早就建好，本地这时才认回来，还没挂到服务单上
            String order = retail.values().iterator().next().storeOrderNo();
            assertThat(sql.update("UPDATE bty_service_submission SET trade_state='AWAITING_PAYMENT', store_order_no=?"
                    + " WHERE action='APPOINTMENT_PREPAY' AND work_order_no IS NULL", order)).isOne();
            retailMoves(order, View.PAID, 1000);
            customer("USR1");
            assertThat(context.getBean(AppointmentService.class).getMyAppointment("USR1", booked.appointmentNo())
                    .booking().paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
            assertThat(sql.queryForObject("SELECT work_order_no FROM bty_service_submission"
                    + " WHERE action='APPOINTMENT_PREPAY'", String.class)).isEqualTo(opened.workOrderNo());
        });
    }

    /** 门店没让顾客自己付：不给「付款」，硬提交说得出原因，也不建单（TDD-美业顾客自助付款与加项确认 §2.7）。 */
    @Test
    void payingNeedsTheStoreSwitch() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK", start);
            var service = context.getBean(AppointmentService.class);
            assertThat(mine(context, 1, 20).getFirst().booking().availableActions())
                    .containsExactly(MyBookingVO.CHANGE, MyBookingVO.CANCEL);
            fails(ErrorCode.CONFLICT, BeautyReasons.CUSTOMER_PAY_OFF,
                    () -> service.payMyAppointment("USR1", booked.appointmentNo(), "PAY"));
            assertThat(creates).isEmpty();
            assertThat(linkCalls).isEmpty();

            customersMayPay();
            assertThat(service.getMyAppointment("USR1", booked.appointmentNo()).availableActions())
                    .containsExactly(MyBookingVO.CHANGE, MyBookingVO.CANCEL, MyBookingVO.PAY);
            assertThat(service.payMyAppointment("USR1", booked.appointmentNo(), "PAY").storeOrderNo()).isEqualTo("SO1");
        });
    }

    private void freeCancelBefore(int minutes) {
        sql.update("UPDATE bty_appointment_revision SET snapshot=JSON_SET(snapshot,"
                + "'$.cancelRule.freeCancelBeforeMinutes',?)", minutes);
    }

    private void allowSelfCancel(boolean allowed) {
        sql.update("UPDATE bty_appointment_revision SET snapshot=JSON_SET(snapshot,"
                + "'$.cancelRule.allowCustomerCancel',CAST(? AS JSON))", Boolean.toString(allowed));
    }

    /** 看好时间后项目改了价：提交时说是项目改过，不说成约满。 */
    @Test
    void changedServiceIsNamedWhenBooking() {
        business().run(context -> {
            customer("USR1");
            var service = context.getBean(AppointmentService.class);
            var seen = service.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S", List.of(SKU), start, "P1"));
            sql.update("UPDATE bty_appointment_revision SET snapshot=JSON_SET(snapshot,'$.items[0].priceMinor',1)"
                    + " WHERE preview_no=?", seen.previewNo());
            fails(ErrorCode.CONFLICT, BeautyReasons.SERVICE_CHANGED, () -> service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(seen.previewNo(), List.of(), null), "CHANGED"));
            assertThat(count("SELECT COUNT(*) FROM bty_appointment")).isZero();
        });
    }

    /** 5.56：标价 0 元的约不了、改不了、开不了单，什么都没留下；早先约好的照样看得到、能取消、能到店，已付的能改时间。 */
    @Test
    void zeroPricedServiceCannotBeBookedButOldBookingsStayUsable() {
        business().run(context -> {
            customersMayPay();
            var unpaid = book(context, 1, CreateMyAppointmentReq.AT_STORE, "UNPAID", start);
            var paid = book(context, 1, CreateMyAppointmentReq.ONLINE, "PAID", start.plusHours(1));
            paid(context, paid.payment().storeOrderNo(), 1000);
            var old = book(context, 1, CreateMyAppointmentReq.AT_STORE, "OLD", start.plusHours(3));
            int before = reserved();
            quotePrice = 0;
            var service = context.getBean(AppointmentService.class);
            customer("USR1");
            fails(ErrorCode.CONFLICT, BeautyReasons.SERVICE_PRICE_ZERO, () -> service.previewMyAppointment("USR1",
                    new PreviewMyAppointmentReq("S", List.of(SKU), start.plusHours(2), "P1")));
            fails(ErrorCode.CONFLICT, BeautyReasons.SERVICE_PRICE_ZERO, () -> service.previewMyAppointmentChange("USR1",
                    unpaid.appointmentNo(), new PreviewMyAppointmentChangeReq(appointmentRevision(unpaid.appointmentNo()),
                            start.plusHours(2), List.of(SKU), "P1")));
            var found = context.getBean(AppointmentAvailabilityService.class)
                    .queryPublicAvailability(times("P1", null, SKU));
            assertThat(found.candidates()).isEmpty();
            assertThat(found.reason()).isEqualTo(BeautyReasons.SERVICE_PRICE_ZERO);
            login(LoginUser.merchant("A", "operator"));
            fails(ErrorCode.CONFLICT, BeautyReasons.SERVICE_PRICE_ZERO, () -> context.getBean(ReceptionService.class)
                    .receiveWalkIn("E", "S", "A", walkIn("M1", null), "WALKIN"));
            assertThat(reserved()).isEqualTo(before);
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isZero();

            customer("USR1");
            assertThat(service.getMyAppointment("USR1", unpaid.appointmentNo()).booking().priceMinor()).isEqualTo(1000);
            long revision = appointmentRevision(paid.appointmentNo());
            var moved = service.previewMyAppointmentChange("USR1", paid.appointmentNo(),
                    new PreviewMyAppointmentChangeReq(revision, start.plusHours(2), List.of(SKU), "P1"));
            assertThat(service.changeMyAppointment("USR1", paid.appointmentNo(),
                    new ChangeAppointmentReq(moved.previewNo(), revision, null, null), "MOVE").operationState())
                    .isEqualTo("SUCCEEDED");
            fails(ErrorCode.CONFLICT, BeautyReasons.SERVICE_PRICE_ZERO, () -> service.previewMyAppointmentChange("USR1",
                    paid.appointmentNo(), new PreviewMyAppointmentChangeReq(appointmentRevision(paid.appointmentNo()),
                            start.plusHours(2), List.of(SKU, SKU), "P1")));
            assertThat(service.cancelMyAppointment("USR1", unpaid.appointmentNo(),
                    new CancelAppointmentReq(appointmentRevision(unpaid.appointmentNo()), "改天"), "CANCEL").status())
                    .isEqualTo("CANCELLED");
            assertThat(arrive(context, old.appointmentNo()).workOrderNo()).isNotNull();
        });
    }

    /** 已经取消的、已经到店的再去取消：说是预约有变动，不是一句没有原因的冲突。 */
    @Test
    void cancellingWhatCanNoLongerBeCancelledSaysWhy() {
        business().run(context -> {
            String gone = bookWith(context, "P1", start, "GONE").appointmentNo();
            String arrived = bookWith(context, "P2", start, "ARRIVED").appointmentNo();
            var service = context.getBean(AppointmentService.class);
            service.cancelMyAppointment("USR1", gone, new CancelAppointmentReq(appointmentRevision(gone), "改天"), "ONE");
            sql.update("UPDATE bty_appointment SET status='ARRIVED' WHERE appointment_no=?", arrived);
            for (String number : List.of(gone, arrived)) {
                fails(ErrorCode.CONFLICT, BeautyReasons.APPOINTMENT_CHANGED, () -> service.cancelMyAppointment("USR1",
                        number, new CancelAppointmentReq(appointmentRevision(number), "再取消"), "TWO"));
            }
        });
    }

    /** AC7：约不到、时间过了、预览过期、被人抢先，都说得出原因。 */
    @Test
    void refusalsCarryAReason() {
        business().run(context -> {
            bookWith(context, "P1", start, "BOOK");
            var service = context.getBean(AppointmentService.class);
            fails(ErrorCode.CONFLICT, BeautyReasons.RESOURCE_UNAVAILABLE, () -> service.previewMyAppointment("USR1",
                    new PreviewMyAppointmentReq("S", List.of(SKU), start, "P1")));
            fails(ErrorCode.BAD_REQUEST, BeautyReasons.PLAN_START_IN_PAST, () -> service.previewMyAppointment("USR1",
                    new PreviewMyAppointmentReq("S", List.of(SKU), start.minusDays(3), "P1")));

            var slow = service.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S", List.of(SKU),
                    start.plusHours(1), "P1"));
            var late = service.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S", List.of(SKU),
                    start.plusHours(1), "P1"));
            sql.update("UPDATE bty_appointment_revision SET expires_at='2020-01-01' WHERE preview_no=?",
                    late.previewNo());
            fails(ErrorCode.CONFLICT, BeautyReasons.HOLD_NOT_LIVE, () -> service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(late.previewNo(), List.of(), null), "LATE"));

            bookWith(context, "P1", start.plusHours(1), "FASTER");
            var lost = service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(slow.previewNo(), List.of(), null), "SLOW");
            assertThat(lost.operationState()).isEqualTo("REJECTED");
            assertThat(lost.failureCode()).isEqualTo(BeautyReasons.CAPACITY_UNAVAILABLE).isIn(BeautyReasons.CUSTOMER);
        });
    }

    /** AC8：现场开单带会员号登记成会员，同键重送是同一单；别家的会员拒绝，什么都没留下。 */
    @Test
    void walkInWithAMemberNumber() {
        business().run(context -> {
            login(LoginUser.merchant("A", "operator"));
            var service = context.getBean(ReceptionService.class);
            fails(ErrorCode.NOT_FOUND, null,
                    () -> service.receiveWalkIn("E", "S", "A", walkIn(FOREIGN_MEMBER, null), "FOREIGN"));
            assertThat(count("SELECT COUNT(*) FROM bty_reception_operation")).isZero();
            assertThat(count("SELECT COUNT(*) FROM bty_appointment")).isZero();

            var opened = service.receiveWalkIn("E", "S", "A", walkIn("M1", null), "WALKIN");
            assertThat(opened.workOrder()).isNotNull();
            assertThat(sql.queryForMap("SELECT customer_ref, guest_ref FROM bty_appointment"))
                    .containsEntry("customer_ref", "USR1").containsEntry("guest_ref", null);
            var again = service.receiveWalkIn("E", "S", "A", walkIn("M1", null), "WALKIN");
            assertThat(again.workOrder().workOrderNo()).isEqualTo(opened.workOrder().workOrderNo());
            assertThat(count("SELECT COUNT(*) FROM bty_work_order")).isOne();
            // 同一个键换了人是另一个请求
            fails(ErrorCode.CONFLICT, null,
                    () -> service.receiveWalkIn("E", "S", "A", walkIn("M2", null), "WALKIN"));
        });
        fails(ErrorCode.BAD_REQUEST, null, () -> walkIn("M1", "GST1"));
        fails(ErrorCode.BAD_REQUEST, null, () -> walkIn(null, null));
        // 不带会员号时请求摘要与以前一样，旧请求重送仍认得
        assertThat(json.writeValueAsString(walkIn(null, "GST1"))).doesNotContain("memberNo");
    }

    private ReceiveWalkInReq walkIn(String memberNo, String guestNo) {
        return new ReceiveWalkInReq("S", null, guestNo, List.of(SKU), List.of(), start, null, memberNo);
    }
}
