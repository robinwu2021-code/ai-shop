package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.ServiceHistoryVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.service.ServiceHistoryService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.member.GuestRegistrationPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Proxy;
import java.util.List;

/** 会员与顾客本人的服务历史（TDD-美业当日概览与服务历史 AC6–AC8、AC11；真实 MySQL）。会员 M1 的账号是 USR1。 */
class ServiceHistoryIT extends StoreSaleFixture {
    private PageData<ServiceHistoryVO> member(ApplicationContext context, int page, int size) {
        login(LoginUser.merchant("A", "operator"));
        return context.getBean(ServiceHistoryService.class).ofMember("E", "S", "A", "M1", page, size);
    }

    private static List<String> numbers(PageData<ServiceHistoryVO> page) {
        return page.records().stream().map(ServiceHistoryVO::workOrderNo).toList();
    }

    /** 现场开一张单并送审给会员 M1。 */
    private String sold(ApplicationContext context, String key) {
        var root = open(context, 1, "OPEN" + key);
        submit(context, root, "SALE" + key, root.taskNos().getFirst());
        return root.workOrderNo();
    }

    private String walkIn(ApplicationContext context, String key) {
        return open(context, 1, "OPEN" + key).workOrderNo();
    }

    /** 服务单登记的是访客。 */
    private String guest(String workOrderNo, String guestNo) {
        sql.update("UPDATE bty_work_order SET identity_kind='GUEST',identity_ref=? WHERE work_order_no=?", guestNo,
                workOrderNo);
        return workOrderNo;
    }

    private static void forbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    /** AC6：做了什么、谁做的、做到哪一步、付了多少；预约时线上付的也在。 */
    @Test
    void showsWhatWasDoneByWhomAndWhatWasPaid() {
        withTechnician().run(context -> {
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            String order = booked.payment().storeOrderNo();
            paid(context, order, 1000);
            clockAt = start.toInstant();
            var opened = arrive(context, booked.appointmentNo());
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);

            assertThat(member(context, 1, 20).records()).singleElement().satisfies(row -> {
                assertThat(row.workOrderNo()).isEqualTo(opened.workOrderNo());
                assertThat(row.appointmentNo()).isEqualTo(booked.appointmentNo());
                assertThat(row.storeNo()).isEqualTo("S");
                assertThat(row.status()).isEqualTo(BtyWorkOrder.SERVICE_FINISHED);
                assertThat(row.items()).singleElement().satisfies(item -> {
                    assertThat(item.skuNo()).isEqualTo("SKU");
                    assertThat(item.status()).isEqualTo(BtyServiceTask.DONE);
                    assertThat(item.doneQty()).isEqualByComparingTo("1");
                    assertThat(item.startedAt()).isEqualTo(start.toInstant().plusSeconds(60));
                    assertThat(item.finishedAt()).isEqualTo(start.toInstant().plusSeconds(1200));
                    assertThat(item.personnelNos()).containsExactly("P1");
                });
                assertThat(row.orders()).containsExactly(
                        new ServiceHistoryVO.Order(order, View.PAID, "TWD", 1000L, 1000L, 0L));
            });
        });
    }

    /** AC6、AC7：他本人的、他认领的访客的、结账时选了他的都算；没认领的访客、没成的结账、作废的、别家店的不算。 */
    @Test
    void belongsToTheMemberByIdentityClaimOrCheckout() {
        business().run(context -> {
            String own = walkIn(context, "OWN");
            String claimed = guest(walkIn(context, "CLAIMED"), "G1");
            seed("bty_guest_claim_receipt", "store_no", "S", "guest_no", "G1", "claim_revision", 1L, "user_no", "USR1",
                    "owner_receipt_hash", "a".repeat(64), "recorded_at", T0);
            String atCheckout = guest(sold(context, "CHECKOUT"), "G2");
            guest(walkIn(context, "STRANGER"), "G3");
            String cancelled = guest(sold(context, "CANCELLED"), "G4");
            sql.update("UPDATE bty_service_submission SET trade_state=? WHERE work_order_no=? AND action='STORE_SALE'",
                    TradeState.CANCELLED, cancelled);
            sql.update("UPDATE bty_work_order SET status='VOIDED' WHERE work_order_no=?", walkIn(context, "VOIDED"));
            sql.update("UPDATE bty_work_order SET store_no='S2' WHERE work_order_no=?", walkIn(context, "OTHER"));

            assertThat(numbers(member(context, 1, 20))).containsExactly(atCheckout, claimed, own);
        });
    }

    /** AC8：看不了订单的人没有金额；零售查不到时记录照样在，只剩单号与本地已知的；没有看顾客权限的 403。 */
    @Test
    void moneyNeedsPermissionAndRetail() {
        business().run(context -> {
            sold(context, "ONE");
            sourceAllowed = false;
            assertThat(member(context, 1, 20).records()).singleElement()
                    .satisfies(row -> assertThat(row.orders()).isNull());
            sourceAllowed = true;
            onRetailRead = () -> { throw new IllegalStateException("retail down"); };
            assertThat(member(context, 1, 20).records()).singleElement().satisfies(row -> assertThat(row.orders())
                    .singleElement().satisfies(order -> {
                        assertThat(order.storeOrderNo()).startsWith("SO");
                        assertThat(order.totalMinor()).isNull();
                    }));
            customerAllowed = false;
            forbidden(() -> member(context, 1, 20));
        });
    }

    /** 从新到旧分页；一页一行与一页四行，行业库查询次数相同，零售只读一次。 */
    @Test
    void pagesAreReadInAFixedNumberOfQueries() {
        business().run(context -> {
            var all = List.of(sold(context, "1"), sold(context, "2"), sold(context, "3"), sold(context, "4"));
            assertThat(numbers(member(context, 1, 20))).isEqualTo(all.reversed());
            var second = member(context, 2, 3);
            assertThat(numbers(second)).containsExactly(all.getFirst());
            assertThat(second.total()).isEqualTo(4);

            retailLists.set(0);
            int one = queries(context, () -> member(context, 1, 1));
            assertThat(retailLists).hasValue(1);
            int four = queries(context, () -> member(context, 1, 20));
            assertThat(retailLists).hasValue(2);
            assertThat(four).isEqualTo(one);
        });
    }

    private List<GuestRegistrationPort.CurrentClaim> claims = List.of();

    private ApplicationContextRunner withClaims() {
        return business().withBean(GuestRegistrationPort.class, () -> (GuestRegistrationPort) Proxy.newProxyInstance(
                GuestRegistrationPort.class.getClassLoader(), new Class<?>[] {GuestRegistrationPort.class},
                (proxy, method, args) -> {
                    if (!"currentClaims".equals(method.getName())) throw new AssertionError(method.getName());
                    outside();
                    return claims;
                }));
    }

    /** AC11：顾客看到本人的与此刻认领着的，跨门店；结账时被店员选中的不算；没有技师编号；别人与店员看不到。 */
    @Test
    void customerSeesOnlyHisOwn() {
        withClaims().run(context -> {
            String own = sold(context, "OWN");
            String elsewhere = walkIn(context, "ELSEWHERE");
            sql.update("UPDATE bty_work_order SET store_no='S2' WHERE work_order_no=?", elsewhere);
            String claimed = guest(walkIn(context, "CLAIMED"), "G1");
            guest(sold(context, "PICKED"), "G2");
            claims = List.of(new GuestRegistrationPort.CurrentClaim("E", "S", "G1", "USR1", 1));
            var service = context.getBean(ServiceHistoryService.class);

            login(LoginUser.consumer("USR1", "customer"));
            var mine = service.mine("USR1", 1, 20);
            assertThat(numbers(mine)).containsExactly(claimed, elsewhere, own);
            assertThat(mine.records()).allSatisfy(row -> assertThat(row.items()).singleElement()
                    .satisfies(item -> assertThat(item.personnelNos()).isNull()));
            assertThat(mine.records().getLast().orders()).singleElement()
                    .satisfies(order -> assertThat(order.totalMinor()).isEqualTo(1000));

            claims = List.of();
            assertThat(numbers(service.mine("USR1", 1, 20))).containsExactly(elsewhere, own);
            forbidden(() -> service.mine("USR2", 1, 20));
            login(LoginUser.consumer("USR2", "other"));
            assertThat(service.mine("USR2", 1, 20).records()).isEmpty();
            login(LoginUser.merchant("A", "operator"));
            forbidden(() -> service.mine("A", 1, 20));
        });
    }
}
