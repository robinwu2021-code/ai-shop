package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO;
import ai.neargo.shop.beauty.dto.MyWorkOrderBillVO.Item;
import ai.neargo.shop.beauty.dto.PayMyWorkOrderReq;
import ai.neargo.shop.beauty.dto.ReceiveWalkInReq;
import ai.neargo.shop.beauty.dto.RegisterGuestReq;
import ai.neargo.shop.beauty.dto.UpdateWorkOrderGoodsReq;
import ai.neargo.shop.beauty.dto.WorkOrderPaymentLinkVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.CustomerCheckoutService;
import ai.neargo.shop.beauty.service.GuestRegistrationService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** 顾客看账单、自己付（TDD-美业顾客自助付款与加项确认 §2.2–§2.4；真实 MySQL，零售是受控假端口）。 */
class CustomerPayIT extends StoreSaleFixture {
    private static final String KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    private final GoodsCatalogQueryPort goods = mock(GoodsCatalogQueryPort.class);

    @Override
    ApplicationContextRunner business() {
        when(goods.getGoodsBatch(any(), any(), any())).thenAnswer(call -> {
            outside();
            return List.of(new GoodsCatalogQueryPort.GoodsSummary("G", "E", "S", "剪髮", null, true, "APPROVED", 1),
                    new GoodsCatalogQueryPort.GoodsSummary("G-CREAM", "E", "S", "護手霜", null, true, "APPROVED", 1));
        });
        return super.business().withBean(GoodsCatalogQueryPort.class, () -> goods);
    }

    private void customer(String user) {
        login(LoginUser.consumer(user, "customer"));
    }

    private MyWorkOrderBillVO bill(ApplicationContext context, WorkOrderVO opened) {
        customer("USR1");
        return context.getBean(CustomerCheckoutService.class).bill("USR1", opened.workOrderNo());
    }

    private WorkOrderPaymentLinkVO pay(ApplicationContext context, WorkOrderVO opened, long revision, long due,
            String key) {
        customer("USR1");
        return context.getBean(CustomerCheckoutService.class).pay("USR1",
                new PayMyWorkOrderReq(opened.workOrderNo(), revision, due), key);
    }

    /** 照刚看到的账单付。 */
    private WorkOrderPaymentLinkVO pay(ApplicationContext context, WorkOrderVO opened, String key) {
        var seen = bill(context, opened);
        return pay(context, opened, seen.revision(), seen.dueMinor(), key);
    }

    private WorkOrderVO arrived(ApplicationContext context, int items) {
        return arrive(context, book(context, items, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo());
    }

    private void cream(ApplicationContext context, WorkOrderVO opened, int quantity) {
        login(LoginUser.merchant("A", "operator"));
        context.getBean(WorkOrderItemService.class).updateGoods("E", "S", "A", opened.workOrderNo(),
                new UpdateWorkOrderGoodsReq(workOrderRevision(opened), "CREAM", quantity), "CREAM-" + quantity);
    }

    private void addItem(ApplicationContext context, WorkOrderVO opened) {
        login(LoginUser.merchant("A", "operator"));
        context.getBean(WorkOrderItemService.class).addItem("E", "S", "A", opened.workOrderNo(),
                new AddWorkOrderItemReq(workOrderRevision(opened), "SKU", "P1", start.plusHours(3)), "ADD");
    }

    private String staffSale(ApplicationContext context, WorkOrderVO opened, String key, List<String> tasks) {
        login(LoginUser.merchant("A", "operator"));
        return resubmit(context, opened.workOrderNo(), key, tasks).storeOrder().storeOrderNo();
    }

    private int submissions() {
        return count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'");
    }

    private static void state(MyWorkOrderBillVO bill, String state, String reason, Long due) {
        assertThat(bill.payState()).isEqualTo(state);
        assertThat(bill.blockReason()).isEqualTo(reason);
        assertThat(bill.dueMinor()).isEqualTo(due);
    }

    private static void missing(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.NOT_FOUND);
            assertThat(failure.args()).isEmpty();
        });
    }

    /** 账单说得出是哪家店，不带地址电话；门店名片读不到时店名为空，照样能看、能付（AC15）。 */
    @Test
    void billSaysWhichStore() {
        var stores = mock(StoreDirectoryPort.class);
        when(stores.cards(any())).thenAnswer(call -> {
            outside();
            return Map.of("S", new StoreDirectoryPort.StoreCard("S", "信義店", "E", null, "ACTIVE", true, "",
                    "信義路 1 號", null, null, 0, 0, "02-2345-6789"));
        });
        business().withBean(StoreDirectoryPort.class, () -> stores).run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            var seen = bill(context, opened);
            assertThat(seen.storeName()).isEqualTo("信義店");
            assertThat(seen.timezone()).isEqualTo("Asia/Taipei");
            assertThat(json.writeValueAsString(seen)).doesNotContain("信義路", "2345");

            when(stores.cards(any())).thenThrow(new IllegalStateException("controlled store directory outage"));
            var blind = bill(context, opened);
            assertThat(blind.storeName()).isNull();
            assertThat(blind.timezone()).isEqualTo("Asia/Taipei");
            state(blind, MyWorkOrderBillVO.PAYABLE, null, 1000L);
            assertThat(pay(context, opened, "PAY").storeOrderNo()).isEqualTo("SO1");
        });
    }

    /** 没有单：项目和商品一起建一张，记顾客本人；看账单不建单；同键回同一条，付清后不再收。 */
    @Test
    void paysEverythingUnbilledInOneOrder() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 2);
            cream(context, opened, 2);
            var seen = bill(context, opened);
            state(seen, MyWorkOrderBillVO.PAYABLE, null, 2600L);
            assertThat(seen.currency()).isEqualTo("TWD");
            assertThat(seen.items()).containsExactly(new Item("SKU", "剪髮", 2, 2000L, Item.UNPAID),
                    new Item("CREAM", "護手霜", 2, 600L, Item.UNPAID));
            assertThat(submissions()).isZero();

            var link = pay(context, opened, seen.revision(), 2600, "PAY");
            assertThat(link.storeOrderNo()).isEqualTo("SO1");
            assertThat(link.payMinor()).isEqualTo(2600);
            assertThat(link.remainingMinor()).isZero();
            assertThat(creates).singleElement().satisfies(command -> {
                assertThat(command.buyerUserNo()).isEqualTo("USR1");
                assertThat(command.operatorNo()).isEqualTo("SYSTEM");
                assertThat(command.benefit().activityMode()).isEqualTo(IndustryStoreOrderPort.Benefit.NONE);
                assertThat(command.benefit().expectedTotalMinor()).isEqualTo(2600);
            });
            assertThat(sql.queryForObject("SELECT CONCAT(frozen_command->>'$.realm',':',frozen_command->>'$.actorNo')"
                    + " FROM bty_service_submission WHERE action='STORE_SALE'", String.class)).isEqualTo("CONSUMER:USR1");
            // 同键重送：建单后服务单版本变了，照旧回同一条
            assertThat(pay(context, opened, seen.revision(), 2600, "PAY")).isEqualTo(link);
            assertThat(creates).hasSize(1);
            assertThat(bill(context, opened).items()).extracting(Item::state).containsOnly(Item.UNPAID);

            retailMoves("SO1", View.PAID, 2600);
            // 通知没到也看得到付清：看账单时问零售
            var paid = bill(context, opened);
            state(paid, MyWorkOrderBillVO.PAID, null, 0L);
            assertThat(paid.paidMinor()).isEqualTo(2600);
            assertThat(paid.items()).extracting(Item::state).containsOnly(Item.PAID);
            conflict(() -> pay(context, opened, paid.revision(), 0, "AGAIN"), BeautyReasons.ALREADY_PAID);
            assertThat(submissions()).isOne();
        });
    }

    /** 柜台已经建了单（含优惠）：付那一张，不另建；付了部分只收余额。 */
    @Test
    void paysTheOrderTheCounterAlreadyMade() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            String order = staffSale(context, opened, "SALE", opened.taskNos());
            // 柜台给了优惠：订单总额 900；又先收了 300 现金
            retail.replaceAll((client, v) -> new View(v.storeOrderNo(), client, v.status(), v.currency(), 900, 300));
            var seen = bill(context, opened);
            state(seen, MyWorkOrderBillVO.PAYABLE, null, 600L);
            assertThat(seen.paidMinor()).isEqualTo(300);
            var link = pay(context, opened, "PAY");
            assertThat(link.storeOrderNo()).isEqualTo(order);
            assertThat(link.payMinor()).isEqualTo(600);
            assertThat(submissions()).isOne();
        });
    }

    /** 有两张未付的：先付早的那张，{@code remainingMinor} 是还剩的；付完再付下一张。 */
    @Test
    void paysSeveralOrdersOldestFirst() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 2);
            String first = staffSale(context, opened, "SALE-1", List.of(taskAt(1)));
            cream(context, opened, 1);
            // 加商品会取消未付的单，重新分两张出
            first = staffSale(context, opened, "SALE-2", List.of(taskAt(1)));
            String second = staffSale(context, opened, "SALE-3", List.of(taskAt(2)));
            var link = pay(context, opened, "PAY");
            assertThat(link).satisfies(found -> {
                assertThat(found.payMinor()).isEqualTo(1300);
                assertThat(found.remainingMinor()).isEqualTo(1000);
            });
            assertThat(link.storeOrderNo()).isEqualTo(first);
            retailMoves(first, View.PAID, 1300);
            assertThat(pay(context, opened, "PAY")).satisfies(found -> {
                assertThat(found.storeOrderNo()).isEqualTo(second);
                assertThat(found.payMinor()).isEqualTo(1000);
                assertThat(found.remainingMinor()).isZero();
                assertThat(found.payUrl()).isNotEqualTo(link.payUrl());
            });
        });
    }

    /** 付完才加项：只收新的；全额退款后不再收。 */
    @Test
    void laterItemsAreBilledAloneAndRefundsAreNotCollectedAgain() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            String first = pay(context, opened, "PAY").storeOrderNo();
            paid(context, first, 1000);
            addItem(context, opened);
            state(bill(context, opened), MyWorkOrderBillVO.PAYABLE, null, 1000L);
            String second = pay(context, opened, "PAY-2").storeOrderNo();
            assertThat(second).isNotEqualTo(first);
            assertThat(creates.getLast().lines()).hasSize(1);
            paid(context, second, 1000);
            refundedInFull(context, second, 1000);
            var after = bill(context, opened);
            state(after, MyWorkOrderBillVO.PAID, null, 0L);
            assertThat(after.paidMinor()).isEqualTo(2000);
            assertThat(after.refundedMinor()).isEqualTo(1000);
            assertThat(after.items()).extracting(Item::state).containsExactly(Item.PAID, Item.REFUNDED);
            refundedInFull(context, first, 1000);
            var none = bill(context, opened);
            state(none, MyWorkOrderBillVO.NONE, null, 0L);
            conflict(() -> pay(context, opened, none.revision(), 0, "NONE"), BeautyReasons.DUE_CHANGED);
        });
    }

    /** 按项退款：退掉的那项标成已退，其余照旧，都不变回待付。 */
    @Test
    void refundingOneItemLeavesTheRestPaid() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            cream(context, opened, 1);
            String order = pay(context, opened, "PAY").storeOrderNo();
            paid(context, order, 1300);
            retailRefundsPieceOf(order, taskAt(1));
            partRefundNotice(context, order, 1300);
            var seen = bill(context, opened);
            state(seen, MyWorkOrderBillVO.PAID, null, 0L);
            assertThat(seen.items()).extracting(Item::skuNo, Item::state).containsExactly(
                    tuple("SKU", Item.REFUNDED),
                    tuple("CREAM", Item.PAID));
        });
    }

    /** 看到的与现在的不一样就不收，也不建单：变价、加了项、零售建单时才发现变价。 */
    @Test
    void staleAmountsAreRefusedWithoutAnOrder() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            var seen = bill(context, opened);
            storePrice = 1200;
            conflict(() -> pay(context, opened, seen.revision(), 1000, "PAY"), BeautyReasons.DUE_CHANGED);
            storePrice = 1000;
            addItem(context, opened);
            conflict(() -> pay(context, opened, seen.revision(), 1000, "PAY"), BeautyReasons.DUE_CHANGED);
            // 金额碰巧对得上，但服务单已经不是看到的那一版
            conflict(() -> pay(context, opened, seen.revision(), 2000, "PAY"), BeautyReasons.DUE_CHANGED);
            assertThat(submissions()).isZero();

            var now = bill(context, opened);
            rejectWith = BizException.of(ErrorCode.PRICE_CHANGED);
            conflict(() -> pay(context, opened, now.revision(), 2000, "PAY"), BeautyReasons.DUE_CHANGED);
            rejectWith = null;
            assertThat(retail).isEmpty();
            assertThat(linkCalls).isEmpty();
            // 重看账单、换新键再付
            assertThat(pay(context, opened, "PAY-2").payMinor()).isEqualTo(2000);
        });
    }

    /** 开关没开：账单照看，付款被拒，不建单、不要链接。 */
    @Test
    void closedUntilTheStoreAllowsIt() {
        business().run(context -> {
            var opened = arrived(context, 1);
            var seen = bill(context, opened);
            state(seen, MyWorkOrderBillVO.STAFF_ONLY, BeautyReasons.CUSTOMER_PAY_OFF, 1000L);
            conflict(() -> pay(context, opened, seen.revision(), 1000, "PAY"), BeautyReasons.CUSTOMER_PAY_OFF);
            staffSale(context, opened, "SALE", opened.taskNos());
            conflict(() -> pay(context, opened, seen.revision(), 1000, "PAY"), BeautyReasons.CUSTOMER_PAY_OFF);
            assertThat(linkCalls).isEmpty();
        });
    }

    /** 合计 0 元：没有能付的，不建单。 */
    @Test
    void zeroTotalGoesToTheCounter() {
        business().run(context -> {
            customersMayPay();
            storePrice = 0;
            var opened = arrived(context, 1);
            var seen = bill(context, opened);
            state(seen, MyWorkOrderBillVO.STAFF_ONLY, BeautyReasons.ZERO_AMOUNT, 0L);
            conflict(() -> pay(context, opened, seen.revision(), 0, "PAY"), BeautyReasons.ZERO_AMOUNT);
            assertThat(submissions()).isZero();
        });
    }

    /** 走试算结账的门店：顾客不能自己建单，柜台建好的可以付。 */
    @Test
    void pricedStoresLetTheCounterMakeTheOrder() {
        business().run(context -> {
            customersMayPay();
            pricedRetail.enabled = true;
            var opened = arrived(context, 1);
            var seen = bill(context, opened);
            state(seen, MyWorkOrderBillVO.STAFF_ONLY, BeautyReasons.CUSTOMER_PAY_OFF, null);
            assertThat(seen.items()).containsExactly(new Item("SKU", "剪髮", 1, null, Item.UNPAID));
            conflict(() -> pay(context, opened, seen.revision(), 1000, "PAY"), BeautyReasons.CUSTOMER_PAY_OFF);
            assertThat(submissions()).isZero();
            String order = staffSale(context, opened, "SALE", opened.taskNos());
            assertThat(pay(context, opened, "PAY").storeOrderNo()).isEqualTo(order);
        });
    }

    /** 预约时线上付的单，到店后在服务单上接着付同一张。 */
    @Test
    void onlinePrepaymentIsTheSameOrder() {
        business().run(context -> {
            customersMayPay();
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            var opened = arrive(context, booked.appointmentNo());
            assertThat(pay(context, opened, "PAY").storeOrderNo()).isEqualTo(booked.payment().storeOrderNo());
            assertThat(submissions()).isZero();
            assertThat(creates).hasSize(1);
        });
    }

    /** 到店时没绑上的预约单，付款时先补挂，不会再建一张。 */
    @Test
    void unattachedPrepaymentIsAttachedBeforePaying() {
        business().run(context -> {
            customersMayPay();
            loseResponse = true;
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            var opened = arrive(context, booked.appointmentNo());
            state(bill(context, opened), MyWorkOrderBillVO.PROCESSING, null, null);
            loseResponse = false;
            var link = pay(context, opened, "PAY");
            assertThat(link.storeOrderNo()).isEqualTo("SO1");
            assertThat(retail).hasSize(1);
            assertThat(submissions()).isZero();
        });
    }

    /** 建单没有回音：显示处理中，两边都不能再建；同键重送认回原来那张。 */
    @Test
    void unknownResultIsNeverBilledTwice() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            var seen = bill(context, opened);
            loseResponse = true;
            conflict(() -> pay(context, opened, seen.revision(), 1000, "PAY"), BeautyReasons.PAYMENT_IN_PROGRESS);
            var waiting = bill(context, opened);
            state(waiting, MyWorkOrderBillVO.PROCESSING, null, null);
            assertThat(waiting.items()).containsExactly(new Item("SKU", "剪髮", 1, null, Item.PROCESSING));
            login(LoginUser.merchant("A", "operator"));
            conflict(() -> resubmit(context, opened.workOrderNo(), "SALE", opened.taskNos()),
                    BeautyReasons.CHECKOUT_IN_PROGRESS);
            loseResponse = false;
            assertThat(pay(context, opened, seen.revision(), 1000, "PAY").storeOrderNo()).isEqualTo("SO1");
            assertThat(retail).hasSize(1);
        });
    }

    /** 零售查不到：待付的显示处理中并说明原因，不报错、不给付。 */
    @Test
    void billSurvivesRetailBeingUnavailable() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            staffSale(context, opened, "SALE", opened.taskNos());
            onRetailRead = () -> { throw new UncheckedIOException(new IOException("controlled")); };
            refundLookupFailure = new UncheckedIOException(new IOException("controlled"));
            var seen = bill(context, opened);
            state(seen, MyWorkOrderBillVO.PROCESSING, BeautyReasons.DEPENDENCY_UNAVAILABLE, null);
            assertThat(seen.items()).containsExactly(new Item("SKU", "剪髮", 1, null, Item.UNPAID));
            conflict(() -> pay(context, opened, seen.revision(), 1000, "PAY"), BeautyReasons.DEPENDENCY_UNAVAILABLE);
        });
    }

    /** 零售正用别的方式收这张单：说「正在付款」，不是零售的错误码；收完或放开后能接着付同一张。 */
    @Test
    void collectionInProgressIsReported() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            for (var code : List.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS,
                    ErrorCode.STORE_ORDER_COLLECTION_PENDING, ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS)) {
                refuseLink = BizException.of(code);
                conflict(() -> pay(context, opened, "PAY"), BeautyReasons.PAYMENT_IN_PROGRESS);
            }
            refuseLink = null;
            assertThat(pay(context, opened, "PAY").storeOrderNo()).isEqualTo("SO1");
            assertThat(retail).hasSize(1);
        });
    }

    /** 别人的、不存在的一模一样；散客单认领之后才看得到，单照旧挂在认领的账号上。 */
    @Test
    void onlyTheCustomerOrTheClaimedGuestCanSeeIt() {
        business().withPropertyValues("shop.member.guest.credential-key=" + KEY).run(context -> {
            customersMayPay();
            login(LoginUser.merchant("A", "operator"));
            String guest = context.getBean(GuestRegistrationService.class).registerGuest("E", "S", "A",
                    new RegisterGuestReq("+886912345678", "林小姐", true), "GUEST").guestNo();
            var opened = context.getBean(ReceptionService.class).receiveWalkIn("E", "S", "A", new ReceiveWalkInReq("S",
                    null, guest, List.of(new AppointmentItemReq("SKU", 1)), List.of(), start), "WALKIN").workOrder();
            var service = context.getBean(CustomerCheckoutService.class);
            missing(() -> bill(context, opened));
            missing(() -> pay(context, opened, 0, 1000, "PAY"));

            claimed(guest, "USR1");
            seed("bty_guest_claim_receipt", "store_no", "S", "guest_no", guest, "claim_revision", 2,
                    "user_no", "USR1", "owner_receipt_hash", "f".repeat(64), "recorded_at", start.toLocalDateTime());
            assertThat(pay(context, opened, "PAY").payMinor()).isEqualTo(1000);
            assertThat(creates.getLast().buyerUserNo()).isEqualTo("USR1");

            customer("USR2");
            for (String number : List.of(opened.workOrderNo(), "BTWO-NONE")) {
                missing(() -> service.bill("USR2", number));
                missing(() -> service.pay("USR2", new PayMyWorkOrderReq(number, 0L, 1000L), "PAY"));
            }
            assertThat(retail).hasSize(1);
        });
    }

    /** 柜台建单还在路上，顾客来付：不另建，等它建好再付同一张；反过来柜台也抢不进来。 */
    @Test
    void neitherSideMakesASecondOrderWhileTheOtherIsPlacing() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 1);
            var seen = bill(context, opened);
            var inside = new AtomicReference<Throwable>();
            onCreate = command -> {
                onCreate = again -> { };
                loseResponse = true;
                try {
                    pay(context, opened, seen.revision(), 1000, "PAY");
                } catch (Throwable refused) {
                    inside.set(refused);
                }
                loseResponse = false;
                login(LoginUser.merchant("A", "operator"));
            };
            String order = staffSale(context, opened, "SALE", opened.taskNos());
            assertThat(BeautyReasons.reasonOf((BizException) inside.get())).isEqualTo(BeautyReasons.PAYMENT_IN_PROGRESS);
            assertThat(submissions()).isOne();
            assertThat(pay(context, opened, "PAY").storeOrderNo()).isEqualTo(order);
            assertThat(retail).hasSize(1);
        });
    }

    /** 真的同时来：不论谁先，只有一张单，顾客最后付的就是它。 */
    @Test
    void racingWithTheCounterLeavesOneOrder() {
        business().run(context -> {
            customersMayPay();
            var opened = arrived(context, 2);
            var seen = bill(context, opened);
            var go = new CountDownLatch(1);
            var staff = CompletableFuture.runAsync(() -> racing(go, () ->
                    staffSale(context, opened, "SALE", opened.taskNos())));
            var mine = CompletableFuture.runAsync(() -> racing(go, () ->
                    pay(context, opened, seen.revision(), 2000, "PAY")));
            var twin = CompletableFuture.runAsync(() -> racing(go, () ->
                    pay(context, opened, seen.revision(), 2000, "PAY-2")));
            go.countDown();
            CompletableFuture.allOf(staff, mine, twin).join();
            assertThat(retail).hasSize(1);
            assertThat(submissions()).isOne();
            assertThat(pay(context, opened, "PAY").storeOrderNo()).isEqualTo("SO1");
        });
    }

    /** 撞上了只能是说得出的冲突。 */
    private static void racing(CountDownLatch go, ThrowingCallable action) {
        try {
            go.await();
            action.call();
        } catch (BizException refused) {
            assertThat(refused.errorCode()).isEqualTo(ErrorCode.CONFLICT);
        } catch (Throwable unexpected) {
            throw new AssertionError(unexpected);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
