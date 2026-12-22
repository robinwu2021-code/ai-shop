package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.dto.CounterCustomerRef;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.member.GuestRegistrationPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 启用了定价配置的门店：送审先由零售试算、按试算单建单，完工向零售记履约；没启用的门店不变（TDD-美业接零售试算与记履约）。
 * 零售是受控的假端口 {@link PricedRetail}，规则照现有零售实现。
 */
class PricedCheckoutIT extends StoreSaleFixture {
    private static final Scope SCOPE = new Scope("MAIN", "E", "S");

    // ------------------------------------------------------------------ P1、P7：完整流程

    /** 会员价等优惠由零售算：美业只把会员带过去，金额一律以试算为准，到完工记满履约。 */
    @Test
    void pricedStoreRunsFromQuoteToFulfillment() {
        withTechnician().run(context -> {
            pricedRetail.enabled = true;
            pricedRetail.concession = 300;
            var opened = arrivedWithTwoItems(context);
            var sale = submitAll(context, opened, "SALE");

            assertThat(sale.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(sale.storeOrder().storeOrderNo()).isEqualTo("SO1");
            assertThat(sale.storeOrder().totalMinor()).isEqualTo(1700);
            assertThat(creates).isEmpty();
            assertThat(pricedRetail.quoted).hasSize(1);
            assertThat(pricedRetail.placed).singleElement().satisfies(command -> {
                assertThat(command.identity().buyerNo()).isEqualTo("USR1");
                assertThat(command.identity().partyNo()).isNull();
                assertThat(command.identity().actorNo()).isEqualTo("A");
                assertThat(command.quoteNo()).isEqualTo("PQ1");
            });
            // 一项任务一行，都绑到门店订单号；支付组号只留在本地
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_no='SO1'"
                    + " AND source_line_ref=task_no")).isEqualTo(2);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE quote_no='PQ1'"
                    + " AND pay_group_no='PGSO1' AND quote_expires_at IS NOT NULL")).isOne();

            paid(context, "SO1", 1700);
            String first = taskAt(1), second = taskAt(2);
            startAt(context, opened.workOrderNo(), first, 1);
            finishAt(context, opened.workOrderNo(), first, 20);
            assertThat(fulfilledQty()).isEqualTo(1);
            assertThat(closed()).isFalse();
            startAt(context, opened.workOrderNo(), second, 31);
            finishAt(context, opened.workOrderNo(), second, 50);

            assertThat(fulfilledQty()).isEqualTo(2);
            assertThat(closed()).isTrue();
            assertThat(pricedRetail.subOrderStatus(pricedRetail.order("SO1"))).isEqualTo("COMPLETED");
            assertThat(pricedRetail.fulfilled).hasSize(2)
                    .allSatisfy(command -> assertThat(command.lines()).hasSize(1));
            // 记满了，恢复任务不再碰
            observedBefore(Duration.ofHours(1));
            runRecoveryJob(context);
            assertThat(pricedRetail.fulfilled).hasSize(2);
        });
    }

    /** P2：没启用的门店照旧，库里也看不出差别。 */
    @Test
    void storeWithoutPricingKeepsStorePriceFlow() {
        withTechnician().run(context -> {
            var opened = arrivedWithTwoItems(context);
            var sale = submitAll(context, opened, "SALE");
            assertThat(sale.storeOrder().totalMinor()).isEqualTo(2000);
            assertThat(creates).hasSize(1);
            paid(context, "SO1", 2000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);

            assertThat(pricedRetail.quoted).isEmpty();
            assertThat(pricedRetail.placed).isEmpty();
            assertThat(pricedRetail.fulfilled).isEmpty();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE quote_no IS NULL AND quote_digest IS NULL"
                    + " AND quote_expires_at IS NULL AND pay_group_no IS NULL AND fulfilled_qty IS NULL AND fulfilled_version IS NULL"
                    + " AND fulfilled_at IS NULL AND action='STORE_SALE'")).isOne();
            assertThat(sql.queryForObject("SELECT frozen_command FROM bty_service_submission WHERE action='STORE_SALE'",
                    String.class)).doesNotContain("pricing");
        });
    }

    @Test
    void guestBuysAsPartyWithoutAccount() {
        business().withBean(GuestRegistrationPort.class, () -> (GuestRegistrationPort) Proxy.newProxyInstance(
                GuestRegistrationPort.class.getClassLoader(), new Class<?>[] {GuestRegistrationPort.class},
                (proxy, method, args) -> {
                    if (!"verify".equals(method.getName())) throw new AssertionError(method.getName());
                    return new GuestRegistrationPort.GuestFact((String) args[1], "REGISTERED", null, 1);
                })).run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 1, "OPEN");
            String token = "t".repeat(43);
            var sale = submit(context, root, "SALE", new CounterCustomerRef(CounterCustomerRef.GUEST, null, "GUE1",
                    token), null, List.of(root.taskNos().getFirst()));
            assertThat(sale.tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(pricedRetail.placed).singleElement().satisfies(command -> {
                assertThat(command.identity().partyNo()).isEqualTo("GUE1");
                assertThat(command.identity().buyerNo()).isEmpty();
            });
            assertThat(sql.queryForObject("SELECT frozen_command FROM bty_service_submission WHERE action='STORE_SALE'",
                    String.class)).doesNotContain(token);
        });
    }

    // ------------------------------------------------------------------ P3、P4：试算失败、内容变了

    @Test
    void quoteFailureRejectsAndNeverFallsBackToStorePrice() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 1, "OPEN");
            pricedRetail.quoteFailure = BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            var failed = submitAll(context, root, "SALE");
            assertThat(failed.status()).isEqualTo("REJECTED");
            assertThat(failed.blockingReasons()).containsExactly(StoreSaleCheckout.PRICING_QUOTE_FAILED);
            pricedRetail.quoteFailure = new IllegalStateException("controlled outage");
            assertThat(submitAll(context, root, "SALE-2").blockingReasons())
                    .containsExactly(StoreSaleCheckout.PRICING_QUOTE_UNAVAILABLE);
            assertThat(creates).isEmpty();
            assertThat(pricedRetail.placed).isEmpty();
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();

            pricedRetail.quoteFailure = null;
            assertThat(submitAll(context, root, "SALE-3").tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    /** 零售的有效期按五分钟整点截断，可能刚算出来就过期：自动重算一次，不让前台白跑一趟。 */
    @Test
    void quoteExpiringBeforePlacementIsTakenAgain() {
        business().run(context -> {
            pricedRetail.enabled = true;
            pricedRetail.crossedQuotes = 1;
            pricedRetail.shortQuotes = 1;
            var root = open(context, 1, "OPEN");
            assertThat(submitAll(context, root, "SALE").tradeState()).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(pricedRetail.quoted).hasSize(3);
            assertThat(retail).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE quote_no='PQ2'")).isOne();
        });
    }

    /** 改过价的试算单过期了不自动重算（重算会丢掉改价），说清楚原因。 */
    @Test
    void expiredAdjustedQuoteIsRefusedWithItsOwnReason() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 1, "OPEN");
            var quote = adjusted(root, 500);
            pricedRetail.beforePlace = () -> clockAt = Instant.now().plusSeconds(121);
            var refused = submit(context, root, "SALE", member(), quote, root.taskNos());
            assertThat(refused.blockingReasons()).containsExactly(StoreSaleCheckout.PRICING_QUOTE_EXPIRED);
            assertThat(pricedRetail.quoted).hasSize(1);
            assertThat(retail).isEmpty();
        });
    }

    /** 问不到门店启没启用：不受理，也不猜。 */
    @Test
    void unknownConfigurationAcceptsNothing() {
        business().run(context -> {
            var root = open(context, 1, "OPEN");
            pricedRetail.configuredFailure = new IllegalStateException("controlled outage");
            assertThatThrownBy(() -> submitAll(context, root, "SALE")).isInstanceOf(IllegalStateException.class);
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isZero();
            assertThat(creates).isEmpty();
        });
    }

    /** 走哪条路受理时定死：中途启用或停用，重放都不换路。 */
    @Test
    void togglingConfigurationDoesNotSwitchAnAcceptedSubmission() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 2, "OPEN");
            pricedRetail.loseResponse = true;
            var priced = submit(context, root, "PRICED", root.taskNos().getFirst());
            assertThat(priced.tradeState()).isEqualTo(TradeState.UNKNOWN);
            pricedRetail.loseResponse = false;
            pricedRetail.enabled = false;
            loseResponse = true;
            var plain = resubmit(context, root.workOrderNo(), "PLAIN", List.of(root.taskNos().getLast()));
            assertThat(plain.tradeState()).isEqualTo(TradeState.UNKNOWN);
            loseResponse = false;
            pricedRetail.enabled = true;
            observedBefore(Duration.ofMinutes(1));
            runRecoveryJob(context);

            assertThat(retail).hasSize(2);
            assertThat(creates).extracting(IndustryStoreOrderPort.CreateCommand::clientOrderNo)
                    .containsOnly(plain.submissionNo());
            assertThat(pricedRetail.orders).containsOnlyKeys(priced.submissionNo());
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE trade_state='AWAITING_PAYMENT'"))
                    .isEqualTo(2);
        });
    }

    @Test
    void workOrderChangedAfterQuoteCreatesNoOrder() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 2, "OPEN");
            String voided = root.taskNos().getFirst(), kept = root.taskNos().getLast();
            pricedRetail.beforePlace = () -> sql.update(
                    "UPDATE bty_service_task SET voided_qty=qty, status='VOIDED' WHERE task_no=?", voided);
            var refused = submitAll(context, root, "SALE");
            assertThat(refused.blockingReasons()).containsExactly(ErrorCode.CONFLICT.name());
            assertThat(retail).isEmpty();
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();

            pricedRetail.beforePlace = () -> {};
            var again = resubmit(context, root.workOrderNo(), "SALE-2", List.of(kept));
            assertThat(again.storeOrder().totalMinor()).isEqualTo(1000);
        });
    }

    /** 零售回读来源：同一版本内容不变，受理后门店改价也不影响；内容变了版本就变，旧版本读不到。 */
    @Test
    void sourceIsStablePerVersion() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var facts = context.getBean(PricingSourceFactsPort.class);
            var root = open(context, 2, "OPEN");
            var live = source(root.workOrderNo(), workOrderRevision(root));
            assertThat(facts.staff(SCOPE, live)).isEqualTo(facts.staff(SCOPE, live));
            assertThat(facts.staff(SCOPE, live).prices().units()).hasSize(2);

            var sale = submit(context, root, "SALE", root.taskNos().getFirst());
            var frozen = pricedRetail.placed.getFirst().source();
            assertThat(frozen.sourceVersion()).isGreaterThan(live.sourceVersion());
            var before = facts.staff(SCOPE, frozen);
            assertThat(before.prices().units()).hasSize(1);
            storePrice = 1500;
            assertThat(facts.staff(SCOPE, frozen)).isEqualTo(before);
            refused(() -> facts.staff(SCOPE, live), ErrorCode.CONFLICT);
            // 还没送审的那一项按新价给
            var rest = facts.staff(SCOPE, source(root.workOrderNo(), workOrderRevision(root)));
            assertThat(rest.prices().units()).singleElement()
                    .satisfies(unit -> assertThat(unit.unitPrice().minor()).isEqualTo(1500));
            assertThat(sale.storeOrder().totalMinor()).isEqualTo(1000);
        });
    }

    /** 跨门店、别家主体、顾客侧、没有权限：都读不到来源，也走不到零售。 */
    @Test
    void sourceAndSubmissionStayInsideTheStore() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var facts = context.getBean(PricingSourceFactsPort.class);
            var root = open(context, 1, "OPEN");
            var live = source(root.workOrderNo(), workOrderRevision(root));
            refused(() -> facts.staff(new Scope("MAIN", "E", "S2"), live), ErrorCode.NOT_FOUND);
            refused(() -> facts.staff(new Scope("MAIN", "E2", "S"), live), ErrorCode.NOT_FOUND);
            refused(() -> facts.customer(live, new PricingSourceFactsPort.Credentials(null, null, "USR1")),
                    ErrorCode.PRICING_OWNER_UNSUPPORTED);
            sourceAllowed = false;
            refused(() -> submitAll(context, root, "SALE"), ErrorCode.FORBIDDEN);
            assertThat(pricedRetail.quoted).isEmpty();
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isZero();
        });
    }

    // ------------------------------------------------------------------ P5：结果不明

    @Test
    void lostPlacementReplaysTheSameQuoteAsTheSameActor() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 1, "OPEN");
            pricedRetail.loseResponse = true;
            var pending = submitAll(context, root, "SALE");
            assertThat(pending.tradeState()).isEqualTo(TradeState.UNKNOWN);
            pricedRetail.loseResponse = false;
            // 刚试过，别人可能还在等答复：同键重放只看现状
            assertThat(submitAt(context, root, "SALE").tradeState()).isEqualTo(TradeState.UNKNOWN);
            assertThat(pricedRetail.placed).hasSize(1);

            login(LoginUser.merchant("B", "another operator"));
            observedBefore(Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(pricedRetail.placed).hasSize(2);
            assertThat(pricedRetail.placed.getLast()).isEqualTo(pricedRetail.placed.getFirst());
            assertThat(pricedRetail.quoted).hasSize(1);
            assertThat(retail).hasSize(1);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.AWAITING_PAYMENT);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_no='SO1'")).isOne();
        });
    }

    /** 结果不明之后又被拒：试算单过期之前不能当没建成，过期之后才拒绝、放出任务。 */
    @Test
    void refusalAfterUnknownOnlySettlesOnceTheQuoteExpired() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 1, "OPEN");
            pricedRetail.placeFailure = new IllegalStateException("controlled timeout");
            var pending = submitAll(context, root, "SALE");
            pricedRetail.placeFailure = BizException.of(ErrorCode.CONFLICT);
            observedBefore(Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(state(pending)).isEqualTo(TradeState.UNKNOWN);

            sql.update("UPDATE bty_service_submission SET quote_expires_at=? WHERE submission_no=?",
                    LocalDateTime.now(ZoneOffset.UTC).minusMinutes(2), pending.submissionNo());
            observedBefore(Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(state(pending)).isEqualTo(TradeState.REJECTED);

            pricedRetail.placeFailure = null;
            assertThat(resubmit(context, root.workOrderNo(), "SALE-2", root.taskNos()).tradeState())
                    .isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    // ------------------------------------------------------------------ P6：取消、绑不上、退款

    @Test
    void cancelledPricedOrderCanBeSubmittedAgain() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 2, "OPEN");
            submitAll(context, root, "SALE");
            retailMoves("SO1", View.CANCELLED, 0);
            deliver(context, "STORE_ORDER_CANCELLED", "SO1", ",\"event\":\"TIMEOUT\",\"reason\":\"UNPAID\"");
            assertThat(tradeState("SO1")).isEqualTo(TradeState.CANCELLED);

            var again = resubmit(context, root.workOrderNo(), "SALE-2", root.taskNos());
            assertThat(again.storeOrder().storeOrderNo()).isEqualTo("SO2");
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_no='SO2'")).isEqualTo(2);
        });
    }

    /** 绑不上、零售一时不让取消的试算单：取消成功之后，改过的工单还能再试算、再送审。 */
    @Test
    void pricedOrderCancelledLaterYieldsTheWorkOrderVersion() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 2, "OPEN");
            pricedRetail.loseResponse = true;
            var pending = submitAll(context, root, "SALE");
            pricedRetail.loseResponse = false;
            String gone = root.taskNos().getLast();
            sql.update("UPDATE bty_service_task SET voided_qty=qty, status='VOIDED' WHERE task_no=?", gone);
            refuseCancel = true;
            observedBefore(Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(state(pending)).isEqualTo(TradeState.CANCELLING);

            refuseCancel = false;
            observedBefore(Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(state(pending)).isEqualTo(TradeState.CANCELLED);
            var again = resubmit(context, root.workOrderNo(), "SALE-2", List.of(root.taskNos().getFirst()));
            assertThat(again.storeOrder().storeOrderNo()).isEqualTo("SO2");
        });
    }

    @Test
    void orderThatCannotBeBoundIsCancelled() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 1, "OPEN");
            pricedRetail.loseResponse = true;
            var pending = submitAll(context, root, "SALE");
            pricedRetail.loseResponse = false;
            sql.update("UPDATE bty_service_task SET voided_qty=qty, status='VOIDED'");
            observedBefore(Duration.ofMinutes(1));
            runRecoveryJob(context);
            assertThat(cancels).containsExactly("BEAUTY_TASK_CHANGED");
            assertThat(state(pending)).isEqualTo(TradeState.CANCELLED);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding")).isZero();
        });
    }

    @Test
    void fullRefundVoidsUnstartedTasks() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 2, "OPEN");
            submitAll(context, root, "SALE");
            paid(context, "SO1", 2000);
            refundedInFull(context, "SO1", 2000);
            assertThat(tradeState("SO1")).isEqualTo(TradeState.REFUNDED);
            assertThat(count("SELECT COUNT(*) FROM bty_service_task WHERE status='VOIDED'")).isEqualTo(2);
            assertThat(workOrderStatus(root)).isEqualTo("VOIDED");
            assertThat(pricedRetail.fulfilled).isEmpty();
        });
    }

    /** 线上付的预约按门店现价建单，到店照旧绑它；到店后加的项目才走试算。 */
    @Test
    void prepaidAppointmentStillBindsAtArrival() {
        withTechnician().run(context -> {
            pricedRetail.enabled = true;
            var booked = book(context, 1, CreateMyAppointmentReq.ONLINE, "BOOK");
            paid(context, booked.payment().storeOrderNo(), 1000);
            var opened = arrive(context, booked.appointmentNo());
            assertThat(creates).hasSize(1);
            assertThat(count("SELECT COUNT(*) FROM bty_trade_binding WHERE source_no='SO1'")).isOne();
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            assertThat(pricedRetail.placed).isEmpty();
            assertThat(pricedRetail.fulfilled).isEmpty();
        });
    }

    // ------------------------------------------------------------------ P7、P8：记履约

    @Test
    void failedFulfillmentIsRecordedByRecovery() {
        withTechnician().run(context -> {
            pricedRetail.enabled = true;
            var opened = arrivedWithTwoItems(context);
            submitAll(context, opened, "SALE");
            paid(context, "SO1", 2000);
            pricedRetail.fulfillFailure = new IllegalStateException("controlled outage");
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            assertThat(taskStatus(taskAt(1))).isEqualTo("DONE");
            assertThat(fulfilledQty()).isZero();

            pricedRetail.fulfillFailure = null;
            runRecoveryJob(context); // 刚失败过，隔 5 分钟再试
            assertThat(fulfilledQty()).isZero();
            observedBefore(Duration.ofMinutes(6));
            runRecoveryJob(context);
            assertThat(fulfilledQty()).isEqualTo(1);
            assertThat(pricedRetail.fulfilled).hasSize(1);
        });
    }

    /** 做完一项、退掉另一项：退款后剩下的早已做完，重报一次让零售订单完成。 */
    @Test
    void partialRefundAfterTheRestIsDoneClosesTheOrder() {
        withTechnician().run(context -> {
            pricedRetail.enabled = true;
            var opened = arrivedWithTwoItems(context);
            submitAll(context, opened, "SALE");
            paid(context, "SO1", 2000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            assertThat(closed()).isFalse();

            partlyRefunded(context, taskAt(2));
            assertThat(tradeState("SO1")).isEqualTo(TradeState.PAID);
            assertThat(closed()).isTrue();
            assertThat(taskStatus(taskAt(2))).isEqualTo("VOIDED");
            assertThat(workOrderStatus(opened)).isEqualTo("FINISHED");
            assertThat(fulfilledQty()).isEqualTo(1);
            int reports = pricedRetail.fulfilled.size();
            partlyRefunded(context, taskAt(2));
            assertThat(pricedRetail.fulfilled).hasSize(reports);
        });
    }

    /** 做着的时候被退掉、照样做完了；零售不收它，但不能连累该记的那一项。 */
    @Test
    void refundedLineDoesNotBlockTheOthers() {
        withTechnician().run(context -> {
            pricedRetail.enabled = true;
            var opened = arrivedWithTwoItems(context);
            submitAll(context, opened, "SALE");
            paid(context, "SO1", 2000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            partlyRefunded(context, taskAt(1));
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            assertThat(taskStatus(taskAt(1))).isEqualTo("DONE");
            assertThat(fulfilledQty()).isZero();
            assertThat(closed()).isFalse();
            startAt(context, opened.workOrderNo(), taskAt(2), 31);
            finishAt(context, opened.workOrderNo(), taskAt(2), 50);
            assertThat(closed()).isTrue();
            assertThat(taskStatus(taskAt(2))).isEqualTo("DONE");
        });
    }

    /** 部分退款的通知丢了：恢复任务隔半小时看一次，子单版本变了就重报，订单照样能完成；没变就不打扰零售。 */
    @Test
    void lostPartialRefundEventIsCaughtByRecovery() {
        withTechnician().run(context -> {
            pricedRetail.enabled = true;
            var opened = arrivedWithTwoItems(context);
            submitAll(context, opened, "SALE");
            paid(context, "SO1", 2000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            observedBefore(Duration.ofMinutes(31));
            runRecoveryJob(context);
            assertThat(pricedRetail.fulfilled).hasSize(1);

            pricedRetail.refundLine("SO1", taskAt(2));
            observedBefore(Duration.ofMinutes(10));
            runRecoveryJob(context);
            assertThat(closed()).isFalse();
            observedBefore(Duration.ofMinutes(31));
            runRecoveryJob(context);
            assertThat(closed()).isTrue();
        });
    }

    /** 通知丢了，退掉的那项又被做完：它被拒，别的行照样重报，订单能完成，不会每轮空转。 */
    @Test
    void finishingARefundedTaskStillClosesTheOrder() {
        withTechnician().run(context -> {
            pricedRetail.enabled = true;
            var opened = arrivedWithTwoItems(context);
            submitAll(context, opened, "SALE");
            paid(context, "SO1", 2000);
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            startAt(context, opened.workOrderNo(), taskAt(2), 31);
            pricedRetail.refundLine("SO1", taskAt(2));
            finishAt(context, opened.workOrderNo(), taskAt(2), 50);
            assertThat(taskStatus(taskAt(2))).isEqualTo("DONE");
            assertThat(closed()).isTrue();
        });
    }

    /** 报的时候别人刚让子单版本前进：重新问过再报一次，不用等恢复。 */
    @Test
    void concurrentFulfillmentIsReportedAgainAtOnce() {
        withTechnician().run(context -> {
            pricedRetail.enabled = true;
            var opened = arrivedWithTwoItems(context);
            submitAll(context, opened, "SALE");
            paid(context, "SO1", 2000);
            pricedRetail.beforeFulfill = () -> pricedRetail.order("SO1").version++;
            startAt(context, opened.workOrderNo(), taskAt(1), 1);
            finishAt(context, opened.workOrderNo(), taskAt(1), 20);
            assertThat(pricedRetail.fulfilled).hasSize(2);
            assertThat(fulfilledQty()).isEqualTo(1);
        });
    }

    // ------------------------------------------------------------------ P9：改价后的试算单

    @Test
    void adjustedQuoteIsUsedAsIs() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 2, "OPEN");
            var quote = adjusted(root, 1999);
            pricedRetail.concession = 0;
            var sale = submit(context, root, "SALE", member(), quote, root.taskNos());
            assertThat(sale.storeOrder().totalMinor()).isOne();
            assertThat(pricedRetail.quoted).hasSize(1);
            assertThat(pricedRetail.placed.getFirst().source().sourceVersion()).isEqualTo(root.revision());
        });
    }

    @Test
    void adjustedQuoteMustMatchTheWholeCurrentWorkOrder() {
        business().run(context -> {
            pricedRetail.enabled = true;
            var root = open(context, 2, "OPEN");
            var quote = adjusted(root, 500);
            // 只选了一部分
            refused(() -> submit(context, root, "PART", member(), quote, root.taskNos().subList(0, 1)),
                    ErrorCode.CONFLICT);
            // 改价后门店价又变了：内容对不上
            storePrice = 900;
            refused(() -> submit(context, root, "MOVED", member(), quote, root.taskNos()), ErrorCode.CONFLICT);
            storePrice = 1000;
            // 没启用试算的门店不收试算单
            pricedRetail.enabled = false;
            refused(() -> submit(context, root, "OFF", member(), quote, root.taskNos()), ErrorCode.CONFLICT);
            pricedRetail.enabled = true;
            assertThat(count("SELECT COUNT(*) FROM bty_service_submission WHERE action='STORE_SALE'")).isZero();

            // 被拒之后工单换了版本，要重新改价、重新试算
            pricedRetail.placeFailure = BizException.of(ErrorCode.MERCHANT_QUOTA_EXHAUSTED);
            assertThat(submit(context, root, "REFUSED", member(), quote, root.taskNos()).blockingReasons())
                    .containsExactly("MERCHANT_QUOTA_EXHAUSTED");
            pricedRetail.placeFailure = null;
            assertThat(workOrderRevision(root)).isGreaterThan(root.revision());
            assertThat(resubmit(context, root.workOrderNo(), "AGAIN", root.taskNos()).tradeState())
                    .isEqualTo(TradeState.AWAITING_PAYMENT);
        });
    }

    // ------------------------------------------------------------------ 辅助

    private WorkOrderVO arrivedWithTwoItems(ApplicationContext context) {
        return arrive(context, book(context, 2, CreateMyAppointmentReq.AT_STORE, "BOOK").appointmentNo());
    }

    private ServiceSubmissionVO submitAll(ApplicationContext context, WorkOrderVO root, String key) {
        return resubmit(context, root.workOrderNo(), key, root.taskNos());
    }

    /** 第一次送审的原样重放（请求里的版本不变）。 */
    private ServiceSubmissionVO submitAt(ApplicationContext context, WorkOrderVO root, String key) {
        return submit(context, root, key, root.taskNos().toArray(String[]::new));
    }

    private ServiceSubmissionVO submit(ApplicationContext context, WorkOrderVO root, String key,
            CounterCustomerRef customer, SubmitServicesReq.QuoteRef quote, List<String> taskNos) {
        var req = new SubmitServicesReq(root.revision(), root.scopeRevision(),
                taskNos.stream().map(task -> new SubmitServicesReq.TaskSelection(task, 0, 0)).toList(), List.of(),
                new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE, null, null,
                        customer, quote));
        return context.getBean(ServiceSubmissionService.class).submitForWorkOrder("E", "S", "A", root.workOrderNo(),
                req, key);
    }

    private static CounterCustomerRef member() {
        return new CounterCustomerRef(CounterCustomerRef.USER, "M1", null, null);
    }

    /** 端上调零售改价接口拿到的试算单：同一来源、同一提出人。 */
    private SubmitServicesReq.QuoteRef adjusted(WorkOrderVO root, long concession) {
        pricedRetail.concession = concession;
        var quote = pricedRetail.quoteStaff(SCOPE, "A", source(root.workOrderNo(), workOrderRevision(root)),
                PricingCheckoutPort.Selection.none(), "ADJUST");
        return new SubmitServicesReq.QuoteRef(quote.quoteNo(), quote.confirmationDigest());
    }

    private static PricingSourceRef source(String workOrderNo, long version) {
        return new PricingSourceRef("BEAUTY", "WORK_ORDER", workOrderNo, version, null, null);
    }

    private void partlyRefunded(ApplicationContext context, String taskNo) {
        pricedRetail.refundLine("SO1", taskNo);
        // 零售的已收是收进来的合计，退款后不减
        retailMoves("SO1", View.PAID, 2000);
        deliver(context, "STORE_ORDER_REFUNDED", "SO1",
                ",\"refundNo\":\"R1\",\"refundMinor\":1000,\"refundedMinorTotal\":1000,\"full\":false");
    }

    private String state(ServiceSubmissionVO submission) {
        return sql.queryForObject("SELECT trade_state FROM bty_service_submission WHERE submission_no=?", String.class,
                submission.submissionNo());
    }

    private int fulfilledQty() {
        return count("SELECT COALESCE(MAX(fulfilled_qty),0) FROM bty_service_submission");
    }

    private boolean closed() {
        return count("SELECT COUNT(*) FROM bty_service_submission WHERE fulfilled_at IS NOT NULL") == 1;
    }

    /** 让送审行看起来是 {@code age} 之前观察的，按业务时钟算（开工、完工用例把时钟拨到了预约时段）。 */
    private void observedBefore(Duration age) {
        sql.update("UPDATE bty_service_submission SET trade_observed_at=? WHERE trade_state IS NOT NULL",
                LocalDateTime.ofInstant(receptionClock.instant(), ZoneOffset.UTC).minus(age));
    }

    private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }
}
