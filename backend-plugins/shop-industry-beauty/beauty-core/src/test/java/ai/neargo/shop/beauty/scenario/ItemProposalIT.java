package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.CreateItemProposalReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.ItemProposalVO;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.RegisterGuestReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyItemProposal;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.beauty.service.GuestRegistrationService;
import ai.neargo.shop.beauty.service.ItemProposalService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.beauty.service.WorkOrderPassService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.spi.notify.BusinessNotice;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/** 中途加项由顾客确认（TDD-美业顾客自助付款与加项确认 §2.6、§2.7，AC9–AC12；真实 MySQL，零售是受控假端口）。 */
class ItemProposalIT extends StoreSaleFixture {
    private final List<BusinessNotice> sent = new CopyOnWriteArrayList<>();

    private ApplicationContextRunner store() {
        return business().withPropertyValues(
                "shop.member.guest.credential-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")
                .withBean(EventPublisher.class, () -> new EventPublisher() {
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

    /** 门店开这几个开关；不给就是都关。 */
    private void capabilities(String... enabled) throws Exception {
        sql.update("UPDATE ind_store_policy SET capabilities=? WHERE industry_code='BEAUTY'",
                json.writeValueAsString(enabled));
    }

    private static ItemProposalService proposals(ApplicationContext context) {
        return context.getBean(ItemProposalService.class);
    }

    private void staff() {
        login(LoginUser.merchant("A", "operator"));
    }

    private void customer(String user) {
        login(LoginUser.consumer(user, "customer"));
    }

    private WorkOrderVO memberOrder(ApplicationContext context) {
        return arrive(context, book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo());
    }

    private WorkOrderVO guestOrder(ApplicationContext context) {
        staff();
        String guest = context.getBean(GuestRegistrationService.class).registerGuest("E", "S", "A",
                new RegisterGuestReq("+886912345678", "林小姐", true), "GUEST").guestNo();
        return context.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", new ReceiveWalkInReq("S", null,
                guest, List.of(new AppointmentItemReq("SKU", 1)), List.of(), start), "WALKIN").workOrder();
    }

    private ItemProposalVO propose(ApplicationContext context, WorkOrderVO opened, String personnel,
            OffsetDateTime at, String key) {
        staff();
        return proposals(context).create("E", "S", "A", new CreateItemProposalReq(opened.workOrderNo(),
                workOrderRevision(opened), "SKU", personnel, at, null), key);
    }

    private ItemProposalVO confirm(ApplicationContext context, String user, ItemProposalVO proposal) {
        customer(user);
        return proposals(context).confirm(user, proposal.proposalNo());
    }

    private ItemProposalVO decline(ApplicationContext context, String user, ItemProposalVO proposal) {
        customer(user);
        return proposals(context).decline(user, proposal.proposalNo());
    }

    private void addDirectly(ApplicationContext context, WorkOrderVO opened, String reason, String note,
            String proposalNo, String key) {
        staff();
        context.getBean(WorkOrderItemService.class).addItem("E", "S", "A", opened.workOrderNo(),
                new AddWorkOrderItemReq(workOrderRevision(opened), "SKU", null, null, null, reason, note, proposalNo),
                key);
    }

    private MyWorkOrderBillVO bill(ApplicationContext context, String user, WorkOrderVO opened) {
        customer(user);
        return context.getBean(CustomerCheckoutService.class).bill(user, opened.workOrderNo());
    }

    private int tasks() {
        return count("SELECT COUNT(*) FROM bty_service_task");
    }

    private String status(ItemProposalVO proposal) {
        return sql.queryForObject("SELECT status FROM bty_item_proposal WHERE proposal_no=?", String.class,
                proposal.proposalNo());
    }

    private List<BusinessNotice> notices(String title) {
        return sent.stream().filter(notice -> notice.title().equals(title)).toList();
    }

    private static void missing(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.NOT_FOUND);
            assertThat(BeautyReasons.reasonOf(failure)).isNull();
        });
    }

    /** AC9：发起只试排；顾客看得到价格、分钟数、合计；同意后才占时段、加项目，再点一次不会加两次。 */
    @Test
    void itemIsAddedOnlyAfterTheCustomerAgrees() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY", "ITEM_CONFIRM");
            var opened = memberOrder(context);
            String unpaid = resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()).storeOrder()
                    .storeOrderNo();
            int before = reserved();
            long revision = workOrderRevision(opened);
            var asked = propose(context, opened, "P1", null, "ASK");
            assertThat(asked.status()).isEqualTo(BtyItemProposal.PENDING);
            assertThat(asked.priceMinor()).isEqualTo(1000);
            assertThat(asked.addedMinutes()).isEqualTo(17);
            assertThat(asked.plannedEndAt()).isAfter(start);
            assertThat(reserved()).isEqualTo(before);
            assertThat(tasks()).isOne();
            assertThat(cancels).isEmpty();
            assertThat(workOrderRevision(opened)).isEqualTo(revision);
            assertThat(notices("有一項加項等你確認")).singleElement().satisfies(notice -> {
                assertThat(notice.customerUserNo()).isEqualTo("USR1");
                assertThat(notice.body()).contains("NT$", "17 分鐘");
            });

            var seen = bill(context, "USR1", opened);
            assertThat(seen.proposal()).isEqualTo(asked);
            assertThat(seen.dueMinor()).isEqualTo(1000);
            assertThat(seen.dueWithProposalMinor()).isEqualTo(2000);

            var added = confirm(context, "USR1", asked);
            assertThat(added.status()).isEqualTo(BtyItemProposal.CONFIRMED);
            assertThat(confirm(context, "USR1", asked)).isEqualTo(added);
            assertThat(tasks()).isEqualTo(2);
            assertThat(reserved()).isGreaterThan(before);
            assertThat(cancels).hasSize(1);
            assertThat(tradeState(unpaid)).isEqualTo("CANCELLED");
            var after = bill(context, "USR1", opened);
            assertThat(after.proposal()).isNull();
            assertThat(after.dueMinor()).isEqualTo(2000);
            // 顾客本人确认的记在那一条上，不进店员的操作纪录
            assertThat(sql.queryForMap("SELECT decided_kind, decided_by, open_key, confirm_reason "
                    + "FROM bty_item_proposal")).containsEntry("decided_kind", "CUSTOMER")
                    .containsEntry("decided_by", "USR1").containsEntry("open_key", null)
                    .containsEntry("confirm_reason", null);
            assertThat(audits).noneMatch(entry -> entry.contains("加項"));
            assertThat(notices("顧客同意加項")).hasSize(1);
            conflict(() -> decline(context, "USR1", asked), BeautyReasons.PROPOSAL_CLOSED);
        });
    }

    /** AC10：不同意、过了十分钟、店员收回，原来的单、时段、应付都不变，之后也不能再同意。 */
    @Test
    void decliningExpiringOrWithdrawingChangesNothing() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY", "ITEM_CONFIRM");
            var opened = memberOrder(context);
            clockAt = Instant.now();
            int before = reserved();
            long revision = workOrderRevision(opened);

            var declined = propose(context, opened, null, null, "ASK-1");
            assertThat(decline(context, "USR1", declined).status()).isEqualTo(BtyItemProposal.DECLINED);
            assertThat(decline(context, "USR1", declined).status()).isEqualTo(BtyItemProposal.DECLINED);
            assertThat(notices("顧客不加這一項")).singleElement().satisfies(notice ->
                    assertThat(notice.customerUserNo()).isNull());
            conflict(() -> confirm(context, "USR1", declined), BeautyReasons.PROPOSAL_CLOSED);

            var withdrawn = propose(context, opened, null, null, "ASK-2");
            staff();
            assertThat(proposals(context).withdraw("E", "S", "A", withdrawn.proposalNo()).status())
                    .isEqualTo(BtyItemProposal.WITHDRAWN);
            proposals(context).withdraw("E", "S", "A", withdrawn.proposalNo());
            conflict(() -> confirm(context, "USR1", withdrawn), BeautyReasons.PROPOSAL_CLOSED);

            var late = propose(context, opened, null, null, "ASK-3");
            clockAt = late.expiresAt().toInstant().minusMillis(1);
            assertThat(bill(context, "USR1", opened).proposal()).isNotNull();
            clockAt = late.expiresAt().toInstant();
            assertThat(bill(context, "USR1", opened).proposal()).isNull();
            conflict(() -> confirm(context, "USR1", late), BeautyReasons.PROPOSAL_CLOSED);
            conflict(() -> decline(context, "USR1", late), BeautyReasons.PROPOSAL_CLOSED);

            // 过期的不挡下一条
            var next = propose(context, opened, null, null, "ASK-4");
            assertThat(status(late)).isEqualTo(BtyItemProposal.EXPIRED);
            staff();
            assertThat(proposals(context).list("E", "S", "A", opened.workOrderNo())).extracting(ItemProposalVO::status)
                    .containsExactly(BtyItemProposal.PENDING, BtyItemProposal.EXPIRED, BtyItemProposal.WITHDRAWN,
                            BtyItemProposal.DECLINED);
            assertThat(status(next)).isEqualTo(BtyItemProposal.PENDING);
            assertThat(reserved()).isEqualTo(before);
            assertThat(tasks()).isOne();
            assertThat(workOrderRevision(opened)).isEqualTo(revision);
            assertThat(bill(context, "USR1", opened).dueMinor()).isEqualTo(1000);
        });
    }

    /** 价格变了、时间变长、时段被约走、指定的时间过了、零售正在收款：都不加，那一条仍等着；变短可以。 */
    @Test
    void changedTermsAreNotAdded() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY", "ITEM_CONFIRM");
            var opened = memberOrder(context);
            var asked = propose(context, opened, "P1", start.plusHours(3), "ASK");
            quotePrice = 900;
            conflict(() -> confirm(context, "USR1", asked), BeautyReasons.ITEM_TERMS_CHANGED);
            quotePrice = 1000;
            sql.update("UPDATE bty_item_proposal SET added_minutes=16");
            conflict(() -> confirm(context, "USR1", asked), BeautyReasons.ITEM_TERMS_CHANGED);
            sql.update("UPDATE bty_item_proposal SET added_minutes=18");

            staff();
            resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos());
            refuseCancel = true;
            conflict(() -> confirm(context, "USR1", asked), BeautyReasons.PAYMENT_IN_PROGRESS);
            refuseCancel = false;
            assertThat(tasks()).isOne();
            assertThat(status(asked)).isEqualTo(BtyItemProposal.PENDING);

            sql.update("UPDATE bty_item_proposal SET start_at=?", Instant.now().minusSeconds(60)
                    .atOffset(java.time.ZoneOffset.UTC).toLocalDateTime());
            conflict(() -> confirm(context, "USR1", asked), BeautyReasons.PLAN_START_IN_PAST);
            sql.update("UPDATE bty_item_proposal SET start_at=?", start.plusHours(3).toLocalDateTime());

            book(context, 1, CreateMyAppointmentReq.AT_STORE, "TAKEN", start.plusHours(3));
            assertThatThrownBy(() -> confirm(context, "USR1", asked)).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            assertThat(tasks()).isOne();
            assertThat(status(asked)).isEqualTo(BtyItemProposal.PENDING);

            sql.update("UPDATE bty_item_proposal SET start_at=?", start.plusHours(5).toLocalDateTime());
            assertThat(confirm(context, "USR1", asked).status()).isEqualTo(BtyItemProposal.CONFIRMED);
            assertThat(tasks()).isEqualTo(2);
        });
    }

    /** 5.56：标价 0 元的不能加：发起、顾客同意、店员直接加都说明原因，原来的单不变。 */
    @Test
    void zeroPricedServiceIsNotAdded() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY", "ITEM_CONFIRM");
            var opened = memberOrder(context);
            var asked = propose(context, opened, "P1", null, "ASK");
            int before = reserved();
            quotePrice = 0;
            conflict(() -> confirm(context, "USR1", asked), BeautyReasons.SERVICE_PRICE_ZERO);
            staff();
            proposals(context).withdraw("E", "S", "A", asked.proposalNo());
            conflict(() -> propose(context, opened, "P1", null, "AGAIN"), BeautyReasons.SERVICE_PRICE_ZERO);
            conflict(() -> addDirectly(context, opened, "VERBAL", null, null, "ADD"), BeautyReasons.SERVICE_PRICE_ZERO);
            assertThat(tasks()).isOne();
            assertThat(reserved()).isEqualTo(before);
            assertThat(count("SELECT COUNT(*) FROM bty_item_proposal")).isOne();
        });
    }

    /** AC11：开了确认，直接加要选原因；代确认写操作纪录，带原因；照那一条加的，那一条也标成已加。 */
    @Test
    void staffConfirmOnBehalfWithAReason() {
        store().run(context -> {
            capabilities("ITEM_CONFIRM");
            var opened = memberOrder(context);
            conflict(() -> addDirectly(context, opened, null, null, null, "ADD-1"),
                    BeautyReasons.ITEM_CONFIRM_REQUIRED);
            var asked = propose(context, opened, "P1", null, "ASK");
            conflict(() -> addDirectly(context, opened, null, null, asked.proposalNo(), "ADD-2"),
                    BeautyReasons.ITEM_CONFIRM_REQUIRED);
            missing(() -> addDirectly(context, opened, "VERBAL", null, "BTIP-NONE", "ADD-3"));
            assertThat(tasks()).isOne();
            assertThat(audits).noneMatch(entry -> entry.contains("加項"));

            addDirectly(context, opened, "NO_PHONE", null, asked.proposalNo(), "ADD-4");
            assertThat(tasks()).isEqualTo(2);
            assertThat(sql.queryForMap("SELECT status, decided_kind, decided_by, confirm_reason FROM bty_item_proposal"))
                    .containsEntry("status", "CONFIRMED").containsEntry("decided_kind", "STAFF")
                    .containsEntry("decided_by", "A").containsEntry("confirm_reason", "NO_PHONE");
            assertThat(audits).filteredOn(entry -> entry.contains("加項")).containsExactly(
                    "BEAUTY_WORK_ORDER_ITEM_CONFIRM|" + opened.workOrderNo() + "|代顧客確認加項：不方便用手機");
            // 晚到的顾客看到已经加好
            assertThat(confirm(context, "USR1", asked).status()).isEqualTo(BtyItemProposal.CONFIRMED);
            // 换个键再代确认一次，也不会再加
            addDirectly(context, opened, "VERBAL", null, asked.proposalNo(), "ADD-5");
            assertThat(tasks()).isEqualTo(2);

            addDirectly(context, opened, "OTHER", "顧客在電話中", null, "ADD-6");
            assertThat(tasks()).isEqualTo(3);
            assertThat(audits.getLast()).endsWith("|代顧客確認加項：其他，顧客在電話中");
        });
    }

    /** AC12：没开确认，直接加与以前一样，也不能请顾客确认。 */
    @Test
    void nothingChangesWhileTheSwitchIsOff() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY");
            var opened = memberOrder(context);
            conflict(() -> propose(context, opened, null, null, "ASK"), BeautyReasons.ITEM_CONFIRM_OFF);
            addDirectly(context, opened, null, null, null, "ADD");
            assertThat(tasks()).isEqualTo(2);
            assertThat(audits).contains("BEAUTY_WORK_ORDER_ADD_ITEM|" + opened.workOrderNo() + "|加項");
        });
    }

    /** 店员代确认与顾客同意卡在同一把锁上再放开：两边都成功，只加一次。 */
    @Test
    void customerAndStaffConfirmingTogetherAddOnce() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY", "ITEM_CONFIRM");
            var opened = memberOrder(context);
            var asked = propose(context, opened, "P1", null, "ASK");
            try (var blocker = sql.getDataSource().getConnection()) {
                blocker.setAutoCommit(false);
                try (var lock = blocker.createStatement()) {
                    lock.executeQuery("SELECT id FROM bty_appointment FOR UPDATE").close();
                }
                var customer = CompletableFuture.runAsync(cleared(() -> confirm(context, "USR1", asked)));
                var staff = CompletableFuture.runAsync(cleared(() ->
                        addDirectly(context, opened, "VERBAL", null, asked.proposalNo(), "ADD")));
                // 两边都读过「还等着」，停在预约的锁上，再一起放开
                Thread.sleep(1500);
                assertThat(customer.isDone() || staff.isDone()).isFalse();
                blocker.commit();
                CompletableFuture.allOf(customer, staff).join();
            }
            assertThat(tasks()).isEqualTo(2);
            assertThat(status(asked)).isEqualTo(BtyItemProposal.CONFIRMED);
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision WHERE action='ADD_ITEM'")).isOne();
        });
    }

    private static Runnable cleared(ThrowingCallable action) {
        return () -> {
            try {
                action.call();
            } catch (Throwable failure) {
                throw new AssertionError(failure);
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    /** 一张单同时只有一条；同键重送回同一条，同键换内容、旧版本冲突；没权限的不能发起。 */
    @Test
    void oneProposalAtATime() {
        store().run(context -> {
            capabilities("ITEM_CONFIRM");
            var opened = memberOrder(context);
            var asked = propose(context, opened, null, null, "ASK");
            assertThat(propose(context, opened, null, null, "ASK")).isEqualTo(asked);
            assertThatThrownBy(() -> propose(context, opened, "P1", null, "ASK")).isInstanceOf(BizException.class);
            conflict(() -> propose(context, opened, null, null, "ASK-2"), BeautyReasons.PROPOSAL_PENDING);
            staff();
            assertThatThrownBy(() -> proposals(context).create("E", "S", "A", new CreateItemProposalReq(
                    opened.workOrderNo(), workOrderRevision(opened) + 1, "SKU", null, null, null), "ASK-3"))
                    .isInstanceOf(BizException.class);
            assertThat(notices("有一項加項等你確認")).hasSize(1);
            allowed = false;
            for (ThrowingCallable refused : List.<ThrowingCallable>of(
                    () -> propose(context, opened, null, null, "ASK-4"),
                    () -> proposals(context).withdraw("E", "S", "A", asked.proposalNo()),
                    () -> proposals(context).list("E", "S", "A", opened.workOrderNo()))) {
                assertThatThrownBy(refused).isInstanceOfSatisfying(BizException.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            }
            assertThat(count("SELECT COUNT(*) FROM bty_item_proposal")).isOne();
        });
    }

    /** 整单撤掉、关单之后，等着的那条跟着失效。 */
    @Test
    void cancellingOrClosingTheWorkOrderEndsTheProposal() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY", "ITEM_CONFIRM");
            var opened = memberOrder(context);
            var asked = propose(context, opened, null, null, "ASK");
            for (String ended : List.of("FINISHED", "CLOSED")) {
                sql.update("UPDATE bty_work_order SET status=?", ended);
                staff();
                assertThat(proposals(context).list("E", "S", "A", opened.workOrderNo())).singleElement()
                        .satisfies(row -> assertThat(row.status()).isEqualTo(BtyItemProposal.EXPIRED));
                assertThat(bill(context, "USR1", opened).proposal()).isNull();
                conflict(() -> confirm(context, "USR1", asked), BeautyReasons.PROPOSAL_CLOSED);
            }
            sql.update("UPDATE bty_work_order SET status='OPEN'");
            assertThat(bill(context, "USR1", opened).proposal()).isNotNull();
            staff();
            context.getBean(WorkOrderItemService.class).cancel("E", "S", "A", opened.workOrderNo(),
                    new CancelWorkOrderReq(workOrderRevision(opened), List.of(), "不做了"), "CANCEL");
            conflict(() -> confirm(context, "USR1", asked), BeautyReasons.PROPOSAL_CLOSED);
            assertThat(tasks()).isOne();
        });
    }

    /** 散客扫码后能同意；只开了加项确认的门店也能出码。 */
    @Test
    void guestAgreesAfterScanning() {
        store().run(context -> {
            capabilities("ITEM_CONFIRM");
            var opened = guestOrder(context);
            var asked = propose(context, opened, null, null, "ASK");
            assertThat(notices("有一項加項等你確認")).isEmpty();
            missing(() -> confirm(context, "USR2", asked));
            scan(context, opened, "USR2");
            assertThat(bill(context, "USR2", opened).proposal()).isEqualTo(asked);
            assertThat(confirm(context, "USR2", asked).status()).isEqualTo(BtyItemProposal.CONFIRMED);
            assertThat(tasks()).isEqualTo(2);
        });
    }

    /** 帮会员付的人扫了码只能看和付；散客已被别人认领的也一样；会员本人照常能同意。 */
    @Test
    void someonePayingForAnotherCannotAgree() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY", "ITEM_CONFIRM");
            var opened = memberOrder(context);
            var asked = propose(context, opened, null, null, "ASK");
            scan(context, opened, "USR2");
            var seen = bill(context, "USR2", opened);
            assertThat(seen.payState()).isEqualTo(MyWorkOrderBillVO.PAYABLE);
            assertThat(seen.proposal()).isNull();
            assertThat(seen.dueWithProposalMinor()).isNull();
            missing(() -> confirm(context, "USR2", asked));
            missing(() -> decline(context, "USR2", asked));
            missing(() -> confirm(context, "USR3", asked));
            assertThat(status(asked)).isEqualTo(BtyItemProposal.PENDING);
            assertThat(decline(context, "USR1", asked).status()).isEqualTo(BtyItemProposal.DECLINED);
        });
    }

    /** 散客扫过码之后被别人认领了：那个人才能同意，扫码的只剩看和付。 */
    @Test
    void claimedGuestSpeaksForThemselves() {
        store().run(context -> {
            capabilities("CUSTOMER_PAY", "ITEM_CONFIRM");
            var opened = guestOrder(context);
            var asked = propose(context, opened, null, null, "ASK");
            scan(context, opened, "USR2");
            claimed(sql.queryForObject("SELECT guest_no FROM ind_guest_registration", String.class), "USR3");
            assertThat(bill(context, "USR2", opened).proposal()).isNull();
            missing(() -> confirm(context, "USR2", asked));
            assertThat(tasks()).isOne();
        });
    }

    private void scan(ApplicationContext context, WorkOrderVO opened, String user) {
        staff();
        String code = context.getBean(WorkOrderPassService.class).issue("E", "S", "A", opened.workOrderNo()).code();
        customer(user);
        context.getBean(WorkOrderPassService.class).redeem(user, code);
    }

    /** 过期时刻正好十分钟。 */
    @Test
    void proposalLastsTenMinutes() {
        store().run(context -> {
            capabilities("ITEM_CONFIRM");
            var opened = memberOrder(context);
            clockAt = Instant.now();
            assertThat(Duration.between(clockAt, propose(context, opened, null, null, "ASK").expiresAt().toInstant()))
                    .isBetween(Duration.ofMinutes(10).minusMillis(1), Duration.ofMinutes(10));
        });
    }
}
