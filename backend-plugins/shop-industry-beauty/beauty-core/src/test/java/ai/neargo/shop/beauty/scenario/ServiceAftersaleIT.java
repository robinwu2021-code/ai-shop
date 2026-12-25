package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.ApproveServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CloseServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.RejectServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleActionReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleQuoteVO;
import ai.neargo.shop.beauty.dto.ServiceAftersaleVO;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.ServiceAftersaleService;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.approval.LightApprovalPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryTerminalRefundPort;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 做过的服务项目退款或补做（TDD-美业售后与按量退 AC1–AC11；真实 MySQL、占用引擎，零售与审批是受控的假端口）。 */
class ServiceAftersaleIT extends StoreSaleFixture {
    private static final String REASON = "敏感";
    private final Refunds refunds = new Refunds();
    private final Approvals approvals = new Approvals();

    // ------------------------------------------------------------------ 额度与默认金额

    /** AC2：做了四分之一，默认退没做的四分之三，向下取到整元；做完的默认 0。 */
    @Test
    void defaultAmountFollowsTheUndonePart() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            var quote = quote(context, order, taskAt(1));
            assertThat(quote.currency()).isEqualTo("TWD");
            assertThat(quote.paidMinor()).isEqualTo(1000);
            assertThat(quote.refundableMinor()).isEqualTo(1000);
            assertThat(quote.suggestedMinor()).isEqualTo(700);
            assertThat(quote.autoApproved()).isFalse();
            assertThat(quote.openAftersaleNo()).isNull();
        });
    }

    @Test
    void finishedServiceSuggestsNothing() {
        aftersale().run(context -> {
            var order = served(context, null);
            assertThat(quote(context, order, taskAt(1)).suggestedMinor()).isZero();
            assertThat(quote(context, order, taskAt(1)).refundableMinor()).isEqualTo(1000);
        });
    }

    /** AC1：还没做完的不能提。 */
    @Test
    void unfinishedServiceIsRefused() {
        aftersale().run(context -> {
            var order = paidWorkOrder(context, 1);
            conflict(() -> quote(context, order, taskAt(1)), ServiceAftersaleService.TASK_UNFINISHED);
            startAt(context, order.workOrderNo(), taskAt(1), 1);
            conflict(() -> apply(context, "A", order, 500L, "K"), ServiceAftersaleService.TASK_UNFINISHED);
        });
    }

    // ------------------------------------------------------------------ 申请、审批

    /** AC4、AC5、AC6：前台提、店长改了金额批，批准即按金额退，没开工的同款照做。 */
    @Test
    void handlerApprovesWithAnotherAmountAndMoneyGoesBack() {
        aftersale().run(context -> {
            var order = paidWorkOrder(context, 2);
            stopFirst(context, order, "0.25");
            var applied = apply(context, "A", order, 700L, "K");
            assertThat(applied.status()).isEqualTo("APPLIED");
            assertThat(applied.approval().status()).isEqualTo("PENDING");
            assertThat(applied.mine()).isTrue();
            assertThat(refunds.calls).isEmpty();

            var done = approve(context, applied, 500L);
            assertThat(done.status()).isEqualTo("REFUNDED");
            assertThat(done.refundedMinor()).isEqualTo(500);
            assertThat(done.approval().status()).isEqualTo("APPROVED");
            assertThat(done.refundLegs()).singleElement().satisfies(leg -> assertThat(leg.amountMinor()).isEqualTo(500));
            assertThat(refunds.calls).singleElement().satisfies(call -> {
                assertThat(call.lines()).isNull();
                assertThat(call.amountMinor()).isEqualTo(500);
                assertThat(call.operatorNo()).isEqualTo("B");
                assertThat(call.requestKey()).isEqualTo(applied.aftersaleNo() + "-1");
            });
            partRefundNotice(context, "SO1", 2000);
            assertThat(taskStatus(taskAt(2))).isEqualTo("PENDING");
        });
    }

    /** AC4、AC11：有权限的人提了就退；同键重发回同一张、只退一次，换了内容冲突。 */
    @Test
    void handlerRefundsAtOnceAndReplayIsHarmless() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            aftersaleHandlers = Set.of("A");
            var first = apply(context, "A", order, 700L, "K");
            assertThat(first.status()).isEqualTo("REFUNDED");
            assertThat(first.approval().status()).isEqualTo("APPROVED");
            var again = apply(context, "A", order, 700L, "K");
            assertThat(again.aftersaleNo()).isEqualTo(first.aftersaleNo());
            assertThat(refunds.calls).hasSize(1);
            refused(() -> apply(context, "A", order, 600L, "K"), ErrorCode.CONFLICT);
            assertThat(count("SELECT COUNT(*) FROM bty_service_aftersale")).isOne();
        });
    }

    /** AC5：没批要写原因，申请人看得到；之后可以再提。 */
    @Test
    void rejectedApplicationIsClosedWithTheReason() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            var applied = apply(context, "A", order, 700L, "K");
            login(LoginUser.merchant("B", "manager"));
            service(context).reject("E", "S", "B",
                    new RejectServiceAftersaleReq(applied.aftersaleNo(), applied.revision(), "已送贈品"));
            login(LoginUser.merchant("A", "operator"));
            var closed = service(context).get("E", "S", "A", applied.aftersaleNo());
            assertThat(closed.status()).isEqualTo("CLOSED");
            assertThat(closed.approval().comment()).isEqualTo("已送贈品");
            assertThat(refunds.calls).isEmpty();
            assertThat(apply(context, "A", order, 700L, "K2").status()).isEqualTo("APPLIED");
        });
    }

    /** AC4：没有权限的不能批；提的时候还没权限的，拿到权限也不能批自己的。 */
    @Test
    void applicantCannotApproveOwnApplication() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            var applied = apply(context, "A", order, 700L, "K");
            var request = new ApproveServiceAftersaleReq(applied.aftersaleNo(), applied.revision(), 700L);
            refused(() -> service(context).approve("E", "S", "A", request), ErrorCode.FORBIDDEN);
            aftersaleHandlers = Set.of("A", "B");
            conflict(() -> service(context).approve("E", "S", "A", request), ServiceAftersaleService.OWN_APPLICATION);
            assertThat(refunds.calls).isEmpty();
            assertThat(status()).isEqualTo("APPLIED");
        });
    }

    /** AC3、AC11：同一项一次只有一张没了结的；退过的占着额度，超了提不了也批不了。 */
    @Test
    void refundsOfOneServiceNeverExceedWhatWasPaid() {
        aftersale().run(context -> {
            var order = paidWorkOrder(context, 2);
            stopFirst(context, order, "0.25");
            conflict(() -> apply(context, "A", order, 1100L, "K0"), ServiceAftersaleService.REFUND_EXCEEDS);
            var applied = apply(context, "A", order, 700L, "K1");
            conflict(() -> apply(context, "A", order, 100L, "K2"), ServiceAftersaleService.AFTERSALE_OPEN);
            conflict(() -> approve(context, applied, 1100L), ServiceAftersaleService.REFUND_EXCEEDS);
            assertThat(approvals.latest("MAIN", "BEAUTY_SERVICE_AFTERSALE", applied.aftersaleNo()).orElseThrow()
                    .status()).isEqualTo("PENDING");
            approve(context, applied, 700L);
            login(LoginUser.merchant("A", "operator"));
            assertThat(quote(context, order, taskAt(1)).refundableMinor()).isEqualTo(300);
            conflict(() -> apply(context, "A", order, 400L, "K3"), ServiceAftersaleService.REFUND_EXCEEDS);
            assertThat(apply(context, "A", order, 300L, "K4").status()).isEqualTo("APPLIED");
        });
    }

    /** 台币只能退整元；照片只认本店上传的。 */
    @Test
    void amountAndImagesAreChecked() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            refused(() -> apply(context, "A", order, 750L, "K1"), ErrorCode.BAD_REQUEST);
            refused(() -> apply(context, "A", order, null, "K2"), ErrorCode.BAD_REQUEST);
            refused(() -> service(context).create("E", "S", "A", new CreateServiceAftersaleReq(order.workOrderNo(),
                    taskAt(1), "REFUND", 700L, REASON, List.of("E/OTHER/aftersale/1.jpg")), "K3"),
                    ErrorCode.BAD_REQUEST);
            var applied = service(context).create("E", "S", "A", new CreateServiceAftersaleReq(order.workOrderNo(),
                    taskAt(1), "REFUND", 700L, REASON, List.of("E/S/aftersale/1.jpg")), "K4");
            assertThat(applied.images()).singleElement()
                    .satisfies(image -> assertThat(image.assetKey()).isEqualTo("E/S/aftersale/1.jpg"));
        });
    }

    /** 台币实付带零头：这一份与默认金额都向下取到整元，零头退不了。 */
    @Test
    void oddCentsOfTaiwanDollarsAreCutOff() {
        storePrice = 1099;
        aftersale().run(context -> {
            var order = served(context, "0.25");
            var quote = quote(context, order, taskAt(1));
            assertThat(quote.paidMinor()).isEqualTo(1000);
            assertThat(quote.refundableMinor()).isEqualTo(1000);
            assertThat(quote.suggestedMinor()).isEqualTo(700);
            refused(() -> apply(context, "A", order, 1099L, "K1"), ErrorCode.BAD_REQUEST);
            refused(() -> apply(context, "A", order, 1L, "K2"), ErrorCode.BAD_REQUEST);
            assertThat(apply(context, "A", order, 1000L, "K3").status()).isEqualTo("APPLIED");
        });
    }

    /** 实付不到一元：没有能退的。 */
    @Test
    void lessThanOneTaiwanDollarIsNothingToRefund() {
        storePrice = 99;
        aftersale().run(context -> {
            var quote = quote(context, served(context, "0.25"), taskAt(1));
            assertThat(quote.paidMinor()).isZero();
            assertThat(quote.refundableMinor()).isZero();
            assertThat(quote.suggestedMinor()).isZero();
        });
    }

    /** 台币以外的币种收得到最小单位，不取整。 */
    @Test
    void otherCurrenciesKeepTheirCents() {
        storePrice = 1099;
        aftersale().run(context -> {
            var order = served(context, "0.25");
            retail.replaceAll((client, v) -> new IndustryStoreOrderPort.View(v.storeOrderNo(), client, v.status(),
                    "CNY", v.totalMinor(), v.paidMinor(), v.refundedMinor()));
            var quote = quote(context, order, taskAt(1));
            assertThat(quote.currency()).isEqualTo("CNY");
            assertThat(quote.paidMinor()).isEqualTo(1099);
            assertThat(quote.refundableMinor()).isEqualTo(1099);
            assertThat(quote.suggestedMinor()).isEqualTo(824);
            assertThat(apply(context, "A", order, 1099L, "K").appliedMinor()).isEqualTo(1099);
        });
    }

    // ------------------------------------------------------------------ 退款结果

    /** AC6：开了工一点没做的按份退；同意的金额与这一份不同时，零售不退，改按金额退。 */
    @Test
    void untouchedServiceIsRefundedByLineUnlessAmountDiffers() {
        aftersale().run(context -> {
            var order = served(context, "0");
            aftersaleHandlers = Set.of("A");
            assertThat(quote(context, order, taskAt(1)).suggestedMinor()).isEqualTo(1000);
            assertThat(apply(context, "A", order, 1000L, "K").status()).isEqualTo("REFUNDED");
            assertThat(refunds.calls).singleElement().satisfies(call -> assertThat(call.lines()).hasSize(1));
        });
    }

    @Test
    void partOfAnUntouchedServiceFallsBackToAmount() {
        aftersale().run(context -> {
            var order = served(context, "0");
            aftersaleHandlers = Set.of("A");
            assertThat(apply(context, "A", order, 600L, "K").status()).isEqualTo("REFUNDED");
            assertThat(refunds.calls).extracting(call -> call.lines() == null).containsExactly(false, true);
            assertThat(refunds.done.values()).singleElement()
                    .satisfies(view -> assertThat(view.amountMinor()).isEqualTo(600));
        });
    }

    /** AC7：没退成的看得到原因，重试只退剩下的；原来那笔后来退成了就不再退。 */
    @Test
    void failedRefundIsRetriedWithTheRest() {
        aftersale().run(context -> {
            var order = served(context, "0");
            aftersaleHandlers = Set.of("A");
            refunds.failedMinor = 400;
            var failed = apply(context, "A", order, 1000L, "K");
            assertThat(failed.status()).isEqualTo("REFUND_FAILED");
            assertThat(failed.refundedMinor()).isEqualTo(600);
            assertThat(failed.failureCode()).isEqualTo("CHANNEL");
            refunds.failedMinor = 0;
            var retried = service(context).retry("E", "S", "A",
                    new ServiceAftersaleActionReq(failed.aftersaleNo(), failed.revision()));
            assertThat(retried.status()).isEqualTo("REFUNDED");
            assertThat(retried.refundedMinor()).isEqualTo(1000);
            assertThat(refunds.calls).hasSize(2);
            assertThat(refunds.calls.getLast().lines()).isNull();
            assertThat(refunds.calls.getLast().amountMinor()).isEqualTo(400);
            assertThat(refunds.calls.getLast().requestKey()).endsWith("-2");
        });
    }

    /** 第三批 AC1、AC3：要刷卡退的带申请号，App 接着做这一笔；零售没给、或一时查不到时照常看得到明细。 */
    @Test
    void cardRefundCanBeContinuedFromTheAftersale() {
        var attempts = new ArrayList<IndustryTerminalRefundPort.Attempt>();
        var broken = new java.util.concurrent.atomic.AtomicBoolean();
        refunds.processing = true;
        refunds.cardPayment = "PAY1";
        aftersale().withBean(IndustryTerminalRefundPort.class, () -> (entity, store, order, refund) -> {
            if (broken.get()) throw new IllegalStateException("controlled outage");
            assertThat(List.of(entity, store, order, refund)).containsExactly("E", "S", "SO1", "RF1");
            return attempts;
        }).run(context -> {
            var order = served(context, "0.25");
            aftersaleHandlers = Set.of("A");
            var applied = apply(context, "A", order, 700L, "K");
            assertThat(applied.status()).isEqualTo("REFUNDING");
            assertThat(applied.refundLegs()).singleElement()
                    .satisfies(leg -> assertThat(leg.refundAttemptNo()).isNull());

            attempts.add(new IndustryTerminalRefundPort.Attempt("PAY1", "RA1", IndustryTerminalRefundPort.PREPARED));
            assertThat(service(context).get("E", "S", "A", applied.aftersaleNo()).refundLegs()).singleElement()
                    .satisfies(leg -> {
                        assertThat(leg.refundAttemptNo()).isEqualTo("RA1");
                        assertThat(leg.attemptStatus()).isEqualTo("PREPARED");
                        assertThat(leg.payOrderNo()).isEqualTo("PAY1");
                    });
            broken.set(true);
            assertThat(service(context).get("E", "S", "A", applied.aftersaleNo()).refundLegs()).singleElement()
                    .satisfies(leg -> {
                        assertThat(leg.outcome()).isEqualTo("TERMINAL_REQUIRED");
                        assertThat(leg.refundAttemptNo()).isNull();
                    });
            assertThat(refunds.calls).hasSize(1);
        });
    }

    @Test
    void lateSuccessIsNotRefundedAgain() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            aftersaleHandlers = Set.of("A");
            refunds.failedMinor = 700;
            var failed = apply(context, "A", order, 700L, "K");
            refunds.failedMinor = 0;
            refunds.settle();
            var retried = service(context).retry("E", "S", "A",
                    new ServiceAftersaleActionReq(failed.aftersaleNo(), failed.revision()));
            assertThat(retried.status()).isEqualTo("REFUNDED");
            assertThat(refunds.calls).hasSize(1);
        });
    }

    /** 零售明确不退的（如储值付款不能只退一部分）记没退成，不挂着。 */
    @Test
    void definiteRefusalIsShownAsFailed() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            aftersaleHandlers = Set.of("A");
            refunds.failure = BizException.of(ErrorCode.SV_PARTIAL_REFUND);
            var failed = apply(context, "A", order, 700L, "K");
            assertThat(failed.status()).isEqualTo("REFUND_FAILED");
            assertThat(failed.failureCode()).isEqualTo("SV_PARTIAL_REFUND");
            assertThat(failed.refundedMinor()).isZero();
        });
    }

    /** AC7：退款的答复丢了，恢复任务用原来的键和批准人补上，不会退两次。 */
    @Test
    void lostRefundResponseIsRecoveredWithTheSameKey() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            var applied = apply(context, "A", order, 700L, "K");
            refunds.loseResponse = true;
            assertThat(approve(context, applied, 700L).status()).isEqualTo("REFUNDING");
            refunds.loseResponse = false;
            runRecoveryJob(context);
            assertThat(status()).isEqualTo("REFUNDING"); // 还没到一分钟
            clockAt = clockAt.plusSeconds(61);
            runRecoveryJob(context);
            assertThat(status()).isEqualTo("REFUNDED");
            assertThat(refunds.calls).hasSize(2).allSatisfy(call -> assertThat(call.operatorNo()).isEqualTo("B"));
            assertThat(refunds.done).hasSize(1);
        });
    }

    /** AC7：通道还没回结果的停在退款中，之后看详情就知道退成了。 */
    @Test
    void processingRefundSettlesWhenViewed() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            aftersaleHandlers = Set.of("A");
            refunds.processing = true;
            var going = apply(context, "A", order, 700L, "K");
            assertThat(going.status()).isEqualTo("REFUNDING");
            refunds.settle();
            assertThat(service(context).get("E", "S", "A", going.aftersaleNo()).status()).isEqualTo("REFUNDED");
            assertThat(refunds.calls).hasSize(1);
        });
    }

    // ------------------------------------------------------------------ 补做、可见范围、履约

    /** AC8：补做不碰钱也不占时段，做好了点一下。 */
    @Test
    void redoIsOnlyRecorded() {
        aftersale().run(context -> {
            var order = served(context, null);
            int reserved = reserved();
            var applied = service(context).create("E", "S", "A", new CreateServiceAftersaleReq(order.workOrderNo(),
                    taskAt(1), "REDO", null, REASON, List.of()), "K");
            var pending = approve(context, applied, null);
            assertThat(pending.status()).isEqualTo("REDO_PENDING");
            login(LoginUser.merchant("A", "operator"));
            assertThat(service(context).list("E", "S", "A", true, null)).hasSize(1);
            var done = service(context).complete("E", "S", "A",
                    new ServiceAftersaleActionReq(pending.aftersaleNo(), pending.revision()));
            assertThat(done.status()).isEqualTo("REDO_DONE");
            assertThat(done.redoneAt()).isNotNull();
            assertThat(service(context).list("E", "S", "A", true, null)).isEmpty();
            assertThat(service(context).list("E", "S", "A", false, order.workOrderNo())).hasSize(1);
            assertThat(refunds.calls).isEmpty();
            assertThat(reserved()).isEqualTo(reserved);
        });
    }

    /** AC9：技师只能给自己做的提，只看得到自己提的。 */
    @Test
    void technicianSeesOnlyOwnApplications() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            var byDesk = apply(context, "A", order, 100L, "K");
            approve(context, byDesk, 100L);
            allowed = false; // 没有管预约的权限
            login(LoginUser.merchant("T", "technician"));
            refused(() -> service(context).get("E", "S", "T", byDesk.aftersaleNo()), ErrorCode.NOT_FOUND);
            assertThat(service(context).list("E", "S", "T", false, null)).isEmpty();
            linkedPersonnel = "P2";
            refused(() -> apply(context, "T", order, 100L, "K2"), ErrorCode.FORBIDDEN);
            linkedPersonnel = "P1";
            var own = apply(context, "T", order, 100L, "K3");
            assertThat(own.status()).isEqualTo("APPLIED");
            assertThat(service(context).list("E", "S", "T", true, null)).singleElement()
                    .satisfies(row -> assertThat(row.aftersaleNo()).isEqualTo(own.aftersaleNo()));
        });
    }

    /** AC10：提前结束、只做了一部分的按整份记履约，零售那边到完成。 */
    @Test
    void partlyDoneServiceIsReportedAsWhole() {
        aftersale().run(context -> {
            pricedRetail.enabled = true;
            pricedRetail.concession = 200;
            var booked = book(context, 1, CreateMyAppointmentReq.AT_STORE, "BOOK");
            var order = arrive(context, booked.appointmentNo());
            login(LoginUser.merchant("A", "operator"));
            resubmit(context, order.workOrderNo(), "SALE", List.of(taskAt(1)));
            paid(context, "SO1", 800);
            stopFirst(context, order, "0.25");
            assertThat(pricedRetail.fulfilled).singleElement().satisfies(command ->
                    assertThat(command.lines().getFirst().cumulativeQty()).isEqualByComparingTo("1"));
            assertThat(pricedRetail.subOrderStatus(pricedRetail.order("SO1"))).isEqualTo("COMPLETED");
            // 会员价等优惠摊到这一项之后付了多少，就按多少算
            assertThat(quote(context, order, taskAt(1)).paidMinor()).isEqualTo(800);
            assertThat(quote(context, order, taskAt(1)).suggestedMinor()).isEqualTo(600);
        });
    }

    // ------------------------------------------------------------------ 不再处理、金额权限、审计（TDD-美业业绩归属与售后不再处理）

    private ServiceAftersaleVO close(ApplicationContext context, String actor, ServiceAftersaleVO row) {
        return service(context).close("E", "S", actor,
                new CloseServiceAftersaleReq(row.aftersaleNo(), row.revision(), "已在櫃台退現金"));
    }

    /** 没退成的可以不再处理，原因看得到；之后能再申请，额度只扣真退掉的；按份退失败过的不再按份退。 */
    @Test
    void failedRefundIsClosedAndTheServiceCanBeAppliedAgain() {
        aftersale().run(context -> {
            var order = served(context, "0");
            aftersaleHandlers = Set.of("A");
            refunds.failedMinor = 400;
            var failed = apply(context, "A", order, 1000L, "K");
            assertThat(quote(context, order, taskAt(1)).refundableMinor()).isEqualTo(400);
            var closed = close(context, "A", failed);
            assertThat(closed.status()).isEqualTo("CLOSED");
            assertThat(closed.closeReason()).isEqualTo("已在櫃台退現金");
            assertThat(closed.refundedMinor()).isEqualTo(600);
            assertThat(service(context).list("E", "S", "A", true, null)).isEmpty();
            refused(() -> close(context, "A", closed), ErrorCode.CONFLICT);

            refunds.failedMinor = 0;
            assertThat(quote(context, order, taskAt(1)).refundableMinor()).isEqualTo(400);
            conflict(() -> apply(context, "A", order, 500L, "K2"), ServiceAftersaleService.REFUND_EXCEEDS);
            assertThat(apply(context, "A", order, 400L, "K3").status()).isEqualTo("REFUNDED");
            assertThat(refunds.calls.getLast().lines()).isNull();
        });
    }

    /** 零售后来退成了、还在退的，照实记下来，不标成不再处理。 */
    @Test
    void refundThatMovedOnIsNotClosed() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            aftersaleHandlers = Set.of("A");
            refunds.failedMinor = 700;
            var failed = apply(context, "A", order, 700L, "K");
            refunds.settle();
            var row = close(context, "A", failed);
            assertThat(row.status()).isEqualTo("REFUNDED");
            assertThat(row.refundedMinor()).isEqualTo(700);
            assertThat(row.closeReason()).isNull();
            assertThat(audits).noneMatch(entry -> entry.startsWith("BEAUTY_AFTERSALE_CLOSE"));
        });
    }

    /** 只有能处理售后的能标，只能标没退成的。 */
    @Test
    void onlyHandlersCloseAndOnlyFailedRefunds() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            var applied = apply(context, "A", order, 700L, "K");
            refused(() -> close(context, "A", applied), ErrorCode.FORBIDDEN);
            aftersaleHandlers = Set.of("A");
            refused(() -> close(context, "A", applied), ErrorCode.CONFLICT);
        });
    }

    /** 看不了订单又不处理售后的，只看得到自己提的金额。 */
    @Test
    void amountsAreHiddenFromThoseWhoCannotSeeOrders() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            var done = approve(context, apply(context, "A", order, 700L, "K"), 700L);
            sourceAllowed = false;
            login(LoginUser.merchant("C", "receptionist"));
            var seen = service(context).get("E", "S", "C", done.aftersaleNo());
            assertThat(seen.status()).isEqualTo("REFUNDED");
            assertThat(List.of(Optional.ofNullable(seen.appliedMinor()), Optional.ofNullable(seen.refundMinor()),
                    Optional.ofNullable(seen.refundedMinor()))).containsOnly(Optional.empty());
            assertThat(seen.refundLegs()).isEmpty();
            assertThat(service(context).list("E", "S", "C", false, null).getFirst().refundMinor()).isNull();
            login(LoginUser.merchant("A", "operator"));
            assertThat(service(context).get("E", "S", "A", done.aftersaleNo()).refundMinor()).isEqualTo(700);
        });
    }

    /** 谁做的动作各记一条，同键重发不多记；零售问回来的结果不记。 */
    @Test
    void everyDecisionIsAuditedOnce() {
        aftersale().run(context -> {
            var order = served(context, "0.25");
            audits.clear();
            refunds.failedMinor = 700;
            var applied = apply(context, "A", order, 700L, "K");
            apply(context, "A", order, 700L, "K");
            var failed = approve(context, applied, 700L);
            var again = service(context).retry("E", "S", "B",
                    new ServiceAftersaleActionReq(failed.aftersaleNo(), failed.revision()));
            close(context, "B", again);
            String no = order.workOrderNo();
            assertThat(audits).containsExactly("BEAUTY_AFTERSALE_APPLY|" + no + "|申請售後：" + REASON,
                    "BEAUTY_AFTERSALE_APPROVE|" + no + "|批准售後|!", "BEAUTY_AFTERSALE_RETRY|" + no + "|售後再退一次|!",
                    "BEAUTY_AFTERSALE_CLOSE|" + no + "|售後不再處理：已在櫃台退現金|!");
        });
    }

    // ------------------------------------------------------------------ 夹具

    private ApplicationContextRunner aftersale() {
        aftersaleHandlers = Set.of("B");
        return withTechnician().withBean(LightApprovalPort.class, () -> approvals);
    }

    @Override
    IndustryOrderRefundPort refundPort() {
        return refunds;
    }

    private static ServiceAftersaleService service(ApplicationContext context) {
        return context.getBean(ServiceAftersaleService.class);
    }

    private WorkOrderVO paidWorkOrder(ApplicationContext context, int qty) {
        var booked = book(context, qty, CreateMyAppointmentReq.ONLINE, "BOOK");
        paid(context, booked.payment().storeOrderNo(), storePrice * qty);
        var opened = arrive(context, booked.appointmentNo());
        login(LoginUser.merchant("A", "operator"));
        return opened;
    }

    /** 一项服务，{@code done} 为空＝做完，否则做了这么多就提前结束。 */
    private WorkOrderVO served(ApplicationContext context, String done) {
        var order = paidWorkOrder(context, 1);
        if (done != null) {
            stopFirst(context, order, done);
        } else {
            startAt(context, order.workOrderNo(), taskAt(1), 1);
            finishAt(context, order.workOrderNo(), taskAt(1), 15);
        }
        return order;
    }

    private void stopFirst(ApplicationContext context, WorkOrderVO order, String done) {
        startAt(context, order.workOrderNo(), taskAt(1), 1);
        clockAt = start.toInstant().plusSeconds(480);
        context.getBean(ServiceTaskWorkflowService.class).stopTask("E", "S", "A", order.workOrderNo(), taskAt(1),
                new StopServiceTaskReq(taskRevision(taskAt(1)).expectedTaskRevision(), new BigDecimal(done), REASON),
                "K-STOP");
    }

    private static ServiceAftersaleQuoteVO quote(ApplicationContext context, WorkOrderVO order, String task) {
        return service(context).quote("E", "S", "A", order.workOrderNo(), task);
    }

    private ServiceAftersaleVO apply(ApplicationContext context, String actor, WorkOrderVO order, Long amount,
            String key) {
        return service(context).create("E", "S", actor, new CreateServiceAftersaleReq(order.workOrderNo(), taskAt(1),
                "REFUND", amount, REASON, List.of()), key);
    }

    /** 店长 B 批准。 */
    private ServiceAftersaleVO approve(ApplicationContext context, ServiceAftersaleVO row, Long amount) {
        login(LoginUser.merchant("B", "manager"));
        return service(context).approve("E", "S", "B",
                new ApproveServiceAftersaleReq(row.aftersaleNo(), row.revision(), amount));
    }

    private String status() {
        return sql.queryForObject("SELECT status FROM bty_service_aftersale", String.class);
    }

    private static void refused(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    /** 零售统一退款的规则：同键回同一次；按份与金额一起给时必须一致；按份退先记已退份数，退没退成都不回退。 */
    private final class Refunds implements IndustryOrderRefundPort {
        final List<Command> calls = new ArrayList<>();
        final Map<String, View> done = new LinkedHashMap<>();
        long failedMinor;
        boolean processing;
        boolean loseResponse;
        BizException failure;
        /** 不为空时都退到这一笔刷卡收款上。 */
        String cardPayment;

        /** 通道后来都退成了。 */
        void settle() {
            done.replaceAll((key, v) -> new View(v.refundNo(), v.storeOrderNo(), SUCCEEDED, v.amountMinor(), 0,
                    v.currency(), v.legs(), null, null));
        }

        @Override
        public List<Item> items(String entityNo, String storeNo, String storeOrderNo) {
            outside();
            return refundItems(storeOrderNo);
        }

        @Override
        public View refund(Command c) {
            outside();
            calls.add(c);
            if (failure != null) throw failure;
            if (!done.containsKey(c.requestKey())) {
                if (c.lines() != null) {
                    var item = refundItems(c.storeOrderNo()).stream()
                            .filter(i -> i.orderItemId() == c.lines().getFirst().orderItemId()).findFirst().orElseThrow();
                    if (c.amountMinor() != item.paidMinor() / item.quantity()) {
                        throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
                    }
                    refundedPieces.merge(c.storeOrderNo() + "|" + item.sourceBatchNo(), 1, Integer::sum);
                }
                String status = processing ? PROCESSING : failedMinor > 0 ? FAILED : SUCCEEDED;
                done.put(c.requestKey(), new View("RF" + (done.size() + 1), c.storeOrderNo(), status, c.amountMinor(),
                        failedMinor, "TWD", List.of(cardPayment != null
                                ? new Leg("CARD", "CARD", cardPayment, c.amountMinor(), "TERMINAL_REQUIRED", null)
                                : new Leg("CASH", "CASH", null, c.amountMinor(), status,
                                        failedMinor > 0 ? "CHANNEL" : null)), null, null));
                retail.replaceAll((client, v) -> v.storeOrderNo().equals(c.storeOrderNo())
                        ? new IndustryStoreOrderPort.View(v.storeOrderNo(), client, v.status(), v.currency(),
                                v.totalMinor(), v.paidMinor(), v.refundedMinor() + c.amountMinor() - failedMinor) : v);
            }
            if (loseResponse) throw new IllegalStateException("controlled lost refund response");
            return done.get(c.requestKey());
        }

        @Override
        public View get(String entityNo, String storeNo, String storeOrderNo, String refundNo) {
            outside();
            return done.values().stream().filter(v -> v.refundNo().equals(refundNo)).findFirst().orElseThrow();
        }

        @Override
        public View preview(Command command) {
            throw new AssertionError("preview");
        }

        @Override
        public void releaseStock(String entityNo, String storeNo, String orderNo, String operationNo,
                List<Release> releases) {
            throw new AssertionError("releaseStock");
        }
    }

    /** 与 {@code LightApprovalPortImpl} 同规则：同一对象幂等，只批待批的，不能自己批。 */
    static final class Approvals implements LightApprovalPort {
        private final Map<String, Approval> rows = new LinkedHashMap<>();

        @Override
        public Approval submit(Submit s) {
            return rows.computeIfAbsent(s.subjectRef(), ref -> new Approval("LAP-" + ref, s.subjectType(), ref,
                    s.revision(), s.autoApproved() ? APPROVED : PENDING, s.autoApproved() ? MODE_AUTO : MODE_MANUAL,
                    s.submittedBy(), s.autoApproved() ? s.submittedBy() : null,
                    s.autoApproved() ? Instant.now() : null, null, 0, null));
        }

        @Override
        public Approval decide(String approvalNo, Decision d) {
            var row = rows.values().stream().filter(a -> a.approvalNo().equals(approvalNo)).findFirst().orElseThrow();
            if (!PENDING.equals(row.status()) || d.approverNo().equals(row.submittedBy())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            var decided = new Approval(approvalNo, row.subjectType(), row.subjectRef(), row.revision(),
                    d.approve() ? APPROVED : REJECTED, MODE_MANUAL, row.submittedBy(), d.approverNo(), Instant.now(),
                    null, 1, d.comment());
            rows.put(row.subjectRef(), decided);
            return decided;
        }

        @Override
        public Optional<Approval> latest(String tenantNo, String subjectType, String subjectRef) {
            return Optional.ofNullable(rows.get(subjectRef));
        }
    }
}
