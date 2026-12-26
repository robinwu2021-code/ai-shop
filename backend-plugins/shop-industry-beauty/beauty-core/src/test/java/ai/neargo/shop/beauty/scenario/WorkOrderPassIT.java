package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO;
import ai.neargo.shop.beauty.dto.PayMyWorkOrderReq;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.RedeemedWorkOrderVO;
import ai.neargo.shop.beauty.dto.RegisterGuestReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.beauty.service.GuestRegistrationService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.WorkOrderPassService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** 服务单码：散客、帮忙付的人扫了能看并付这一张（TDD-美业顾客自助付款与加项确认 §2.5，AC8；真实 MySQL）。 */
class WorkOrderPassIT extends StoreSaleFixture {
    private ApplicationContextRunner store() {
        return business().withPropertyValues(
                "shop.member.guest.credential-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
    }

    private static WorkOrderPassService passes(ApplicationContext context) {
        return context.getBean(WorkOrderPassService.class);
    }

    private void staff() {
        login(LoginUser.merchant("A", "operator"));
    }

    private void customer(String user) {
        login(LoginUser.consumer(user, "customer"));
    }

    private String issue(ApplicationContext context, WorkOrderVO opened) {
        staff();
        return passes(context).issue("E", "S", "A", opened.workOrderNo()).code();
    }

    private String redeem(ApplicationContext context, String user, String code) {
        customer(user);
        return passes(context).redeem(user, code).workOrderNo();
    }

    private MyWorkOrderBillVO bill(ApplicationContext context, String user, String workOrder) {
        customer(user);
        return context.getBean(CustomerCheckoutService.class).bill(user, workOrder);
    }

    /** 没认领的散客到店开的单。 */
    private WorkOrderVO guestOrder(ApplicationContext context) {
        staff();
        String guest = context.getBean(GuestRegistrationService.class).registerGuest("E", "S", "A",
                new RegisterGuestReq("+886912345678", "林小姐", true), "GUEST").guestNo();
        return context.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", new ReceiveWalkInReq("S", null,
                guest, List.of(new AppointmentItemReq("SKU", 1)), List.of(), start), "WALKIN").workOrder();
    }

    private WorkOrderVO memberOrder(ApplicationContext context) {
        return arrive(context, book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo());
    }

    /** 回应一模一样：10404，没有明细。 */
    private static void missing(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.NOT_FOUND);
            assertThat(failure.args()).isEmpty();
            assertThat(BeautyReasons.reasonOf(failure)).isNull();
        });
    }

    /** 散客扫码后能看、能付；单还是没有买家，散客登记也没有被认领。 */
    @Test
    void guestScansSeesAndPays() {
        store().run(context -> {
            customersMayPay();
            var opened = guestOrder(context);
            missing(() -> bill(context, "USR2", opened.workOrderNo()));
            String code = issue(context, opened);
            assertThat(code).hasSize(43);
            assertThat(redeem(context, "USR2", code)).isEqualTo(opened.workOrderNo());

            assertThat(context.getBean(WorkOrderService.class).getMyWorkOrder("USR2", opened.workOrderNo()).workOrder()
                    .workOrderNo()).isEqualTo(opened.workOrderNo());
            var seen = bill(context, "USR2", opened.workOrderNo());
            assertThat(seen.payState()).isEqualTo(MyWorkOrderBillVO.PAYABLE);
            assertThat(json.writeValueAsString(seen)).doesNotContain("林小姐", "5678");
            var link = context.getBean(CustomerCheckoutService.class).pay("USR2",
                    new PayMyWorkOrderReq(opened.workOrderNo(), seen.revision(), seen.dueMinor()), "PAY");
            assertThat(link.storeOrderNo()).isEqualTo("SO1");
            assertThat(creates).singleElement().satisfies(command -> assertThat(command.buyerUserNo()).isNull());
            assertThat(sql.queryForObject("SELECT frozen_command->>'$.actorNo' FROM bty_service_submission "
                    + "WHERE action='STORE_SALE'", String.class)).isEqualTo("USR2");
            assertThat(sql.queryForObject("SELECT status FROM ind_guest_registration", String.class))
                    .isEqualTo("REGISTERED");
            // 没扫过的人照样看不到
            missing(() -> bill(context, "USR3", opened.workOrderNo()));
        });
    }

    /** 扫码就知道是哪家店，不带地址电话；门店资料读不到时两项为空，码照样兑换得了（AC15）。 */
    @Test
    void redeemingSaysWhichStore() {
        var stores = mock(StoreDirectoryPort.class);
        when(stores.cards(any())).thenAnswer(call -> {
            outside();
            return Map.of("S", new StoreDirectoryPort.StoreCard("S", "信義店", "E", null, "ACTIVE", true, "",
                    "信義路 1 號", null, null, 0, 0, "02-2345-6789"));
        });
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "台灣", "TWD", 2, "Asia/Taipei", 1, true)));
        store().withBean(StoreDirectoryPort.class, () -> stores)
                .withBean("switchableMarkets", MarketPort.class, () -> markets, bean -> bean.setPrimary(true))
                .run(context -> {
            customersMayPay();
            var opened = guestOrder(context);
            String code = issue(context, opened);
            customer("USR2");
            var seen = passes(context).redeem("USR2", code);
            assertThat(seen.storeName()).isEqualTo("信義店");
            assertThat(seen.timezone()).isEqualTo("Asia/Taipei");
            assertThat(json.writeValueAsString(seen)).doesNotContain("信義路", "2345", "林小姐");
            assertThat(bill(context, "USR2", opened.workOrderNo()).storeName()).isEqualTo("信義店");

            when(stores.cards(any())).thenThrow(new IllegalStateException("controlled store directory outage"));
            when(markets.find(any())).thenThrow(new IllegalStateException("controlled market outage"));
            assertThat(passes(context).redeem("USR2", code))
                    .isEqualTo(new RedeemedWorkOrderVO(opened.workOrderNo(), seen.accessUntil(), null, null));
        });
    }

    /** 帮会员付：扫了能付，单仍是会员的；会员自己不用扫。 */
    @Test
    void someoneElsePaysForAMember() {
        store().run(context -> {
            customersMayPay();
            var opened = memberOrder(context);
            redeem(context, "USR2", issue(context, opened));
            var seen = bill(context, "USR2", opened.workOrderNo());
            context.getBean(CustomerCheckoutService.class).pay("USR2",
                    new PayMyWorkOrderReq(opened.workOrderNo(), seen.revision(), seen.dueMinor()), "PAY");
            assertThat(creates).singleElement().satisfies(command ->
                    assertThat(command.buyerUserNo()).isEqualTo("USR1"));
            assertThat(bill(context, "USR1", opened.workOrderNo()).payState()).isEqualTo(MyWorkOrderBillVO.PAYABLE);
        });
    }

    /** 写错、别人用过、过期、被新码顶掉：一律 10404；自己重复兑换回同一结果。 */
    @Test
    void codeWorksOnceForOneAccountWithinFiveMinutes() {
        store().run(context -> {
            customersMayPay();
            var opened = memberOrder(context);
            clockAt = Instant.now();
            customer("USR2");
            missing(() -> passes(context).redeem("USR2", "x".repeat(43)));
            String replaced = issue(context, opened);
            String used = issue(context, opened);
            missing(() -> redeem(context, "USR2", replaced));
            customer("USR2");
            var first = passes(context).redeem("USR2", used);
            missing(() -> redeem(context, "USR3", used));

            String late = issue(context, opened);
            clockAt = clockAt.plus(Duration.ofMinutes(5));
            missing(() -> redeem(context, "USR3", late));
            // 出新码、过了五分钟，都不影响已经扫过的
            customer("USR2");
            assertThat(passes(context).redeem("USR2", used)).isEqualTo(first);
            assertThat(bill(context, "USR2", opened.workOrderNo())).isNotNull();
            assertThat(sql.queryForList("SELECT * FROM bty_work_order_pass").toString())
                    .doesNotContain(replaced, used, late);
            assertThat(audits.toString()).contains("BEAUTY_WORK_ORDER_PASS_ISSUE|" + opened.workOrderNo()
                    + "|出示付款碼").doesNotContain(used);
        });
    }

    /** 到 24 小时、店员收回、关单，之后都看不到也付不了。 */
    @Test
    void accessEnds() {
        store().run(context -> {
            customersMayPay();
            var opened = memberOrder(context);
            var clock = Instant.now();
            clockAt = clock;
            String first = issue(context, opened);
            redeem(context, "USR2", first);
            clockAt = clock.plus(Duration.ofHours(24)).minusMillis(1);
            assertThat(bill(context, "USR2", opened.workOrderNo())).isNotNull();
            clockAt = clock.plus(Duration.ofHours(24));
            missing(() -> bill(context, "USR2", opened.workOrderNo()));
            missing(() -> redeem(context, "USR2", first));

            String second = issue(context, opened);
            redeem(context, "USR2", second);
            String unused = issue(context, opened);
            passes(context).revoke("E", "S", "A", opened.workOrderNo());
            passes(context).revoke("E", "S", "A", opened.workOrderNo());
            assertThat(audits).filteredOn(entry -> entry.startsWith("BEAUTY_WORK_ORDER_PASS_REVOKE")).hasSize(1);
            missing(() -> bill(context, "USR2", opened.workOrderNo()));
            missing(() -> redeem(context, "USR2", second));
            missing(() -> redeem(context, "USR3", unused));

            String third = issue(context, opened);
            redeem(context, "USR2", third);
            String open = issue(context, opened);
            for (String ended : List.of("CLOSED", "VOIDED")) {
                sql.update("UPDATE bty_work_order SET status=?", ended);
                missing(() -> bill(context, "USR2", opened.workOrderNo()));
                missing(() -> redeem(context, "USR2", third));
                missing(() -> redeem(context, "USR3", open));
                staff();
                assertThatThrownBy(() -> passes(context).issue("E", "S", "A", opened.workOrderNo()))
                        .isInstanceOfSatisfying(BizException.class, failure ->
                                assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            }
            assertThat(count("SELECT COUNT(*) FROM bty_work_order_pass WHERE redeemed_by='USR3'")).isZero();
        });
    }

    /** 门店没开自己付、没权限、别家店的单，都出不了码；只有顾客账号能兑换。 */
    @Test
    void onlyThisStoresStaffIssueAndOnlyCustomersRedeem() {
        store().run(context -> {
            var opened = memberOrder(context);
            conflict(() -> issue(context, opened), BeautyReasons.CUSTOMER_PAY_OFF);
            customersMayPay();
            String code = issue(context, opened);
            assertThatThrownBy(() -> passes(context).redeem("A", code)).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            missing(() -> passes(context).issue("E", "S", "A", "BTWO-NONE"));
            missing(() -> passes(context).revoke("E", "S", "A", "BTWO-NONE"));
            allowed = false;
            for (ThrowingCallable refused : List.<ThrowingCallable>of(() -> issue(context, opened),
                    () -> passes(context).revoke("E", "S", "A", opened.workOrderNo()))) {
                assertThatThrownBy(refused).isInstanceOfSatisfying(BizException.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            }
            assertThat(count("SELECT COUNT(*) FROM bty_work_order_pass")).isOne();
        });
    }

    /** 两个人同时扫同一张码只有一个成；两位店员同时出码只留一张能用。 */
    @Test
    void racesLeaveOneWinner() {
        store().run(context -> {
            customersMayPay();
            var opened = memberOrder(context);
            String code = issue(context, opened);
            var won = new AtomicInteger();
            together(() -> {
                redeem(context, "USR2", code);
                won.incrementAndGet();
            }, () -> {
                redeem(context, "USR3", code);
                won.incrementAndGet();
            });
            assertThat(won).hasValue(1);
            together(() -> issue(context, opened), () -> issue(context, opened));
            assertThat(count("SELECT COUNT(*) FROM bty_work_order_pass WHERE redeemed_by IS NULL "
                    + "AND revoked_at IS NULL")).isOne();
        });
    }

    private static void together(ThrowingCallable... actions) {
        var go = new CountDownLatch(1);
        var running = java.util.Arrays.stream(actions).map(action -> CompletableFuture.runAsync(() -> {
            try {
                go.await();
                action.call();
            } catch (BizException refused) {
                assertThat(refused.errorCode()).isEqualTo(ErrorCode.NOT_FOUND);
            } catch (Throwable unexpected) {
                throw new AssertionError(unexpected);
            } finally {
                SecurityContextHolder.clearContext();
            }
        })).toArray(CompletableFuture[]::new);
        go.countDown();
        CompletableFuture.allOf(running).join();
    }
}
