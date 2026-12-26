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
import ai.neargo.shop.beauty.dto.SubmitServicesReq.BenefitChoice;
import ai.neargo.shop.beauty.dto.CheckInReq;
import ai.neargo.shop.beauty.dto.CreateAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentQuery;
import ai.neargo.shop.beauty.dto.PreviewAppointmentReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.dto.RegisterAppointmentCustomerReq;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.StaffBriefVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.SourceSelection;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.dto.RegisterGuestReq;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.service.GuestRegistrationService;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.service.StaffDirectoryService;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.user.UserQueryPort;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;

/** 预约、到店、服务、结账这条线上店员要用的几样（TDD-美业核心流程补齐；真实 MySQL）。 */
class CoreFlowIT extends StoreSaleFixture {
    private static final String KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private final UserQueryPort users = mock(UserQueryPort.class);
    private final MemberQueryPort members = mock(MemberQueryPort.class);
    private final GoodsCatalogQueryPort goods = mock(GoodsCatalogQueryPort.class);

    @Override
    ApplicationContextRunner business() {
        when(users.findAll(any())).thenAnswer(call -> {
            outside();
            return Map.of("USR1", new UserQueryPort.UserBrief("USR1", "微信用户", "5678", null));
        });
        when(members.membersAmong(any(), any())).thenReturn(
                Map.of("USR1", new MemberQueryPort.MemberBrief("王小明")));
        when(goods.getGoodsBatch(any(), any(), any())).thenAnswer(call -> {
            outside();
            return List.of(new GoodsCatalogQueryPort.GoodsSummary("G", "E", "S", "剪髮", null, true, "APPROVED", 1));
        });
        return super.business().withBean(UserQueryPort.class, () -> users)
                .withBean(MemberQueryPort.class, () -> members).withBean(GoodsCatalogQueryPort.class, () -> goods);
    }

    // ---------------------------------------------------------------- 结账认顾客（5.20）

    private static SubmitServicesReq withoutCustomer(WorkOrderVO root, BenefitChoice benefit) {
        return new SubmitServicesReq(0, root.scopeRevision(),
                root.taskNos().stream().map(task -> new SubmitServicesReq.TaskSelection(task, 0, 0)).toList(),
                List.of(), new SourceSelection(SourceSelection.STORE_SALE, null, null, null, null, benefit, null,
                        benefit == null ? null : 900L));
    }

    private static ServiceSubmissionVO submit(ApplicationContext context, WorkOrderVO root, SubmitServicesReq req) {
        return context.getBean(ServiceSubmissionService.class).submitForWorkOrder("E", "S", "A", root.workOrderNo(),
                req, "SALE");
    }

    /** AC1：不送顾客，按工单自己认，零售拿到买家账号；同键重放还是那一张。 */
    @Test
    void checkoutRecognisesTheCustomerOfTheWorkOrder() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            var first = submit(context, root, withoutCustomer(root, null));
            assertThat(first.status()).isEqualTo("BOUND");
            assertThat(creates).singleElement().satisfies(command -> {
                assertThat(command.buyerUserNo()).isEqualTo("USR1");
                assertThat(command.memberNo()).isNull();
            });
            assertThat(submit(context, root, withoutCustomer(root, null)).submissionNo())
                    .isEqualTo(first.submissionNo());
            assertThat(creates).hasSize(1);
        });
    }

    /** AC2：没认领的散客也结得了，没有买家，认不出账号就不能用券；认领之后按那个账号。 */
    @Test
    void guestCheckoutHasNoBuyerUntilClaimed() {
        sql.update("UPDATE ind_store_policy SET capabilities='[\"CHECKOUT_BENEFIT\"]'");
        business().withPropertyValues("shop.member.guest.credential-key=" + KEY).run(context -> {
            login(LoginUser.merchant("A", "operator"));
            var guest = context.getBean(GuestRegistrationService.class).registerGuest("E", "S", "A",
                    new RegisterGuestReq("+886912345678", "林小姐", true), "GUEST").guestNo();
            var root = context.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", new ReceiveWalkInReq("S",
                    null, guest, List.of(new AppointmentItemReq("SKU", 1)), List.of(), start), "WALKIN").workOrder();
            assertThat(board(context, null)).singleElement().satisfies(row -> {
                assertThat(row.customer().name()).isEqualTo("林小姐");
                assertThat(row.customer().phoneMasked()).isEqualTo("+886912345678");
                assertThat(row.customer().member()).isFalse();
            });

            assertReason(ErrorCode.COUPON_NOT_APPLICABLE, null,
                    () -> submit(context, root, withoutCustomer(root, new BenefitChoice(null, null, "CP-1"))));
            // 没认领就没有买家；认领之后同一张单按那个账号
            quoteWithoutCustomer(context, root);
            assertThat(quotes.getLast().buyerUserNo()).isNull();
            sql.update("UPDATE ind_guest_registration SET status='CLAIMED',version=2,claimed_user_no='USR1',"
                    + "claimed_at=UTC_TIMESTAMP(),claim_actor_no='USR1',claim_actor_kind='USR' WHERE guest_no=?", guest);
            quoteWithoutCustomer(context, root);
            assertThat(quotes.getLast().buyerUserNo()).isEqualTo("USR1");
            assertThat(submit(context, root, withoutCustomer(root, null)).status()).isEqualTo("BOUND");
            assertThat(creates).singleElement().satisfies(command ->
                    assertThat(command.buyerUserNo()).isEqualTo("USR1"));
        });
    }

    private void quoteWithoutCustomer(ApplicationContext context, WorkOrderVO root) {
        var req = withoutCustomer(root, null);
        context.getBean(ServiceSubmissionService.class).quoteForWorkOrder("E", "S", "A", root.workOrderNo(),
                new SubmitServicesReq(workOrderRevision(root), req.expectedScopeRevision(), req.tasks(), List.of(),
                        req.source()));
    }

    // ---------------------------------------------------------------- 店员签到（5.11、5.13）

    private static WorkRevision checkIn(ApplicationContext context, String number, long revision, String key) {
        var arrival = context.getBean(ReceptionService.class).checkIn("E", "S", "A",
                new CheckInReq(number, null, revision), key);
        return new WorkRevision(arrival.revision());
    }

    private record WorkRevision(long revision) { }

    /** AC3：只有预约管理权限也签得到，留下是谁签的；同键重放只记一次。 */
    @Test
    void staffCheckInNeedsNoProofAndIsAudited() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK", start, "P1").appointmentNo();
            login(LoginUser.merchant("A", "operator"));
            customerAllowed = false;
            long revision = appointmentRevision(booked);
            assertReason(ErrorCode.CONFLICT, BeautyReasons.APPOINTMENT_CHANGED,
                    () -> checkIn(context, booked, revision + 1, "STALE"));
            assertThat(appointmentStatus(booked)).isEqualTo("CONFIRMED");

            var arrived = checkIn(context, booked, revision, "ARRIVE");
            assertThat(appointmentStatus(booked)).isEqualTo("ARRIVED");
            assertThat(checkIn(context, booked, revision, "ARRIVE")).isEqualTo(arrived);
            assertThat(audits).filteredOn(line -> line.startsWith("BEAUTY_APPOINTMENT_CHECK_IN|"))
                    .singleElement().asString().contains(booked);
        });
    }

    /** AC3：没有预约管理权限的、别的门店的都签不了。 */
    @Test
    void staffCheckInStaysInsideThePermissionAndTheStore() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK", start, "P1").appointmentNo();
            login(LoginUser.merchant("A", "operator"));
            long revision = appointmentRevision(booked);
            allowed = false;
            assertReason(ErrorCode.FORBIDDEN, null, () -> checkIn(context, booked, revision, "NO"));
            allowed = true;
            sql.update("UPDATE bty_appointment SET store_no='OTHER'");
            assertThatThrownBy(() -> checkIn(context, booked, revision, "OTHER")).isInstanceOf(BizException.class);
            assertThat(appointmentStatus(booked)).isEqualTo("CONFIRMED");
        });
    }

    /** AC12：还没到时间就记爽约，说得出是哪一种。 */
    @Test
    void noShowBeforeTheTimeSaysSo() {
        business().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK", start, "P1").appointmentNo();
            login(LoginUser.merchant("A", "operator"));
            assertReason(ErrorCode.CONFLICT, BeautyReasons.APPOINTMENT_NOT_STARTED,
                    () -> context.getBean(AppointmentService.class).recordNoShow("E", "S", "A", booked,
                            new RecordNoShowReq(appointmentRevision(booked), "not arrived", "EVIDENCE"), "NO_SHOW"));
        });
    }

    // ---------------------------------------------------------------- 预约清单（5.4）

    private static AppointmentQuery query(String sort) {
        return new AppointmentQuery(null, null, null, null, null, 1, 20, null, sort);
    }

    private List<AppointmentSummaryVO> board(ApplicationContext context, String sort) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(AppointmentService.class).listAppointments("E", "S", "A", query(sort)).records();
    }

    private AppointmentSummaryVO row(ApplicationContext context, String number) {
        return board(context, null).stream().filter(row -> row.appointmentNo().equals(number)).findFirst()
                .orElseThrow();
    }

    /** AC7、AC9：一行带齐顾客、项目、技师、服务单与付款；默认倒序，加了才正序。 */
    @Test
    void boardCarriesWhatTheCounterNeeds() {
        withTechnician().run(context -> {
            var first = book(context, 2, CreateMyAppointmentReq.AT_STORE, "FIRST", start, "P1").appointmentNo();
            var later = book(context, 1, CreateMyAppointmentReq.ONLINE, "LATER", start.plusHours(3), "P1");
            assertThat(board(context, null)).extracting(AppointmentSummaryVO::appointmentNo)
                    .containsExactly(later.appointmentNo(), first);
            assertThat(board(context, AppointmentQuery.START_ASC)).extracting(AppointmentSummaryVO::appointmentNo)
                    .containsExactly(first, later.appointmentNo());

            var before = row(context, first);
            assertThat(before.customer().name()).isEqualTo("王小明");
            assertThat(before.customer().phoneMasked()).endsWith("5678").contains("*");
            assertThat(before.customer().member()).isTrue();
            assertThat(before.items()).hasSize(2).allSatisfy(item -> {
                assertThat(item.serviceName()).isEqualTo("剪髮");
                assertThat(item.staff()).containsExactly(new AppointmentSummaryVO.Staff("P1", "P1"));
                assertThat(item.endAt()).isAfter(item.startAt());
            });
            assertThat(before.workOrderNo()).isNull();
            assertThat(before.paymentState()).isEqualTo(AppointmentSummaryVO.UNPAID);

            paid(context, later.payment().storeOrderNo(), 1000);
            assertThat(row(context, later.appointmentNo()).paymentState()).isEqualTo(AppointmentSummaryVO.PAID);

            var opened = arrive(context, first);
            var sale = submit(context, opened, "SALE", taskAt(1));
            assertThat(row(context, first).workOrderNo()).isEqualTo(opened.workOrderNo());
            assertThat(row(context, first).paymentState()).isEqualTo(AppointmentSummaryVO.UNPAID);
            paid(context, sale.storeOrder().storeOrderNo(), 1000);
            assertThat(row(context, first).paymentState()).isEqualTo(AppointmentSummaryVO.PARTLY_PAID);
            var rest = resubmit(context, opened.workOrderNo(), "SALE-2", List.of(taskAt(2)));
            paid(context, rest.storeOrder().storeOrderNo(), 1000);
            assertThat(row(context, first).paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
            sql.update("UPDATE bty_work_order SET status='FINISHED' WHERE work_order_no=?", opened.workOrderNo());
            assertThat(row(context, first).workOrderStatus()).isEqualTo("FINISHED");
        });
    }

    /** AC8：没有顾客资料权限的看不到顾客，也不去问账号；其余照给。 */
    @Test
    void boardHidesTheCustomerWithoutPermission() {
        business().run(context -> {
            book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK", start, "P1");
            customerAllowed = false;
            assertThat(board(context, null)).singleElement().satisfies(row -> {
                assertThat(row.customer()).isNull();
                assertThat(row.items()).hasSize(1);
            });
            org.mockito.Mockito.verifyNoInteractions(users, members);
        });
    }

    // ---------------------------------------------------------------- 顾客与付款（第二批 5.32）

    /** 店员没登记顾客就约了一笔。 */
    private String anonymousBooking(ApplicationContext context, String key) {
        login(LoginUser.merchant("A", "operator"));
        var service = context.getBean(AppointmentService.class);
        var preview = service.previewAppointment("E", "S", "A", new PreviewAppointmentReq("S", null,
                List.of(new AppointmentItemReq("SKU", 1)), List.of(), start, null, null, null));
        return service.createAppointment("E", "S", "A",
                new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, null, null), key).appointmentNo();
    }

    private AppointmentSummaryVO register(ApplicationContext context, String number, long revision, String member,
            String guest) {
        return context.getBean(AppointmentService.class).registerCustomer("E", "S", "A",
                new RegisterAppointmentCustomerReq(number, revision, member, guest)).appointment();
    }

    /** 第二批 AC1、AC2：补登记会员，重复提交无害，留一条审计；登记了别人、开了单、版本旧了都不行。 */
    @Test
    void customerIsRegisteredAfterwards() {
        business().withPropertyValues("shop.member.guest.credential-key=" + KEY).run(context -> {
            var booked = anonymousBooking(context, "ANON");
            assertThat(row(context, booked).customerState()).isEqualTo(AppointmentSummaryVO.UNREGISTERED);
            long revision = appointmentRevision(booked);
            assertReason(ErrorCode.CONFLICT, BeautyReasons.APPOINTMENT_CHANGED,
                    () -> register(context, booked, revision + 1, "M1", null));
            customerAllowed = false;
            assertReason(ErrorCode.FORBIDDEN, null, () -> register(context, booked, revision, "M1", null));
            customerAllowed = true;

            var after = register(context, booked, revision, "M1", null);
            assertThat(after.revision()).isEqualTo(revision + 1);
            assertThat(after.customerState()).isEqualTo(AppointmentSummaryVO.REGISTERED);
            assertThat(after.customer().name()).isEqualTo("王小明");
            assertThat(register(context, booked, revision, "M1", null).revision()).isEqualTo(revision + 1);
            assertThat(audits).filteredOn(line -> line.startsWith("BEAUTY_APPOINTMENT_CUSTOMER|")).hasSize(1);

            login(LoginUser.merchant("A", "operator"));
            var guest = context.getBean(GuestRegistrationService.class).registerGuest("E", "S", "A",
                    new RegisterGuestReq("+886912345678", "林小姐", true), "GUEST").guestNo();
            assertReason(ErrorCode.CONFLICT, BeautyReasons.APPOINTMENT_CUSTOMER_SET,
                    () -> register(context, booked, revision + 1, null, guest));
        });
    }

    /** 5.55：会员名是店员写的备注，顾客自己的预约清单、详情、服务单账单里都不出现。 */
    @Test
    void customersNeverSeeTheStoresNote() {
        withTechnician().run(context -> {
            String number = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK", start, "P1").appointmentNo();
            assertThat(row(context, number).customer().name()).isEqualTo("王小明");
            String order = arrive(context, number).workOrderNo();
            login(LoginUser.consumer("USR1", "customer"));
            var service = context.getBean(AppointmentService.class);
            var detail = service.getMyAppointment("USR1", number);
            assertThat(detail.appointment().customer()).isNull();
            assertThat(json.writeValueAsString(List.of(detail,
                    service.listMyAppointments("USR1", new MyAppointmentQuery(null, null, null, 1, 20, null)),
                    context.getBean(CustomerCheckoutService.class).bill("USR1", order))))
                    .contains(number, order).doesNotContain("王小明");
        });
    }

    /** 第二批 AC1：散客登记也能补；开了服务单就不能再补。 */
    @Test
    void guestIsRegisteredOnlyBeforeOpening() {
        business().withPropertyValues("shop.member.guest.credential-key=" + KEY).run(context -> {
            var booked = anonymousBooking(context, "ANON");
            var guest = context.getBean(GuestRegistrationService.class).registerGuest("E", "S", "A",
                    new RegisterGuestReq("+886912345678", "林小姐", true), "GUEST").guestNo();
            sql.update("UPDATE bty_appointment SET work_order_no='WO-X'");
            assertReason(ErrorCode.CONFLICT, BeautyReasons.WORK_ORDER_OPENED,
                    () -> register(context, booked, appointmentRevision(booked), null, guest));
            sql.update("UPDATE bty_appointment SET work_order_no=NULL");
            var after = register(context, booked, appointmentRevision(booked), null, guest);
            assertThat(after.customer().name()).isEqualTo("林小姐");
            assertThat(after.customer().member()).isFalse();
        });
    }

    /** 第二批 AC3、AC4：没权限说得出是没权限；详情与清单同一份，线上付到哪一步也带。 */
    @Test
    void detailSaysTheSameAsTheBoard() {
        business().run(context -> {
            var online = book(context, 1, CreateMyAppointmentReq.ONLINE, "ONLINE", start, "P1");
            var number = online.appointmentNo();
            var listed = row(context, number);
            assertThat(listed.onlinePaymentState()).isEqualTo("AWAITING_PAYMENT");
            assertThat(listed.paymentState()).isEqualTo(AppointmentSummaryVO.UNPAID);
            assertThat(context.getBean(AppointmentService.class).getAppointment("E", "S", "A", number).appointment())
                    .isEqualTo(listed);
            paid(context, online.payment().storeOrderNo(), 1000);
            assertThat(row(context, number).onlinePaymentState()).isEqualTo("PAID");
            customerAllowed = false;
            var hidden = context.getBean(AppointmentService.class).getAppointment("E", "S", "A", number).appointment();
            assertThat(hidden.customer()).isNull();
            assertThat(hidden.customerState()).isEqualTo(AppointmentSummaryVO.NO_PERMISSION);
            assertThat(hidden.paymentState()).isEqualTo(AppointmentSummaryVO.PAID);
        });
    }

    /** 第二批 AC5：离了职的、没有排班资源的，只在要求连他们一起列时才有，并标出不能排。 */
    @Test
    void staffListCanIncludeThoseWhoCannotBeScheduled() {
        business().run(context -> {
            bookWith(context, "P2", start, "P2");
            staff = List.of("P1");
            login(LoginUser.merchant("A", "operator"));
            var directory = context.getBean(StaffDirectoryService.class);
            assertThat(directory.list("E", "S", "A", false)).extracting(StaffBriefVO::personnelNo)
                    .containsExactly("P1");
            assertThat(directory.list("E", "S", "A", true)).containsExactly(
                    new StaffBriefVO("P1", "P1", List.of(new StaffBriefVO.Skill("G", null)), true, true),
                    new StaffBriefVO("P2", null, List.of(), false, false));
        });
    }

    // ---------------------------------------------------------------- 技师简表（5.2）

    /** AC5、AC6：名字、会做什么、此刻在不在岗；今天请了假就不在岗。读不到任职要报错。 */
    @Test
    void staffListShowsSkillsAndDuty() {
        business().run(context -> {
            login(LoginUser.merchant("A", "operator"));
            var directory = context.getBean(StaffDirectoryService.class);
            assertThat(directory.list("E", "S", "A", false)).containsExactly(
                    new StaffBriefVO("P1", "P1", List.of(new StaffBriefVO.Skill("G", null)), true),
                    new StaffBriefVO("P2", "P2", List.of(new StaffBriefVO.Skill("G", null)), true));
            sql.update("UPDATE rsv_schedule_rule SET weekday_mask=0 WHERE resource_no='R2'");
            sql.update("UPDATE rsv_personnel_skill SET status='REVOKED' WHERE personnel_no='P1'");
            assertThat(directory.list("E", "S", "A", false)).containsExactly(
                    new StaffBriefVO("P1", "P1", List.of(), true),
                    new StaffBriefVO("P2", "P2", List.of(new StaffBriefVO.Skill("G", null)), false));
            allowed = false;
            assertReason(ErrorCode.FORBIDDEN, null, () -> directory.list("E", "S", "A", false));
            allowed = true;
            personnelFailure = new IllegalStateException("platform down");
            assertThatThrownBy(() -> directory.list("E", "S", "A", false)).isSameAs(personnelFailure);
        });
    }

    // ---------------------------------------------------------------- 按会员约（5.7）

    /** AC11：带会员号约成，落到会员的账号；预约时换了人、没有顾客资料权限都不行。 */
    @Test
    void appointmentForAMember() {
        business().run(context -> {
            login(LoginUser.merchant("A", "operator"));
            var service = context.getBean(AppointmentService.class);
            var request = new PreviewAppointmentReq("S", null, List.of(new AppointmentItemReq("SKU", 1)), List.of(),
                    start, null, null, "M1");
            var preview = service.previewAppointment("E", "S", "A", request);
            assertThatThrownBy(() -> service.createAppointment("E", "S", "A",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, null, null), "WRONG"))
                    .isInstanceOf(BizException.class);
            customerAllowed = false;
            assertReason(ErrorCode.FORBIDDEN, null, () -> service.createAppointment("E", "S", "A",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, null, "M1"), "DENIED"));
            customerAllowed = true;
            var booked = service.createAppointment("E", "S", "A",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, null, "M1"), "CREATE");
            assertThat(sql.queryForObject("SELECT customer_ref FROM bty_appointment WHERE appointment_no=?",
                    String.class, booked.appointmentNo())).isEqualTo("USR1");
        });
    }

    // ---------------------------------------------------------------- 技师任务与账单（5.16、5.24）

    /** AC13：技师看得到做什么、几点、给谁做；没有顾客资料权限只看到首字。 */
    @Test
    void myTasksSayWhatWhenAndForWhom() {
        withTechnician().run(context -> {
            var root = open(context, 1, "OPEN");
            var workflow = context.getBean(ServiceTaskWorkflowService.class);
            assertThat(workflow.myTasks("E", "S", "A")).singleElement().satisfies(task -> {
                assertThat(task.workOrderNo()).isEqualTo(root.workOrderNo());
                assertThat(task.serviceName()).isEqualTo("剪髮");
                assertThat(task.plannedStartAt().toInstant()).isEqualTo(start.toInstant());
                assertThat(task.plannedEndAt()).isAfter(task.plannedStartAt());
                assertThat(task.customerName()).isEqualTo("王小明");
            });
            customerAllowed = false;
            assertThat(workflow.myTasks("E", "S", "A")).singleElement()
                    .satisfies(task -> assertThat(task.customerName()).isEqualTo("王**"));
        });
    }

    /** AC14：账单每张单带单号与收款方式。 */
    @Test
    void billNamesOrdersAndPaymentMethods() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            submit(context, root, "SALE", root.taskNos().getFirst());
            retail.replaceAll((client, v) -> new View(v.storeOrderNo(), client, View.PAID, v.currency(),
                    v.totalMinor(), v.totalMinor(), 0, null, List.of("CASH", "EXTERNAL_POS")));
            assertThat(context.getBean(WorkOrderBillService.class).getBill("E", "S", "A", root.workOrderNo())
                    .sources()).singleElement().satisfies(source -> {
                        assertThat(source.storeOrderNo()).isEqualTo("SO1");
                        assertThat(source.paymentMethods()).containsExactly("CASH", "EXTERNAL_POS");
                    });
        });
    }

    private static void assertReason(ErrorCode code, String reason, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(code);
            if (reason != null) assertThat(failure.args()).contains(reason);
        });
    }
}
