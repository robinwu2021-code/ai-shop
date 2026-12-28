package ai.neargo.shop.food.scenario;

import ai.neargo.shop.food.dto.BusinessCloseContracts.DaysReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayClosing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.dto.BusinessCloseContracts;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLinePortionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryItem;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryOutcome;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Closing;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CurrencyClose;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Issue;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Money;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PosSales;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.SignReq;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.*;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.port.IndustryBatchCollectionPortImpl;
import ai.neargo.shop.food.service.impl.BusinessCloseServiceImpl;
import ai.neargo.shop.food.service.support.BusinessDayFacts;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.PickupReceipts;
import ai.neargo.shop.food.service.support.ReturnRefundRecords;
import ai.neargo.shop.food.service.support.UnbilledBatchReceivable;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * 餐饮日结（TDD-餐饮日结收尾）：哪些事拦住关帐、钱怎么算、签完怎么关。餐饮的表是真的（日结五张表按行业库脚本建），
 * 零售的收款单与门店资料是假的。
 */
class BusinessCloseEvidenceTest extends FoodWriteGuardFixture {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 1);
    private static final PreviewReq QUERY = new PreviewReq(DAY, "CNY");

    // ------------------------------------------------------------------ 营业日起止

    @Test
    void dayBoundariesFollowTheStoreCutoverAndDaylightSaving() {
        assertThat(BusinessCloseServiceImpl.boundaries(LocalDate.of(2026, 10, 20), "Asia/Shanghai", 240))
                .containsExactly(LocalDateTime.parse("2026-10-19T20:00:00"), LocalDateTime.parse("2026-10-20T20:00:00"));
        var spring = BusinessCloseServiceImpl.boundaries(LocalDate.of(2026, 3, 8), "America/New_York", 0);
        assertThat(Duration.between(spring.getFirst(), spring.getLast()).toHours()).isEqualTo(23);
        var autumn = BusinessCloseServiceImpl.boundaries(LocalDate.of(2026, 11, 1), "America/New_York", 0);
        assertThat(Duration.between(autumn.getFirst(), autumn.getLast()).toHours()).isEqualTo(25);
    }

    /** 服务器时区不同，开出来的营业日起止一样 */
    @Test
    void dayBoundariesDoNotFollowTheServerTimeZone() {
        var original = TimeZone.getDefault();
        try {
            for (String zone : List.of("UTC", "Asia/Shanghai", "America/Los_Angeles")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                run(c -> {
                    var day = c.service.open("E", "S", "A", DAY, "OPEN");
                    assertThat(day.startsAt()).as(zone).isEqualTo(LocalDateTime.parse("2026-09-30T20:00:00"));
                    assertThat(day.endsAt()).as(zone).isEqualTo(LocalDateTime.parse("2026-10-01T20:00:00"));
                });
            }
        } finally {
            TimeZone.setDefault(original);
        }
    }

    // ------------------------------------------------------------------ 关帐

    /** 付清的先付单、处理完的退菜都不算没处理；签完就关了，再预览、再签都是原来那份 */
    @Test
    void finishedDayClosesAndRepeatsReturnTheSameClose() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.prepaid("B2", "PAID", 1200, 1200, 400);
            c.returned("R1", "B2", "APPROVED", "SUCCEEDED");
            c.prepaid("B3", "REFUNDED", 1200, 1200, 1200);
            c.returned("R2", "B3", "CLOSED", "NONE");
            c.returned("R3", "B3", "REJECTED", "NONE");
            c.batch("B4", null, "CANCELLED", "PREPAY");
            c.day();
            var preview = c.preview();
            assertThat(preview.report().issues()).isEmpty();
            assertThat(preview.report().uncollected()).isEmpty();
            assertThat(preview.report().money()).isEqualTo(new Money(3600, 1600, 2000, 0, 0, 0, 0));

            var signed = c.sign(preview);
            assertThat(signed.status()).isEqualTo("SIGNED");
            assertThat(c.dayStatus()).isEqualTo("CLOSED");
            assertThat(c.sign(preview)).isEqualTo(signed);
            assertThat(c.preview()).isEqualTo(signed);
            assertThat(c.count("fnb_close_run")).isEqualTo(1);
        });
    }

    /** 数据变过、预览了两份，签了后一份；再拿前一份来签，回的是已签的那份 */
    @Test
    void anOlderPreviewCannotReplaceTheSignedOne() {
        run(c -> {
            c.day();
            var first = c.preview();
            c.prepaid("B1", "PAID", 500, 500, 0);
            var second = c.preview();
            assertThat(second.revision()).isEqualTo(2);
            var signed = c.sign(second);
            assertThat(c.sign(first)).isEqualTo(signed);
        });
    }

    /** 这天收了两种币：都签完才算关 */
    @Test
    void dayStaysClosingUntilEveryCurrencyIsSigned() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.prepaid("B2", "PAID", 900, 900, 0);
            c.currency("B2", "USD");
            var open = List.of(new CurrencyClose("CNY", false, null, null, null, null),
                    new CurrencyClose("USD", false, null, null, null, null));
            var month = new DaysReq(DAY.minusDays(30), DAY.plusDays(31));
            assertThat(c.service.closings("E", "S", "A", month)).as("还没开过的不列").isEmpty();
            assertThat(c.report().closing()).as("还没开过").isEqualTo(new Closing(null, open));
            c.day();
            var preview = c.preview();
            assertThat(preview.report().closing()).as("快照里没有").isNull();
            assertThat(c.report().closing()).as("只预览不算签").isEqualTo(new Closing("OPEN", open));
            var cny = c.sign(preview);
            assertThat(c.dayStatus()).isEqualTo("CLOSING");
            assertThat(c.report().closing()).isEqualTo(new Closing("CLOSING", List.of(
                    new CurrencyClose("CNY", true, cny.closeNo(), cny.signedAt(), cny.signedBy(), null), open.get(1))));
            assertThat(cny.signedBy()).isNotBlank();
            assertThat(c.service.closings("E", "S", "A", month)).containsExactly(new DayClosing(DAY, "CLOSING",
                    List.of(c.report().closing().currencies().getFirst())));
            assertThat(c.service.closings("E", "S", "A", new DaysReq(DAY.plusDays(1), DAY.plusDays(2)))).isEmpty();
            refused(ErrorCode.BAD_REQUEST, () -> c.service.closings("E", "S", "A",
                    new DaysReq(DAY, DAY.plusDays(62))));
            refused(ErrorCode.BAD_REQUEST, () -> c.service.closings("E", "S", "A",
                    new DaysReq(DAY, DAY.minusDays(1))));
            var usd = c.service.preview("E", "S", "MAKER", new PreviewReq(DAY, "USD"), c.owners, "KEY");
            assertThat(usd.report().money().collectedMinor()).isEqualTo(900);
            c.sign(usd);
            assertThat(c.dayStatus()).isEqualTo("CLOSED");
            assertThat(c.report().closing().dayStatus()).isEqualTo("CLOSED");
            assertThat(c.report().closing().currencies()).allMatch(CurrencyClose::signed);
        });
    }

    @Test
    void factsChangedAfterThePreviewNeedANewPreview() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.day();
            var preview = c.preview();
            c.prepaid("B2", "PAID", 500, 500, 0);
            refused(ErrorCode.FOOD_DAY_CHANGED, () -> c.sign(preview));
            assertThat(c.dayStatus()).isEqualTo("OPEN");
            assertThat(c.sign(c.preview()).status()).isEqualTo("SIGNED");
        });
    }

    @Test
    void aDayThatHasNotEndedCannotBeSigned() {
        run(c -> {
            c.day();
            var preview = c.preview();
            c.sql.update("UPDATE fnb_business_day SET ends_at=?", LocalDateTime.now(ZoneOffset.UTC).plusHours(1));
            refused(ErrorCode.FOOD_DAY_NOT_ENDED, () -> c.sign(preview));
        });
    }

    // ------------------------------------------------------------------ 拦住关帐的，每种一条

    @Test
    void unpaidPrepaidOrderBlocks() {
        run(c -> {
            c.prepaid("B1", View.AWAITING_PAYMENT, 1200, 200, 0);
            c.blocks("AR", "B1", "PREPAY_UNPAID", "ORDER", 1000L);
        });
    }

    @Test
    void orderWithoutAKnownPaymentResultBlocks() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.views.clear();
            c.core.put("B1", c.result("B1", "WAIT_PAY", 1200));
            c.blocks("PAY_UNKNOWN", "B1", "PAYMENT_UNCONFIRMED", "ORDER", null);
            // 外卖平台代收的单在门店订单里查不到收款，原单已付清就不拦
            c.core.put("B1", c.result("B1", "PAID", 1200));
            assertThat(c.report().issues()).isEmpty();
        });
    }

    /** 没结的桌，开了台没点菜的也算；早一天留下的一样拦，后一天的不管 */
    @Test
    void openTableBlocks() {
        run(c -> {
            c.check("C1", DAY, "OPEN", "ACTIVE");
            c.check("C2", DAY.minusDays(1), "OPEN", "ACTIVE");
            c.check("C3", DAY.plusDays(1), "OPEN", "ACTIVE");
            assertThat(c.report().issues()).extracting(Issue::sourceRef, Issue::reason, Issue::handleAt,
                    Issue::businessDate, Issue::tableName).containsExactly(
                    tuple("C1", "TABLE_OPEN", "TABLE", DAY, "桌C1"),
                    tuple("C2", "TABLE_OPEN", "TABLE", DAY.minusDays(1), "桌C2"));
            c.sql.update("UPDATE fnb_check SET status='CLOSED' WHERE check_no='C2'");
            c.blocks("AR", "C1", "TABLE_OPEN", "TABLE", null);
        });
    }

    @Test
    void tableBeingSettledBlocks() {
        run(c -> {
            c.check("C1", DAY, "SETTLING", "ACTIVE");
            c.blocks("PAY_UNKNOWN", "C1", "TABLE_SETTLING", "TABLE", null);
        });
    }

    /** 结帐单说收完了，零售说没有 */
    @Test
    void settledTableWithoutRetailPaymentBlocks() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.check("C1", DAY, "CLOSED", "RELEASED");
            c.bill("SET1", "C1", View.AWAITING_PAYMENT, 1200, 0, 0, Map.of("B1", 1200L));
            c.blocks("PAY_UNKNOWN", "SO-SET1", "PAYMENT_UNCONFIRMED", "ORDER", null);
        });
    }

    @Test
    void closedTableWithoutAnyBillBlocks() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.check("C1", DAY, "CLOSED", "RELEASED");
            c.blocks("PAY_UNKNOWN", "C1", "PAYMENT_UNCONFIRMED", "TABLE", null);
        });
    }

    @Test
    void returnWaitingForApprovalBlocks() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.returned("R1", "B1", "BUSINESS_REQUESTED", "NONE");
            c.blocks("REFUND", "R1", "RETURN_PENDING", "RETURN", null);
        });
    }

    @Test
    void refundWithoutAResultBlocks() {
        for (String cash : List.of("PENDING", "UNKNOWN", "FAILED")) run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.returned("R1", "B1", "APPROVED", cash);
            c.blocks("REFUND", "R1", "REFUND_UNFINISHED", "RETURN", null);
        });
    }

    /** 点单异常待处理、还在核对的都拦；处理过的不拦；不能结转 */
    @Test
    void orderExceptionBlocksAndCannotBeCarried() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.exception("X1", "PAID_NOT_SENT", "OPEN");
            c.exception("X2", "PAID_NOT_SENT", "HANDLED");
            c.blocks("ORDER_EXCEPTION", "X1", "PAID_NOT_SENT", "ORDER_EXCEPTION", null);
            c.sql.update("UPDATE fnb_order_exception SET status='CHECKING' WHERE exception_no='X1'");
            assertThat(c.report().issues()).extracting(Issue::sourceRef, Issue::reason)
                    .containsExactly(tuple("X1", "REFUND_CHECKING"));
        });
    }

    /** 放了台没收钱的帐单、没收钱的后付外带：单独列为未收，不混在没处理的里面；签的人确认了才能关 */
    @Test
    void releasedTableAndUnpaidPickupAreListedAsUncollected() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.check("C1", DAY, "OPEN", "RELEASED");
            c.pickup("B2");
            c.postpaid("B3", "C3");
            c.sql.update("UPDATE fnb_order_batch SET business_date=? WHERE batch_no='B3'", DAY.minusDays(1));
            c.check("C3", DAY.minusDays(1), "OPEN", "RELEASED");
            c.check("C4", DAY, "OPEN", "RELEASED");
            var report = c.report();
            assertThat(report.issues()).isEmpty();
            assertThat(report.uncollected()).extracting(Issue::sourceRef, Issue::reason, Issue::amountMinor)
                    .containsExactly(tuple("B2", "PICKUP_UNPAID", 1200L), tuple("C1", "RELEASED_UNPAID", 1200L),
                            tuple("C3", "RELEASED_UNPAID", 1200L));
            assertThat(report.money().uncollectedMinor()).as("早先几天的不算进这天").isEqualTo(2400);
            var preview = c.preview();
            assertThatThrownBy(() -> c.sign(preview)).isInstanceOfSatisfying(BizDetailedException.class, e -> {
                assertThat(e.errorCode()).isEqualTo(ErrorCode.FOOD_DAY_UNCOLLECTED);
                assertThat((List<?>) e.details().get("uncollected")).as("更早的不用确认").extracting("sourceRef")
                        .containsExactly("B2", "C1");
            });
            var signed = c.accept(preview);
            assertThat(c.dayStatus()).isEqualTo("CLOSED");
            assertThat(signed.report().uncollected()).as("每张单和金额留在签的那份里").isEqualTo(report.uncollected());
            assertThat(signed.previewedBy()).isEqualTo("MAKER");
            assertThat(signed.signedBy()).isEqualTo("SIGNER");
        });
    }

    /** 关帐后才收到：那天的不变，收回来的在下一天单独列，两天加起来只算一次；还没收的再列一次，不用确认也能签 */
    @Test
    void moneyCollectedAfterTheCloseIsCountedOnceOnTheNextDay() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.check("C1", DAY, "OPEN", "RELEASED");
            c.pickup("B2");
            c.pickup("B3");
            var signed = c.accept(c.preview());
            assertThat(signed.report().money()).isEqualTo(new Money(0, 0, 0, 3600, 0, 0, 0));

            c.closed("C1", c.at(DAY.plusDays(1), 12));
            c.bill("SET1", "C1", "PAID", 1200, 1200, 0, Map.of("B1", 1200L));
            c.paidPickup("B2", c.at(DAY.plusDays(1), 13));
            assertThat(c.report().withClosing(null)).as("关了的那天不变").isEqualTo(signed.report());

            c.prepaid("B9", "PAID", 500, 500, 0);
            c.sql.update("UPDATE fnb_order_batch SET business_date=? WHERE batch_no='B9'", DAY.plusDays(1));
            var next = c.service.preview("E", "S", "MAKER", new PreviewReq(DAY.plusDays(1), "CNY"), c.owners, "NEXT");
            assertThat(next.report().money()).isEqualTo(new Money(500, 0, 500, 0, 0, 2400, 0));
            assertThat(next.report().lateCollected()).extracting(Issue::sourceRef, Issue::reason, Issue::businessDate,
                    Issue::amountMinor).containsExactlyInAnyOrder(tuple("C1", "LATE_COLLECTED", DAY, 1200L),
                    tuple("B2", "LATE_COLLECTED", DAY, 1200L));
            assertThat(next.report().uncollected()).extracting(Issue::sourceRef, Issue::businessDate)
                    .containsExactly(tuple("B3", DAY));
            assertThat(c.sign(next).status()).isEqualTo("SIGNED");

            c.sql.update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no='B3'");
            var third = c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(2), "CNY"));
            assertThat(third.uncollected()).isEmpty();
            assertThat(third.lateCollected()).as("收回来的只列一次").isEmpty();
        });
    }

    /** 关帐后退前一天的单：那天不变，算在退款当天，退菜退的、订单中心直接退的都算，各只算一次 */
    @Test
    void refundAfterTheCloseCountsOnTheDayItWasRefunded() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.returned("R0", "B1", "APPROVED", "NOT_REQUESTED");
            c.refunded("R0", "SO-B1", 100, c.at(DAY, 10));
            c.prepaid("B1X", "PAID", 1200, 1200, 100);
            var signed = c.sign(c.preview());
            c.sql.update("UPDATE fnb_close_run SET signed_at=?", LocalDateTime.ofInstant(c.at(DAY.plusDays(1), 5),
                    ZoneOffset.UTC));

            c.prepaid("B1", 300);
            c.returned("R1", "B1", "APPROVED", "NOT_REQUESTED");
            c.refunded("R1", "SO-B1", 300, c.at(DAY.plusDays(1), 12));
            c.directRefund("X1", "B1X", 200, c.at(DAY.plusDays(1), 13));
            c.prepaid("B9", "REFUNDED", 500, 500, 500);
            c.sql.update("UPDATE fnb_order_batch SET business_date=? WHERE batch_no='B9'", DAY.plusDays(1));
            c.returned("R9", "B9", "APPROVED", "NOT_REQUESTED");
            c.refunded("R9", "SO-B9", 500, c.at(DAY.plusDays(1), 14));

            assertThat(c.report().withClosing(null)).as("关了的那天不变").isEqualTo(signed.report());
            var next = c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(1), "CNY"));
            assertThat(next.money()).isEqualTo(new Money(500, 1000, -500, 0, 0, 0, 500));
            assertThat(next.lateRefunded()).extracting(Issue::sourceRef, Issue::reason, Issue::handleAt,
                    Issue::businessDate, Issue::batchNo, Issue::amountMinor).containsExactly(
                    tuple("R1", "LATE_REFUNDED", "RETURN", DAY, "B1", 300L),
                    tuple("X1", "LATE_REFUNDED", "ORDER_EXCEPTION", DAY, "B1X", 200L));
            var third = c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(2), "CNY"));
            assertThat(third.lateRefunded()).as("只算在退的那天").isEmpty();
        });
    }

    /** 原来那天还没关：退款仍在它自己的合计里，退款当天不再算 */
    @Test
    void refundBeforeTheCloseStaysOnItsOwnDay() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 300);
            c.returned("R1", "B1", "APPROVED", "NOT_REQUESTED");
            c.refunded("R1", "SO-B1", 300, c.at(DAY.plusDays(1), 12));
            assertThat(c.report().money()).isEqualTo(new Money(1200, 300, 900, 0, 0, 0, 0));
            assertThat(c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(1), "CNY")).money())
                    .isEqualTo(new Money(0, 0, 0, 0, 0, 0, 0));
        });
    }

    /** 坐过切日的一桌：退款按各批应收分摊，只有关了帐那天的份算到今天，今天自己那份不重复 */
    @Test
    void refundOfATableAcrossTheCutoverIsNotCountedTwice() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.postpaid("B2", "C1");
            c.sql.update("UPDATE fnb_order_batch SET business_date=? WHERE batch_no='B2'", DAY.plusDays(1));
            c.check("C1", DAY, "CLOSED", "RELEASED");
            c.bill("SET1", "C1", "PAID", 2400, 2400, 0, new java.util.TreeMap<>(Map.of("B1", 1200L, "B2", 1200L)));
            c.sign(c.preview());
            c.sql.update("UPDATE fnb_close_run SET signed_at=?", LocalDateTime.ofInstant(c.at(DAY.plusDays(1), 5),
                    ZoneOffset.UTC));
            c.views.computeIfPresent("SO-SET1", (no, v) -> new View(no, "SET1", "PAID", "CNY", 2400, 2400, 400));
            c.returned("R1", "B1", "APPROVED", "NOT_REQUESTED");
            c.refunded("R1", "SO-SET1", 400, c.at(DAY.plusDays(1), 12));
            var next = c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(1), "CNY"));
            assertThat(next.money()).isEqualTo(new Money(1200, 400, 800, 0, 0, 0, 200));
        });
    }

    /** 先签后天、再补签明天：补收只列一次，补签那天的未收也不会漏 */
    @Test
    void daysSignedOutOfOrderStillCountLateMoneyOnce() {
        run(c -> {
            c.pickup("B1");
            c.accept(c.preview());
            c.pickup("B2");
            c.sql.update("UPDATE fnb_order_batch SET business_date=? WHERE batch_no='B2'", DAY.plusDays(1));
            c.paidPickup("B1", c.at(DAY.plusDays(2), 12));
            var third = c.service.preview("E", "S", "MAKER", new PreviewReq(DAY.plusDays(2), "CNY"), c.owners, "D3");
            assertThat(third.report().lateCollected()).extracting(Issue::sourceRef).containsExactly("B1");
            c.sign(third);

            var second = c.service.preview("E", "S", "MAKER", new PreviewReq(DAY.plusDays(1), "CNY"), c.owners, "D2");
            assertThat(second.report().lateCollected()).as("后天那份已经列过").isEmpty();
            c.accept(second);

            c.paidPickup("B2", c.at(DAY.plusDays(3), 12));
            var fourth = c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(3), "CNY"));
            assertThat(fourth.lateCollected()).extracting(Issue::sourceRef).containsExactly("B2");
            assertThat(fourth.money().lateCollectedMinor()).isEqualTo(1200);
        });
    }

    /** 隔两天才收到、中间那天还没关：只列在收到钱的那天；中间那天仍是未收，后来才关也不会漏、不会重复 */
    @Test
    void lateMoneyIsListedOnlyOnTheDayItWasPaid() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.check("C1", DAY, "OPEN", "RELEASED");
            c.pickup("B2");
            c.accept(c.preview());
            c.closed("C1", c.at(DAY.plusDays(2), 12));
            c.bill("SET1", "C1", "PAID", 1200, 1200, 0, Map.of("B1", 1200L));
            c.paidPickup("B2", c.at(DAY.plusDays(2), 13));

            assertThat(c.late(1)).isEmpty();
            assertThat(c.on(1).uncollected()).extracting(Issue::sourceRef, Issue::reason, Issue::amountMinor)
                    .containsExactly(tuple("B2", "PICKUP_UNPAID", 1200L), tuple("C1", "RELEASED_UNPAID", 1200L));
            assertThat(c.on(1).money().uncollectedMinor()).as("早先的不算进这天").isZero();
            assertThat(c.late(2)).containsExactlyInAnyOrder("C1", "B2");
            assertThat(c.late(3)).as("收到钱的那天还没关，由它列").isEmpty();

            c.sign(c.preview(1));
            assertThat(c.late(2)).as("中间那天后来才关，也找得到").containsExactlyInAnyOrder("C1", "B2");
            c.sign(c.preview(2));
            assertThat(c.on(2).money().lateCollectedMinor()).isEqualTo(2400);
            assertThat(c.late(3)).isEmpty();
        });
    }

    /** 收到钱的那天已经关了才知道：记到之后第一个没关的日子；没有收款时刻的也只列一天 */
    @Test
    void lateMoneyOfAClosedDayGoesToTheNextOpenDay() {
        run(c -> {
            c.pickup("B1");
            c.pickup("B2");
            c.accept(c.preview());
            c.sign(c.preview(1));
            c.paidPickup("B1", c.at(DAY.plusDays(1), 12));
            c.paidPickup("B2");
            assertThat(c.late(2)).containsExactlyInAnyOrder("B1", "B2");
            assertThat(c.late(3)).isEmpty();
            c.sign(c.preview(2));
            assertThat(c.late(3)).isEmpty();
        });
    }

    /** 坐过切日的桌走了才收到：隔天那几批已经算在隔天的实收里，补收只算前一天的 */
    @Test
    void lateMoneyOfATableAcrossTheCutoverIsNotCountedTwice() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.postpaid("B2", "C1");
            c.sql.update("UPDATE fnb_order_batch SET business_date=? WHERE batch_no='B2'", DAY.plusDays(1));
            c.check("C1", DAY, "OPEN", "RELEASED");
            assertThat(c.accept(c.preview()).report().money().uncollectedMinor()).isEqualTo(2400);
            c.closed("C1", c.at(DAY.plusDays(1), 12));
            c.bill("SET1", "C1", "PAID", 2400, 2400, 0, new java.util.TreeMap<>(Map.of("B1", 1200L, "B2", 1200L)));
            assertThat(c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(1), "CNY")).money())
                    .isEqualTo(new Money(1200, 0, 1200, 0, 0, 1200, 0));
        });
    }

    /** 一个人的店：自己预览自己签，两步都留名；没开营业日的，预览时顺手开 */
    @Test
    void onePersonCanPreviewAndSign() {
        run(c -> {
            var preview = c.preview();
            var signed = c.service.sign("E", "S", "MAKER",
                    new SignReq(preview.closeNo(), preview.snapshotHash(), null), "ONE");
            assertThat(signed.previewedBy()).isEqualTo("MAKER");
            assertThat(signed.signedBy()).isEqualTo("MAKER");
            assertThat(c.dayStatus()).isEqualTo("CLOSED");
        });
    }

    /** 后付外带：没收 → 正在收 → 收在另一张单上；对不上零售订单的拦住；作废的算坏帐 */
    @Test
    void pickupFollowsTheBillThatCollectedIt() {
        run(c -> {
            c.pickup("B1");
            assertThat(c.report().uncollected()).extracting(Issue::sourceRef, Issue::amountMinor)
                    .containsExactly(tuple("B1", 1200L));

            c.pickupBill("B1", "FROZEN", null, 1100);
            assertThat(c.report().issues()).as("还没建成门店订单，没人付得了").isEmpty();
            assertThat(c.report().money().uncollectedMinor()).isEqualTo(1100);

            c.pickupBill("B1", "COLLECTING", "OS-B1", 1100);
            assertThat(c.report().uncollected()).isEmpty();
            assertThat(c.report().issues()).extracting(Issue::kind, Issue::sourceRef, Issue::reason, Issue::amountMinor)
                    .containsExactly(tuple("PAY_UNKNOWN", "B1", "PICKUP_SETTLING", 1100L));

            c.pickupBill("B1", "SETTLED", "OS-B1", 1100);
            assertThat(c.report().issues()).extracting(Issue::reason).containsExactly("PAYMENT_UNCONFIRMED");
            c.views.put("OS-B1", new View("OS-B1", "SET-B1", "PAID", "CNY", 1100, 1100, 300));
            var collected = c.report();
            assertThat(collected.issues()).isEmpty();
            assertThat(collected.uncollected()).isEmpty();
            assertThat(collected.money()).as("只算收了钱的那张").isEqualTo(new Money(1100, 300, 800, 0, 0, 0, 0));
            assertThat(collected.settlementAttemptCount()).isEqualTo(1);

            c.pickup("B2");
            c.sql.update("INSERT INTO fnb_operation_receipt(entity_no,store_no,operation_no,object_type,object_no,action,"
                    + "request_no,result_json,created_at) VALUES('E','S','OP2','ORDER_BATCH','B2','CANCEL_UNPAID','K2',"
                    + "'{\"unpaidMinor\":1200,\"currency\":\"CNY\"}',CURRENT_TIMESTAMP)");
            assertThat(c.report().uncollected()).isEmpty();
            assertThat(c.report().money()).isEqualTo(new Money(1100, 300, 800, 0, 1200, 0, 0));

            c.pickup("B3");
            c.sql.update("DELETE FROM fnb_core_order_binding WHERE batch_no='B3'");
            assertThat(c.report().issues()).extracting(Issue::sourceRef, Issue::reason)
                    .containsExactly(tuple("B3", "PAYMENT_UNCONFIRMED"));
        });
    }

    // ------------------------------------------------------------------ 金额

    /** 一批拆到两桌：两张结帐单各收各的，合起来是整批；跨日的桌只算这天那批 */
    @Test
    void tableMoneyIsSharedByBatch() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.sql.update("INSERT INTO fnb_check_line_membership(entity_no,store_no,check_no,batch_no,food_line_no,"
                    + "active_line_no) VALUES('E','S','C2','B1','B1-L2','B1-L2')");
            c.check("C1", DAY, "CLOSED", "RELEASED");
            c.check("C2", DAY, "CLOSED", "RELEASED");
            c.bill("SET1", "C1", "PAID", 800, 800, 100, Map.of("B1", 800L));
            c.bill("SET2", "C2", "PAID", 360, 360, 0, Map.of("B1", 400L));
            assertThat(c.report().issues()).isEmpty();
            assertThat(c.report().money()).isEqualTo(new Money(1160, 100, 1060, 0, 0, 0, 0));

            // 第三桌坐过了切日：前一天 100、这天 200，一起收了 299
            c.postpaid("B8", "C3");
            c.postpaid("B9", "C3");
            c.sql.update("UPDATE fnb_order_batch SET business_date=? WHERE batch_no='B8'", DAY.minusDays(1));
            c.check("C3", DAY.minusDays(1), "CLOSED", "RELEASED");
            c.bill("SET3", "C3", "PAID", 299, 299, 0, new java.util.TreeMap<>(Map.of("B8", 100L, "B9", 200L)));
            long today = c.report().money().collectedMinor() - 1160;
            long before = c.service.report("E", "S", "A", new PreviewReq(DAY.minusDays(1), "CNY")).money()
                    .collectedMinor();
            assertThat(before).isEqualTo(99);
            assertThat(today + before).isEqualTo(299);
        });
    }

    /** 顾客线上付的，零售的「已收」是 0、状态是已付清：按应付算收足 */
    @Test
    void onlinePaymentCountsAsCollectedInFull() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 0, 300);
            assertThat(c.report().issues()).isEmpty();
            assertThat(c.report().money()).isEqualTo(new Money(1200, 300, 900, 0, 0, 0, 0));
        });
    }

    @Test
    void writtenOffTableCountsAsLossNotRevenue() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.check("C1", DAY, "VOIDED", "RELEASED");
            c.sql.update("INSERT INTO fnb_operation_receipt(entity_no,store_no,operation_no,object_type,object_no,action,"
                    + "request_no,result_json) VALUES('E','S','OP','CHECK','C1','CANCEL','K',"
                    + "'{\"unpaidMinor\":1200,\"currency\":\"CNY\"}')");
            assertThat(c.report().issues()).isEmpty();
            assertThat(c.report().money()).isEqualTo(new Money(0, 0, 0, 0, 1200, 0, 0));
        });
    }

    @Test
    void retailReceivableCorrectionsAreReportedAndReadOutsideATransaction() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.core.put("B1", new IndustryOrderPort.Result("ROOT-B1", "SO-B1", "Q", "PAID", "CNY", 1200L, 1, 3, List.of(),
                    "PREPAY", "COMPLETED", false, null, 1000L, -200L));
            var report = c.report();
            assertThat(report.effectiveReceivableMinor()).isEqualTo(1000);
            assertThat(report.receivableAdjustmentMinor()).isEqualTo(-200);
            assertThat(report.quantitiesByUnit().get("EA")).isEqualByComparingTo("2");
        });
    }

    // ------------------------------------------------------------------ 结转与更正

    /** 没落定的单两个人确认后可以结转；原单落定以后，后一天就不再列 */
    @Test
    void unfinishedOrderCanBeCarriedByTwoPeopleAndClearsOnceDone() {
        run(c -> {
            c.batch("B1", null, "UNKNOWN", "PREPAY");
            c.day();
            var next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT");
            var preview = c.preview();
            refused(ErrorCode.FOOD_DAY_UNRESOLVED, () -> c.sign(preview));
            var row = c.service.exceptions("E", "S", "A", preview.closeNo()).getFirst();
            var proposal = new ProposeCarryReq(row.version(), "OWNER", next.dayNo(), "明天接着查");
            var proposed = c.service.proposeCarry("E", "S", "MAKER", preview.closeNo(), row.exceptionNo(), proposal, "P");
            assertThat(proposed.status()).isEqualTo("ASSIGNED");
            var approve = new ApproveCarryReq(proposed.version());
            refused(ErrorCode.FOOD_CARRY_SAME_PERSON, () -> c.service.approveCarry("E", "S", "MAKER", preview.closeNo(),
                    row.exceptionNo(), approve, "A1"));
            refused(ErrorCode.CONFLICT, () -> c.service.approveCarry("E", "S", "CHECKER", preview.closeNo(),
                    row.exceptionNo(), new ApproveCarryReq(proposed.version() + 1), "A2"));
            var approved = c.service.approveCarry("E", "S", "CHECKER", preview.closeNo(), row.exceptionNo(), approve, "A3");
            assertThat(approved.status()).isEqualTo("CARRIED");
            assertThat(c.service.approveCarry("E", "S", "CHECKER", preview.closeNo(), row.exceptionNo(), approve, "A4"))
                    .isEqualTo(approved);
            c.sign(preview);
            assertThat(c.dayStatus()).isEqualTo("CLOSED");

            var tomorrow = new PreviewReq(DAY.plusDays(1), "CNY");
            assertThat(c.service.report("E", "S", "A", tomorrow).issues()).extracting(Issue::kind, Issue::sourceRef,
                    Issue::reason).containsExactly(tuple("SYNC", row.exceptionNo(), "CARRIED"));
            c.sql.update("UPDATE fnb_order_batch SET status='CANCELLED'");
            assertThat(c.service.report("E", "S", "A", tomorrow).issues()).isEmpty();
        });
    }

    /** 送单没落定、留到隔天才查清成单，这时才收的钱：先付单、后付外带、整桌后付，三天的日结加起来都要正好算一次 */
    @ParameterizedTest
    @ValueSource(strings = {"PREPAY", "PICKUP", "TABLE"})
    void moneyOfAnOrderSettledAfterItWasCarriedIsCountedOnce(String way) {
        run(c -> {
            c.pendingOrder(way);
            var first = c.carryOver(0, 1);
            // 隔天查清成单，客人 12 点付清
            c.settledLater(way, c.at(DAY.plusDays(1), 12));
            assertThat(c.on(1).lateCollected()).extracting(Issue::sourceRef, Issue::businessDate, Issue::amountMinor)
                    .containsExactly(tuple("TABLE".equals(way) ? "C1" : "B1", DAY, 1200L));
            assertThat(c.on(1).issues()).as("查清了就不再列结转").isEmpty();
            assertThat(c.late(2)).as("收到钱那天还没关，由它列").isEmpty();
            var second = c.accept(c.preview(1));
            assertThat(c.on(1).withClosing(null)).as("签了再看不变").isEqualTo(second.report());
            var third = c.accept(c.preview(2));
            assertThat(Stream.of(first, second, third).map(close -> close.report().money())
                    .mapToLong(m -> m.collectedMinor() + m.lateCollectedMinor()).sum()).isEqualTo(1200);
            assertThat(c.report().withClosing(null)).as("原来那天不改").isEqualTo(first.report());
        });
    }

    /** 收到钱的那天已经签了、又往后留了一天才查清：算在之后第一个没签的日子 */
    @ParameterizedTest
    @ValueSource(strings = {"PREPAY", "PICKUP"})
    void carriedMoneyOfASignedDayGoesToTheNextOpenDay(String way) {
        run(c -> {
            c.pendingOrder(way);
            c.carryOver(0, 1);
            c.carryOver(1, 2);
            c.settledLater(way, c.at(DAY.plusDays(1), 12));
            assertThat(c.late(1)).as("签了的那天不改").isEmpty();
            assertThat(c.late(2)).containsExactly("B1");
            assertThat(c.late(3)).isEmpty();
            c.sign(c.preview(2));
            assertThat(c.late(3)).isEmpty();
        });
    }

    /** 付清了但说不出时间：算在留到的那天，不算在它之前还没关的日子 */
    @ParameterizedTest
    @ValueSource(strings = {"PREPAY", "PICKUP"})
    void carriedMoneyWithoutATimeGoesToTheDayItWasLeftFor(String way) {
        run(c -> {
            c.pendingOrder(way);
            c.carryOver(0, 2);
            c.settledLater(way, null);
            assertThat(c.late(1)).isEmpty();
            assertThat(c.late(2)).containsExactly("B1");
            assertThat(c.late(3)).isEmpty();
            c.sign(c.preview(2));
            assertThat(c.late(1)).isEmpty();
            assertThat(c.late(3)).isEmpty();
        });
    }

    /** 收到钱的那天先签、留到的那天后补签：只算一次 */
    @ParameterizedTest
    @ValueSource(strings = {"PREPAY", "PICKUP"})
    void carriedMoneyIsCountedOnceWhenDaysAreSignedOutOfOrder(String way) {
        run(c -> {
            c.pendingOrder(way);
            c.carryOver(0, 1);
            c.settledLater(way, c.at(DAY.plusDays(2), 12));
            assertThat(c.late(1)).as("那天结束时还没收到").isEmpty();
            assertThat(c.on(1).uncollected()).extracting(Issue::sourceRef, Issue::amountMinor)
                    .containsExactly(tuple("B1", 1200L));
            assertThat(c.sign(c.preview(2)).report().money().lateCollectedMinor()).isEqualTo(1200);
            assertThat(c.late(1)).isEmpty();
            assertThat(c.on(1).uncollected()).as("后天已经算过").isEmpty();
            c.sign(c.preview(1));
            assertThat(c.late(3)).isEmpty();
        });
    }

    /** 按顺序签、隔两天才付：留到的那天列未收，付的那天列补收 */
    @ParameterizedTest
    @ValueSource(strings = {"PREPAY", "PICKUP"})
    void carriedMoneyPaidAfterTheDayItWasLeftForIsFoundThroughItsUncollectedList(String way) {
        run(c -> {
            c.pendingOrder(way);
            c.carryOver(0, 1);
            c.settledLater(way, c.at(DAY.plusDays(2), 12));
            c.accept(c.preview(1));
            assertThat(c.late(2)).containsExactly("B1");
            c.sign(c.preview(2));
            assertThat(c.late(3)).isEmpty();
        });
    }

    /** 查清成单了还没付：先付单留在结转里、不能签；后付外带列未收，可以签，收了再列补收 */
    @Test
    void aCarriedOrderThatIsStillUnpaidStaysListed() {
        run(c -> {
            c.pendingOrder("PREPAY");
            c.carryOver(0, 1);
            c.sql.update("UPDATE fnb_order_batch SET status='BOUND' WHERE batch_no='B1'");
            c.bound("B1", View.AWAITING_PAYMENT, 1200, 0, 0);
            assertThat(c.on(1).issues()).extracting(Issue::reason).containsExactly("CARRIED");
            assertThat(c.on(1).uncollected()).isEmpty();
            c.sql.update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no='B1'");
            assertThat(c.on(1).issues()).as("超时关掉就消掉").isEmpty();
            assertThat(c.late(1)).isEmpty();
        });
        run(c -> {
            c.pendingOrder("PICKUP");
            c.carryOver(0, 1);
            c.sql.update("UPDATE fnb_order_batch SET status='ACCEPTED' WHERE batch_no='B1'");
            c.bound("B1", View.AWAITING_PAYMENT, 1200, 0, 0);
            var next = c.accept(c.preview(1));
            assertThat(next.report().issues()).isEmpty();
            assertThat(next.report().uncollected()).extracting(Issue::sourceRef, Issue::reason, Issue::businessDate,
                    Issue::amountMinor).containsExactly(tuple("B1", "PICKUP_UNPAID", DAY, 1200L));
            assertThat(next.report().money().uncollectedMinor()).as("早先的不算进这天").isZero();
            c.paidPickup("B1", c.at(DAY.plusDays(2), 12));
            assertThat(c.late(2)).containsExactly("B1");
        });
    }

    /** 补收之后再退款：退的算在退的那天，几天加起来正好是净收 */
    @Test
    void refundOfCarriedMoneyBalances() {
        run(c -> {
            c.pendingOrder("PREPAY");
            c.carryOver(0, 1);
            c.sql.update("UPDATE fnb_close_run SET signed_at=?", LocalDateTime.ofInstant(c.at(DAY.plusDays(1), 5),
                    ZoneOffset.UTC));
            c.settledLater("PREPAY", c.at(DAY.plusDays(1), 12));
            c.sign(c.preview(1));
            c.prepaid("B1", 300);
            c.returned("R1", "B1", "APPROVED", "NOT_REQUESTED");
            c.refunded("R1", "SO-B1", 300, c.at(DAY.plusDays(2), 12));
            assertThat(c.on(1).money()).isEqualTo(new Money(0, 0, 0, 0, 0, 1200, 0));
            assertThat(c.on(2).money()).isEqualTo(new Money(0, 300, -300, 0, 0, 0, 300));
        });
    }

    // ------------------------------------------------------------------ 还没办完的清单、再查一次

    private static CarryList mine(Context c, String actor) {
        return c.service.openCarries("E", "S", actor, false);
    }

    private static CarryList all(Context c) {
        return c.service.openCarries("E", "S", "BOSS", true);
    }

    /** 连着留了几天，日结与清单都说得出最早是哪张单、哪天的、谁负责、谁提的 */
    @Test
    void aCarriedItemStillNamesTheFirstOne() {
        run(c -> {
            c.pendingOrder("PREPAY");
            c.carryOver(0, 1);
            c.carryOver(1, 2);
            c.carryOver(2, 3);
            assertThat(c.on(3).issues()).singleElement().satisfies(i -> {
                assertThat(i.reason()).isEqualTo("CARRIED");
                assertThat(List.of(i.originalRef(), i.originalDate(), i.originalReason(), i.ownerNo(), i.proposedBy(),
                        i.carryReason())).containsExactly("B1", DAY, "ORDER_PENDING", "OWNER", "MAKER", "明天接着查");
                assertThat(i.ownerName()).as("姓名不进日结").isNull();
            });
            assertThat(all(c).all()).isTrue();
            assertThat(all(c).items()).singleElement().satisfies(i -> {
                assertThat(i.mine()).as("老板看得到，但不是交给他的").isFalse();
                assertThat(mine(c, "OWNER").items().getFirst().mine()).isTrue();
                assertThat(List.of(i.originalRef(), i.originalDate(), i.originalReason(), i.ownerNo(), i.proposedBy(),
                        i.carryReason(), i.carriedTo(), i.currency(), i.state())).containsExactly("B1", DAY,
                        "ORDER_PENDING", "OWNER", "MAKER", "明天接着查", DAY.plusDays(3), "CNY", "UNKNOWN");
                assertThat(i.outcome()).isEqualTo(CarryOutcome.UNKNOWN);
                assertThat(i.exceptionNo()).isEqualTo(c.on(3).issues().getFirst().sourceRef());
            });
            // 上一份快照记着原单，不用一天天往回找：前面的都没了也找得到
            c.sql.update("DELETE FROM fnb_close_exception WHERE next_day_no<>(SELECT day_no FROM fnb_business_day "
                    + "WHERE business_date=?)", DAY.plusDays(3));
            assertThat(all(c).items()).extracting(CarryItem::originalRef).containsExactly("B1");
        });
    }

    /** 以前签的快照没记原单，照旧往回找 */
    @Test
    void anOldSnapshotStillLeadsBackToTheFirstOne() {
        run(c -> {
            c.pendingOrder("PREPAY");
            c.carryOver(0, 1);
            c.carryOver(1, 2);
            c.carryOver(2, 3);
            var added = Set.of("originalRef", "originalDate", "originalReason", "ownerNo", "proposedBy", "carryReason");
            c.sql.queryForList("SELECT close_no,source_watermark FROM fnb_close_run").forEach(row -> {
                var report = c.json.readValue((String) row.get("source_watermark"), Map.class);
                ((List<Map<String, Object>>) report.get("issues")).forEach(i -> i.keySet().removeAll(added));
                c.sql.update("UPDATE fnb_close_run SET source_watermark=? WHERE close_no=?",
                        c.json.writeValueAsString(report), row.get("close_no"));
            });
            assertThat(c.on(3).issues()).extracting(Issue::originalRef, Issue::originalDate)
                    .containsExactly(tuple("B1", DAY));
            assertThat(all(c).items()).extracting(CarryItem::originalRef).containsExactly("B1");
        });
    }

    /** 负责人只看得到、也只查得到自己的；别人的与没有这个编号一样 */
    @Test
    void onlyTheOwnerOrAManagerSeesIt() {
        run(c -> {
            c.pendingOrder("PREPAY");
            c.carryOver(0, 1);
            String no = all(c).items().getFirst().exceptionNo();
            assertThat(mine(c, "OWNER").items()).extracting(CarryItem::exceptionNo).containsExactly(no);
            assertThat(mine(c, "OWNER").all()).isFalse();
            assertThat(mine(c, "MAKER").items()).as("提的人不是负责人").isEmpty();
            assertThat(c.service.checkCarry("E", "S", "OWNER", false, no).resolved()).isFalse();
            refused(ErrorCode.NOT_FOUND, () -> c.service.checkCarry("E", "S", "MAKER", false, no));
            refused(ErrorCode.NOT_FOUND, () -> c.service.checkCarry("E", "S", "BOSS", true, "NOPE"));
            refused(ErrorCode.NOT_FOUND, () -> c.service.checkCarry("E", "S2", "BOSS", true, no));
            assertThat(c.service.openCarries("E", "S2", "BOSS", true).items()).isEmpty();
        });
    }

    /** 每种结果；办完的从清单消掉，再按还是回结果，拿旧编号按也一样 */
    @Test
    void everyOutcomeOfAnOrderIsToldApart() {
        run(c -> {
            c.pendingOrder("PREPAY");
            c.carryOver(0, 1);
            String old = all(c).items().getFirst().exceptionNo();
            c.carryOver(1, 2);
            String no = all(c).items().getFirst().exceptionNo();
            assertThat(no).isNotEqualTo(old);
            c.sql.update("UPDATE fnb_order_batch SET status='BOUND' WHERE batch_no='B1'");
            c.bound("B1", View.AWAITING_PAYMENT, 1200, 0, 0);
            var expected = new LinkedHashMap<Runnable, CarryOutcome>();
            expected.put(() -> { }, CarryOutcome.WAIT_PAY);
            expected.put(() -> c.views.put("SO-B1", new View("SO-B1", "B1", "PAID", "CNY", 1200, 1200, 0)),
                    CarryOutcome.PAID);
            for (var status : Map.of("ACCEPTED", CarryOutcome.SENT, "FAILED", CarryOutcome.NOT_SENT, "CANCELLED",
                    CarryOutcome.CANCELLED, "CANCEL_PENDING", CarryOutcome.UNKNOWN).entrySet())
                expected.put(() -> c.sql.update("UPDATE fnb_order_batch SET status=?", status.getKey()), status.getValue());
            expected.forEach((change, outcome) -> {
                change.run();
                for (String each : List.of(no, old)) {
                    var answer = c.service.checkCarry("E", "S", "BOSS", true, each);
                    assertThat(answer.outcome()).isEqualTo(outcome);
                    assertThat(answer.resolved()).isEqualTo(outcome.resolved());
                    assertThat(answer.item().originalRef()).isEqualTo("B1");
                }
                assertThat(all(c).items()).extracting(CarryItem::outcome)
                        .containsExactlyElementsOf(outcome.resolved() ? List.of() : List.of(outcome));
                assertThat(c.on(2).issues()).as("和日结说的一样").hasSize(outcome.resolved() ? 0 : 1);
            });
        });
    }

    /** 外卖平台代收的，门店订单里没有收款，看原单付清没有；都不知道的不能当办完 */
    @Test
    void moneyCollectedByAPlatformIsReadFromTheOriginalOrder() {
        run(c -> {
            c.pendingOrder("PREPAY");
            c.carryOver(0, 1);
            c.sql.update("UPDATE fnb_order_batch SET status='BOUND' WHERE batch_no='B1'");
            c.bound("B1", View.AWAITING_PAYMENT, 1200, 0, 0);
            c.views.clear();
            assertThat(all(c).items()).extracting(CarryItem::outcome).containsExactly(CarryOutcome.UNKNOWN);
            c.core.put("B1", c.result("B1", "PAID", 1200));
            assertThat(all(c).items()).isEmpty();
        });
    }

    /** 零售不通：清单照样看得到，写着还不知道；再查说没查到；日结不能当没事 */
    @Test
    void theListIsStillReadableWhenRetailIsDown() {
        run(c -> {
            c.pendingOrder("PREPAY");
            c.carryOver(0, 1);
            c.sql.update("UPDATE fnb_order_batch SET status='BOUND' WHERE batch_no='B1'");
            c.bound("B1", View.AWAITING_PAYMENT, 1200, 0, 0);
            c.retailDown = true;
            assertThat(all(c).items()).extracting(CarryItem::outcome, CarryItem::state)
                    .containsExactly(tuple(CarryOutcome.UNKNOWN, "BOUND"));
            var answer = c.service.checkCarry("E", "S", "BOSS", true, all(c).items().getFirst().exceptionNo());
            assertThat(answer.checked()).isFalse();
            assertThat(answer.resolved()).isFalse();
            assertThatThrownBy(() -> c.on(1)).isInstanceOf(IllegalStateException.class);
        });
    }

    /** 营运事项、预订、交接：没有别的可查，只重读那一件现在的状态 */
    @Test
    void otherCarriedItemsOnlyReadTheirOwnState() {
        run(c -> {
            var noon = LocalDateTime.ofInstant(c.at(DAY, 12), ZoneOffset.UTC);
            c.sql.update("INSERT INTO fnb_operation_case(entity_no,store_no,case_no,source_kind,source_no,status,version,"
                    + "created_at) VALUES('E','S','CASE1','X','X1','OPEN',0,?)", noon);
            c.sql.update("INSERT INTO fnb_service_form(entity_no,store_no,form_no,kind,status,version,starts_at) "
                    + "VALUES('E','S','FORM1','BANQUET','BOOKED',0,?)", noon);
            c.sql.update("INSERT INTO ind_assignment(tenant_no,entity_no,store_no,assignment_no,target_type,target_no,"
                    + "personnel_no,assignment_kind,handover_no,handover_reason,source_hash,status,version,created_at,"
                    + "created_by,deleted) VALUES('MAIN','E','S','AS1','CHECK','C1','SF9','RESPONSIBLE','HAND1','换班',?,"
                    + "'PENDING',0,?,'SF1',0)", "a".repeat(64), noon);
            c.carryOver(0, 1);
            assertThat(all(c).items()).extracting(CarryItem::originalRef, CarryItem::originalReason, CarryItem::outcome,
                    CarryItem::state).containsExactlyInAnyOrder(
                    tuple("CASE1", "OPERATION_CASE", CarryOutcome.PENDING, "OPEN"),
                    tuple("FORM1", "SERVICE_FORM", CarryOutcome.PENDING, "BOOKED"),
                    tuple("HAND1", "HANDOVER", CarryOutcome.PENDING, "PROPOSED"));
            assertThat(c.on(1).issues()).hasSize(3);
            var form = all(c).items().stream().filter(i -> "FORM1".equals(i.originalRef())).findFirst().orElseThrow();
            c.sql.update("UPDATE fnb_operation_case SET status='RESOLVED'");
            c.sql.update("UPDATE fnb_service_form SET status='NO_SHOW'");
            c.sql.update("UPDATE ind_assignment SET status='ACTIVE'");
            assertThat(all(c).items()).isEmpty();
            assertThat(c.on(1).issues()).isEmpty();
            var answer = c.service.checkCarry("E", "S", "BOSS", true, form.exceptionNo());
            assertThat(List.of(answer.resolved(), answer.checked(), answer.outcome(), answer.state()))
                    .containsExactly(true, true, CarryOutcome.DONE, "NO_SHOW");
        });
    }

    /** 没有结转的店，日结内容和摘要跟以前一模一样；摘要取自改动前的实现 */
    @Test
    void theDigestOfAnOrdinaryDayDoesNotChange() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.pickup("B2");
            c.pickup("B3");
            var first = c.accept(c.preview());
            c.paidPickup("B2", c.at(DAY.plusDays(1), 12));
            assertThat(List.of(first.report().sourceHash(), c.on(1).sourceHash())).containsExactly("29011e397e2b4861f2a747e4e4c4aa4d137972b15a390484ad9dabe307a7a2cd",
                    "0c8c9309e2c61a07ee568505cdf86875f9fdca8a762dab7953201472ab898a6d");
        });
    }

    /** 两位主管各用自己的手机：内容没变，后一个人预览到的就是有提案的那份，同意后能直接签 */
    @Test
    void theOtherManagerPreviewsTheSameCloseAndFindsTheProposal() {
        run(c -> {
            c.batch("B1", null, "UNKNOWN", "PREPAY");
            c.day();
            var next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT");
            var mine = c.preview();
            var row = c.service.exceptions("E", "S", "MAKER", mine.closeNo()).getFirst();
            c.service.proposeCarry("E", "S", "MAKER", mine.closeNo(), row.exceptionNo(),
                    new ProposeCarryReq(row.version(), "OWNER", next.dayNo(), "明天接着查"), "P");

            var theirs = c.service.preview("E", "S", "CHECKER", QUERY, c.owners, "OTHER-PHONE");
            assertThat(theirs).isEqualTo(mine);
            assertThat(theirs.previewedBy()).as("记的是先预览的人").isEqualTo("MAKER");
            var waiting = c.service.exceptions("E", "S", "CHECKER", theirs.closeNo()).getFirst();
            assertThat(waiting.status()).isEqualTo("ASSIGNED");
            c.service.approveCarry("E", "S", "CHECKER", theirs.closeNo(), waiting.exceptionNo(),
                    new ApproveCarryReq(waiting.version()), "A");
            assertThat(c.preview()).as("同意以后再预览还是这份").isEqualTo(mine);
            assertThat(c.count("fnb_close_run")).isEqualTo(1);
            assertThat(c.count("fnb_close_exception")).isEqualTo(1);
            c.sign(theirs);
            assertThat(c.dayStatus()).isEqualTo("CLOSED");
        });
    }

    private static ExceptionVO item(Context c, CloseVO close, String source) {
        return c.service.exceptions("E", "S", "A", close.closeNo()).stream()
                .filter(row -> source.equals(row.sourceRef())).findFirst().orElseThrow();
    }

    private static ExceptionVO propose(Context c, CloseVO close, String source, String nextDayNo) {
        var row = item(c, close, source);
        return c.service.proposeCarry("E", "S", "MAKER", close.closeNo(), row.exceptionNo(),
                new ProposeCarryReq(row.version(), "OWNER", nextDayNo, "明天接着查"), "P" + source);
    }

    private static ExceptionVO approve(Context c, CloseVO close, String source, String actor) {
        var row = item(c, close, source);
        return c.service.approveCarry("E", "S", actor, close.closeNo(), row.exceptionNo(),
                new ApproveCarryReq(row.version()), "A" + source + actor);
    }

    /** 内容变了另建一份：没办完的那几件，提案与同意原样带过去，旧的那份不改；两个人的检查照旧 */
    @Test
    void aChangedDayKeepsTheEarlierProposalsAndApprovals() {
        run(c -> {
            c.batch("B1", null, "UNKNOWN", "PREPAY");
            c.batch("B3", null, "UNKNOWN", "PREPAY");
            c.day();
            var next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT");
            var old = c.preview();
            propose(c, old, "B1", next.dayNo());
            var approved = approve(c, old, "B1", "CHECKER");
            var proposed = propose(c, old, "B3", next.dayNo());
            c.prepaid("B2", "PAID", 500, 500, 0);

            var renewed = c.preview();
            assertThat(renewed.revision()).isEqualTo(2);
            assertThat(item(c, renewed, "B1")).usingRecursiveComparison()
                    .ignoringFields("exceptionNo", "closeNo", "version").isEqualTo(approved);
            assertThat(item(c, renewed, "B3")).usingRecursiveComparison()
                    .ignoringFields("exceptionNo", "closeNo", "version").isEqualTo(proposed);
            assertThat(item(c, old, "B1")).isEqualTo(approved);
            assertThat(item(c, old, "B3")).isEqualTo(proposed);

            refused(ErrorCode.FOOD_DAY_UNRESOLVED, () -> c.sign(renewed));
            refused(ErrorCode.FOOD_CARRY_SAME_PERSON, () -> approve(c, renewed, "B3", "MAKER"));
            approve(c, renewed, "B3", "CHECKER");
            sameClose(c.preview(), renewed);
            c.sign(renewed);
            assertThat(c.dayStatus()).isEqualTo("CLOSED");
            assertThat(c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(1), "CNY")).issues())
                    .extracting(Issue::sourceRef).containsExactlyInAnyOrder(
                            item(c, renewed, "B1").exceptionNo(), item(c, renewed, "B3").exceptionNo());
        });
    }

    /** 办完了的不带；只从最新那份带，中间没有的，更早那份上的提案不会又冒出来 */
    @Test
    void aFinishedItemDoesNotBringAnOldProposalBack() {
        run(c -> {
            c.batch("B1", null, "UNKNOWN", "PREPAY");
            c.day();
            var next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT");
            var first = c.preview();
            propose(c, first, "B1", next.dayNo());
            approve(c, first, "B1", "CHECKER");
            c.sql.update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no='B1'");
            assertThat(c.service.exceptions("E", "S", "A", c.preview().closeNo())).isEmpty();
            c.sql.update("UPDATE fnb_order_batch SET status='UNKNOWN' WHERE batch_no='B1'");
            var third = c.preview();
            assertThat(third.revision()).isEqualTo(3);
            var row = item(c, third, "B1");
            assertThat(row.status()).isEqualTo("OPEN");
            assertThat(row.proposedBy()).isNull();
            assertThat(row.approvedBy()).isNull();
        });
    }

    /** 要去的那天已经签了、负责人不在了：提案不算数，要重新提。内容没变也一样，不然这天永远签不掉 */
    @Test
    void aProposalThatNoLongerStandsHasToBeMadeAgain() {
        for (boolean changed : List.of(true, false)) for (boolean ownerLeft : List.of(true, false)) run(c -> {
            c.batch("B1", null, "UNKNOWN", "PREPAY");
            c.day();
            var next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT");
            var later = c.service.open("E", "S", "MAKER", DAY.plusDays(2), "LATER");
            var old = c.preview();
            propose(c, old, "B1", next.dayNo());
            approve(c, old, "B1", "CHECKER");
            if (ownerLeft) c.owners.clear();
            else c.sign(c.preview(1));
            if (changed) c.prepaid("B2", "PAID", 500, 500, 0);

            var renewed = c.preview();
            assertThat(renewed.closeNo()).isNotEqualTo(old.closeNo());
            var row = item(c, renewed, "B1");
            assertThat(row.status()).isEqualTo("OPEN");
            assertThat(row.ownerNo()).isNull();
            assertThat(row.approvedBy()).isNull();
            sameClose(c.preview(), renewed);
            refused(ErrorCode.FOOD_DAY_UNRESOLVED, () -> c.sign(renewed));
            c.owners.add("OWNER");
            propose(c, renewed, "B1", later.dayNo());
            approve(c, renewed, "B1", "CHECKER");
            assertThat(c.sign(renewed).status()).isEqualTo("SIGNED");
        });
    }

    /** 已经有新的一份，还拿旧的那份来提、来同意：明说要重新预览，一个字都不写 */
    @Test
    void anOldCloseNoLongerTakesProposalsOrApprovals() {
        run(c -> {
            c.batch("B1", null, "UNKNOWN", "PREPAY");
            c.batch("B3", null, "UNKNOWN", "PREPAY");
            c.day();
            var next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT");
            var old = c.preview();
            propose(c, old, "B1", next.dayNo());
            var before = c.service.exceptions("E", "S", "A", old.closeNo());
            c.prepaid("B2", "PAID", 500, 500, 0);
            var renewed = c.preview();
            refused(ErrorCode.FOOD_DAY_CHANGED, () -> approve(c, old, "B1", "CHECKER"));
            refused(ErrorCode.FOOD_DAY_CHANGED, () -> propose(c, old, "B3", next.dayNo()));
            assertThat(c.service.exceptions("E", "S", "A", old.closeNo())).isEqualTo(before);
            approve(c, renewed, "B1", "CHECKER");
            assertThat(item(c, renewed, "B1").status()).isEqualTo("CARRIED");
        });
    }

    /** 牵涉钱的不能结转；往前结转、结转到已签的那天都不行 */
    @Test
    void onlyOperationalItemsCanBeCarriedForward() {
        run(c -> {
            c.batch("B1", null, "UNKNOWN", "PREPAY");
            c.prepaid("B2", View.AWAITING_PAYMENT, 1200, 0, 0);
            c.day();
            String today = c.service.open("E", "S", "MAKER", DAY, "SAME").dayNo();
            String next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT").dayNo();
            var preview = c.preview();
            var rows = c.service.exceptions("E", "S", "A", preview.closeNo());
            assertThat(rows).hasSize(2);
            for (var row : rows) {
                boolean money = "AR".equals(row.kind());
                refused(ErrorCode.CONFLICT, () -> c.service.proposeCarry("E", "S", "MAKER", preview.closeNo(),
                        row.exceptionNo(), new ProposeCarryReq(0L, "OWNER", money ? next : today, "原因"), "K"));
            }
            c.sql.update("UPDATE fnb_business_day SET current_close_refs='{\"CNY\":\"X\"}' WHERE day_no=?", next);
            var sync = rows.stream().filter(r -> "SYNC".equals(r.kind())).findFirst().orElseThrow();
            refused(ErrorCode.CONFLICT, () -> c.service.proposeCarry("E", "S", "MAKER", preview.closeNo(),
                    sync.exceptionNo(), new ProposeCarryReq(0L, "OWNER", next, "原因"), "K"));
        });
    }

    /** 更正记在后一天，不动已签的那份，也不拦后一天关帐 */
    @Test
    void correctionIsRecordedOnTheCurrentDayOnly() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.day();
            var signed = c.sign(c.preview());
            var next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT");
            var now = LocalDateTime.now(ZoneOffset.UTC);
            c.sql.update("UPDATE fnb_business_day SET starts_at=?,ends_at=? WHERE day_no=?", now.minusHours(1),
                    now.plusHours(1), next.dayNo());
            refused(ErrorCode.CONFLICT, () -> c.service.adjust("E", "S", "A",
                    new AdjustmentReq(signed.closeNo(), signed.dayNo(), "ROOT-B1", "原因", "SF2"), "K1"));
            var request = new AdjustmentReq(signed.closeNo(), next.dayNo(), "ROOT-B1", "原因", "SF2");
            var first = c.service.adjust("E", "S", "A", request, "K2");
            assertThat(c.service.adjust("E", "S", "A", request, "K3").operationNo()).isEqualTo(first.operationNo());
            assertThat(c.count("fnb_close_adjustment")).isEqualTo(1);
            refused(ErrorCode.CONFLICT, () -> c.service.adjust("E", "S", "A",
                    new AdjustmentReq(signed.closeNo(), next.dayNo(), "ROOT-B1", "原因", "SF3"), "K4"));
            assertThat(c.sql.queryForObject("SELECT approval_ref FROM fnb_close_adjustment", String.class))
                    .isEqualTo("CHOSEN_BY_PROPOSER:SF2");
            assertThat(c.service.adjustments("E", "S", "A", signed.closeNo())).singleElement().satisfies(row -> {
                assertThat(row.adjustmentNo()).isEqualTo(first.operationNo());
                assertThat(row.dayNo()).isEqualTo(next.dayNo());
                assertThat(row.coreReference()).isEqualTo("ROOT-B1");
                assertThat(row.proposerNo()).isEqualTo("A");
                assertThat(row.approverNo()).isEqualTo("SF2");
                assertThat(row.approvalKind()).isEqualTo("CHOSEN_BY_PROPOSER");
                assertThat(row.createdAt()).isCloseTo(java.time.Instant.now(),
                        org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MINUTES));
            });
            refused(ErrorCode.NOT_FOUND, () -> c.service.adjustments("E", "S", "A", "NONE"));
            // 以前随手填的批准编号照原文列出来，不说成是选的同意人
            c.sql.update("UPDATE fnb_close_adjustment SET approval_ref='批'");
            assertThat(c.service.adjustments("E", "S", "A", signed.closeNo())).singleElement().satisfies(row -> {
                assertThat(row.approverNo()).isEqualTo("批");
                assertThat(row.approvalKind()).isNull();
            });
            assertThat(c.service.get("E", "S", "A", signed.closeNo())).isEqualTo(signed);
            assertThat(c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(1), "CNY")).issues()).isEmpty();
        });
    }

    /** 单号打错，或是别天的单：说得出是找不到单，不叫人重试 */
    @Test
    void correctionNeedsAnOrderOfThatDay() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.day();
            var signed = c.sign(c.preview());
            var next = c.service.open("E", "S", "MAKER", DAY.plusDays(1), "NEXT");
            var now = LocalDateTime.now(ZoneOffset.UTC);
            c.sql.update("UPDATE fnb_business_day SET starts_at=?,ends_at=? WHERE day_no=?", now.minusHours(1),
                    now.plusHours(1), next.dayNo());
            refused(ErrorCode.FOOD_ADJUST_ORDER_MISSING, () -> c.service.adjust("E", "S", "A",
                    new AdjustmentReq(signed.closeNo(), next.dayNo(), "TYPO", "原因", "SF2"), "K1"));
            assertThat(c.count("fnb_close_adjustment")).isZero();
        });
    }

    @Test
    void foreignStoreIsRefusedAndTamperedSnapshotCannotBeSigned() {
        run(c -> {
            refused(ErrorCode.FORBIDDEN, () -> c.service.report("OTHER", "S", "A", QUERY));
            c.day();
            var preview = c.preview();
            var tree = (tools.jackson.databind.node.ObjectNode) c.json.readTree(
                    c.sql.queryForObject("SELECT source_watermark FROM fnb_close_run", String.class));
            tree.put("requestedDueMinor", 1L);
            c.sql.update("UPDATE fnb_close_run SET source_watermark=?", tree.toString());
            refused(ErrorCode.CONFLICT, () -> c.sign(preview));
        });
    }

    // ------------------------------------------------------------------ 准备

    /** 赠菜单列、不算实收；撤销的不算。整桌全赠没有收款单，照样能关帐 */
    @Test
    void giftedDishesAreReportedApartFromMoney() {
        run(c -> {
            c.check("C1", DAY, "CLOSED", "RELEASED");
            c.postpaid("B1", "C1");
            c.sql.update("INSERT INTO fnb_settlement(entity_no,store_no,settlement_no,quote_ref,status,currency,due_amount,"
                    + "request_snapshot) VALUES('E','S','FS1','CHECK:C1','SETTLED','CNY',0,'{\"seenBatchNos\":[\"B1\"]}')");
            assertThat(c.report().gifts()).isNull();
            for (String no : List.of("1", "2")) {
                long amount = "1".equals(no) ? 800 : 400;
                c.sql.update("INSERT INTO fnb_order_line_portion(entity_no,store_no,portion_no,batch_no,food_line_no,"
                        + "check_no,qty,line_amount,currency,status) VALUES('E','S',?,'B1',?,'C1',1,?,'CNY','ACTIVE')",
                        "P" + no, "B1-L" + no, amount);
                c.sql.update("INSERT INTO fnb_line_gift(entity_no,store_no,gift_no,portion_no,active_portion_no,batch_no,"
                        + "food_line_no,check_no,business_date,gift_amount,currency,status) "
                        + "VALUES('E','S',?,?,?,'B1',?,'C1',?,?,'CNY','ACTIVE')", "G" + no, "P" + no, "P" + no,
                        "B1-L" + no, DAY, amount);
            }
            var report = c.report();
            assertThat(report.gifts()).isEqualTo(new BusinessCloseContracts.Gifts(2, 1200));
            assertThat(report.money().collectedMinor()).isZero();
            assertThat(report.issues()).isEmpty();
            assertThat(report.uncollected()).isEmpty();

            c.sql.update("UPDATE fnb_line_gift SET status='REVOKED',active_portion_no=NULL WHERE gift_no='G2'");
            assertThat(c.report().gifts()).isEqualTo(new BusinessCloseContracts.Gifts(1, 800));
            c.day();
            assertThat(c.sign(c.preview()).report().gifts().amountMinor()).isEqualTo(800);
        });
    }

    /** 收银卖的钱不进餐饮日结，另列一行；没卖过是三个 0，读不到是空，两样分得开 */
    @Test
    void counterSalesAreListedApart() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            assertThat(c.report().posSales()).contains(new PosSales(0, 0, 0));
            c.pos = new StoreMoneyPort.Money(2, 6000, 500);
            var sold = new PosSales(2, 6000, 500);
            assertThat(c.report().posSales()).contains(sold);
            assertThat(c.report().money().collectedMinor()).isEqualTo(1200);
            var preview = c.preview();
            assertThat(preview.report().posSales()).contains(sold);
            assertThat(c.service.get("E", "S", "A", preview.closeNo()).report().posSales()).contains(sold);

            c.pos = null;
            assertThat(c.report().posSales()).isEmpty();
            assertThat(c.json.readTree(c.json.writeValueAsString(c.report())).path("posSales").isNull()).isTrue();
            assertThat(c.preview().report().posSales()).isEmpty();
        });
    }

    /** 按餐饮营业日问：起止是切日那一刻，餐饮自己的单不要；还没开的那天也一样 */
    @Test
    void counterSalesFollowTheBusinessDay() {
        run(c -> {
            c.report();
            c.day();
            c.report();
            var bounds = BusinessCloseServiceImpl.boundaries(DAY, "Asia/Shanghai", 240);
            var expected = new StoreMoneyPort.Query("E", "S", "CNY", bounds.getFirst().toInstant(ZoneOffset.UTC),
                    bounds.getLast().toInstant(ZoneOffset.UTC), Set.of("FOOD"));
            assertThat(c.posAsked).containsExactly(expected, expected);
        });
    }

    /** 预览后又卖了一笔，不用重新预览；关了以后再卖再退，看这天的数都不变 */
    @Test
    void counterSalesNeverHoldTheCloseAndFreezeWithIt() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.pos = new StoreMoneyPort.Money(1, 3000, 0);
            var preview = c.preview();
            assertThat(c.sql.queryForObject("SELECT source_watermark FROM fnb_close_run", String.class))
                    .doesNotContain("posSales");
            c.pos = new StoreMoneyPort.Money(2, 6000, 500);
            var kept = new PosSales(2, 6000, 500);
            assertThat(c.sign(preview).report().posSales()).contains(kept);

            c.pos = new StoreMoneyPort.Money(9, 99_000, 0);
            assertThat(c.report().posSales()).contains(kept);
            assertThat(c.preview().report().posSales()).contains(kept);
            assertThat(c.service.get("E", "S", "A", preview.closeNo()).report().posSales()).contains(kept);
        });
    }

    /** 关帐那刻读不到照样能关，之后看这天是空的，不事后补 */
    @Test
    void aDayClosedWithoutCounterSalesStaysUnknown() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            var preview = c.preview();
            c.pos = null;
            assertThat(c.sign(preview).status()).isEqualTo("SIGNED");
            c.pos = new StoreMoneyPort.Money(2, 6000, 0);
            assertThat(c.report().posSales()).isEmpty();
            assertThat(c.sql.queryForObject("SELECT COUNT(*) FROM fnb_close_balance WHERE metric_code LIKE 'POS%'",
                    Integer.class)).isZero();
        });
    }

    /** 同一份、没有另建；数量按数值比：刚预览的是 2.000000，MySQL 的 JSON 列存过再读是 2.0 */
    private static void sameClose(CloseVO actual, CloseVO expected) {
        assertThat(actual).usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class).isEqualTo(expected);
    }

    private static void refused(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private void run(Consumer<Context> test) {
        runner().run(context -> test.accept(new Context(prepare(context), context.getBean(SqlSessionTemplate.class),
                context.getBean(PlatformTransactionManager.class))));
    }

    private static final class Context {
        final org.springframework.jdbc.core.JdbcTemplate sql;
        final ObjectMapper json = new ObjectMapper();
        final Map<String, View> views = new HashMap<>();
        final Map<String, IndustryOrderPort.Result> core = new HashMap<>();
        final BusinessCloseServiceImpl service;
        /** 本店在职、能看订单的人 */
        final Set<String> owners = new HashSet<>(Set.of("OWNER"));
        boolean retailDown;
        /** 收银卖的；null 是查不了 */
        StoreMoneyPort.Money pos = new StoreMoneyPort.Money(0, 0, 0);
        final List<StoreMoneyPort.Query> posAsked = new ArrayList<>();
        private int keys;

        Context(Fixture f, SqlSessionTemplate session, PlatformTransactionManager manager) {
            sql = f.sql();
            for (var type : List.of(BusinessDayMapper.class, CloseRunMapper.class, CloseBalanceMapper.class,
                    CloseExceptionMapper.class, CloseAdjustmentMapper.class, StorePolicyMapper.class,
                    OrderBatchMapper.class, OrderLineMapper.class, OrderComponentMapper.class, CoreOrderBindingMapper.class,
                    CheckMapper.class, OperationReceiptMapper.class, TableOccupancyMapper.class, TableMapper.class,
                    OrderExceptionMapper.class, KitchenTicketMapper.class, KitchenTaskMapper.class,
                    KitchenEventMapper.class, ReturnMapper.class, ReturnItemMapper.class, SettlementMapper.class,
                    SettlementItemMapper.class, FoodReturnAmendmentMapper.class, OrderLinePortionMapper.class, LineGiftMapper.class))
                if (!session.getConfiguration().hasMapper(type)) session.getConfiguration().addMapper(type);
            tables();
            sql.update("INSERT INTO ind_store_policy(entity_no,store_no,policy_no,industry_code,timezone,cutover_minute,"
                    + "status) VALUES('E','S','P','FNB','Asia/Shanghai',240,'ACTIVE')");

            var storeOrders = mock(IndustryStoreOrderPort.class);
            when(storeOrders.list(any())).thenAnswer(call -> {
                outside();
                if (retailDown) throw new IllegalStateException("零售不通");
                List<IndustryStoreOrderPort.Ref> refs = call.getArgument(0);
                return refs.stream().map(r -> views.get(r.storeOrderNo())).filter(java.util.Objects::nonNull).toList();
            });
            var roots = mock(IndustryOrderPort.class);
            when(roots.getForStore(any(), anyString(), anyString())).thenAnswer(call -> {
                outside();
                return core.get(call.<String>getArgument(2).substring("ROOT-".length()));
            });
            StoreMoneyPort storeMoney = query -> {
                outside();
                posAsked.add(query);
                if (pos == null) throw new IllegalStateException("零售不通");
                return pos;
            };
            var stores = mock(StoreCardQueryPort.class);
            when(stores.cards(any())).thenReturn(Map.of("S", new StoreCard("S", "Store", "E", null, "ACTIVE", true, null,
                    null, null, null, 0, 0), "S2", new StoreCard("S2", "Store 2", "E", null, "ACTIVE", true, null, null,
                    null, null, 0, 0)));
            var idem = mock(RequestIdempotencyPort.class);
            when(idem.findCompleted(anyString(), anyString(), anyString(), anyString(), any())).thenReturn(Optional.empty());
            doAnswer(call -> ((Supplier<?>) call.getArgument(5)).get()).when(idem)
                    .execute(anyString(), anyString(), anyString(), anyString(), any(), any());

            var batches = session.getMapper(OrderBatchMapper.class);
            var lines = session.getMapper(OrderLineMapper.class);
            var components = session.getMapper(OrderComponentMapper.class);
            var bindings = session.getMapper(CoreOrderBindingMapper.class);
            var checks = session.getMapper(CheckMapper.class);
            var receipts = session.getMapper(OperationReceiptMapper.class);
            var returns = session.getMapper(ReturnMapper.class);
            var returnItems = session.getMapper(ReturnItemMapper.class);
            var settlements = session.getMapper(SettlementMapper.class);
            var items = session.getMapper(SettlementItemMapper.class);
            var operations = new FoodBusinessOperationsMapper(f.source());
            var facts = new BusinessDayFacts(session.getMapper(BusinessDayMapper.class),
                    session.getMapper(CloseRunMapper.class), session.getMapper(CloseExceptionMapper.class), batches, lines,
                    bindings, checks, receipts, session.getMapper(TableOccupancyMapper.class),
                    session.getMapper(TableMapper.class), session.getMapper(OrderExceptionMapper.class),
                    session.getMapper(KitchenTicketMapper.class), session.getMapper(KitchenTaskMapper.class),
                    session.getMapper(KitchenEventMapper.class), returns, settlements, items, operations,
                    new FoodIndustryOperationsMapper(f.source()),
                    new UnbilledBatchReceivable(lines, components, returns, returnItems, json),
                    new IndustryBatchCollectionPortImpl(batches, lines, checks, receipts, settlements, items,
                            new UnbilledBatchReceivable(lines, components, returns, returnItems, json), json),
                    new DiningPostpayCheckout(batches, lines, bindings, checks, settlements, items, () -> roots,
                            () -> storeOrders, json, Clock.systemUTC(), manager)
                            .withReturns(components, returns, returnItems)
                            .withPickups(new PickupReceipts(batches, receipts, json, Clock.systemUTC(), manager)),
                    () -> storeOrders, () -> roots, json)
                    .withRefunds(new ReturnRefundRecords(session.getMapper(FoodReturnAmendmentMapper.class), json))
                    .withGifts(session.getMapper(LineGiftMapper.class), new LinePortions(
                            session.getMapper(OrderLinePortionMapper.class), session.getMapper(LineGiftMapper.class),
                            returns, json));
            service = new BusinessCloseServiceImpl(session.getMapper(BusinessDayMapper.class),
                    session.getMapper(CloseRunMapper.class), session.getMapper(CloseBalanceMapper.class),
                    session.getMapper(CloseExceptionMapper.class), session.getMapper(CloseAdjustmentMapper.class),
                    session.getMapper(StorePolicyMapper.class), facts, operations,
                    () -> storeMoney, stores, idem, json, manager);
        }

        private static void outside() {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("问零售时不能占着事务").isFalse();
        }

        /** 日结五张表按行业库脚本建；其余只读的表按实体字段建，结构由行业库、交易库的数据库测试管。 */
        private void tables() {
            var close = List.of("fnb_business_day", "fnb_close_run", "fnb_close_balance", "fnb_close_exception",
                    "fnb_close_adjustment");
            IndustrySchema.create(sql.getDataSource(), close.toArray(String[]::new));
            for (var info : TableInfoHelper.getTableInfos()) {
                String table = info.getTableName().replace("`", "");
                if (close.contains(table) || !table.startsWith("fnb_") && !table.equals("ind_store_policy")) continue;
                var columns = new ArrayList<>(List.of("id BIGINT AUTO_INCREMENT PRIMARY KEY"));
                for (var field : info.getFieldList()) {
                    String name = field.getColumn().replace("`", "");
                    columns.add(name + " " + switch (name) {
                        case "tenant_no" -> "VARCHAR(32) DEFAULT 'MAIN'";
                        case "deleted" -> "INT DEFAULT 0";
                        case "version" -> "BIGINT DEFAULT 0";
                        default -> type(field.getPropertyType());
                    });
                }
                sql.execute("DROP TABLE IF EXISTS " + table);
                sql.execute("CREATE TABLE " + table + " (" + String.join(",", columns) + ")");
            }
            sql.execute("CREATE TABLE fnb_check_batch_membership (tenant_no VARCHAR(32) DEFAULT 'MAIN',"
                    + "entity_no VARCHAR(32),check_no VARCHAR(32),"
                    + "batch_no VARCHAR(32),deleted INT DEFAULT 0,detached_at DATETIME(3))");
            sql.execute("CREATE TABLE fnb_check_line_membership (entity_no VARCHAR(32),store_no VARCHAR(32),"
                    + "check_no VARCHAR(32),batch_no VARCHAR(32),food_line_no VARCHAR(32),active_line_no VARCHAR(32),"
                    + "tenant_no VARCHAR(32) DEFAULT 'MAIN',deleted INT DEFAULT 0,detached_at DATETIME(3))");
            sql.execute("CREATE TABLE fnb_operation_case (entity_no VARCHAR(32),store_no VARCHAR(32),case_no VARCHAR(32),"
                    + "source_kind VARCHAR(32),source_no VARCHAR(32),status VARCHAR(24),source_hash VARCHAR(64),"
                    + "resolution_hash VARCHAR(64),version BIGINT,created_at DATETIME(3))");
            sql.execute("CREATE TABLE fnb_service_form (entity_no VARCHAR(32),store_no VARCHAR(32),form_no VARCHAR(32),"
                    + "kind VARCHAR(24),status VARCHAR(24),menu_revision_no VARCHAR(32),guaranteed_persons INT,"
                    + "actual_persons INT,check_no VARCHAR(32),version BIGINT,starts_at DATETIME(3))");
            IndustrySchema.create(sql.getDataSource(), "ind_assignment");
        }

        private static String type(Class<?> java) {
            if (java == Long.class || java == long.class) return "BIGINT";
            if (java == Integer.class || java == int.class) return "INT";
            if (java == Boolean.class || java == boolean.class) return "TINYINT";
            if (java == BigDecimal.class) return "DECIMAL(18,6)";
            if (java == LocalDate.class) return "DATE";
            if (java == LocalDateTime.class) return "DATETIME(3)";
            return "TEXT";
        }

        void day() {
            service.open("E", "S", "MAKER", DAY, "OPEN");
        }

        ReportVO report() {
            return service.report("E", "S", "A", QUERY);
        }

        CloseVO preview() {
            return service.preview("E", "S", "MAKER", QUERY, owners, "KEY" + ++keys);
        }

        CloseVO sign(CloseVO preview) {
            return service.sign("E", "S", "SIGNER", new SignReq(preview.closeNo(), preview.snapshotHash(), null),
                    "KEY" + ++keys);
        }

        /** 确认了未收再签 */
        CloseVO accept(CloseVO preview) {
            return service.sign("E", "S", "SIGNER", new SignReq(preview.closeNo(), preview.snapshotHash(), true),
                    "KEY" + ++keys);
        }

        String dayStatus() {
            return sql.queryForObject("SELECT status FROM fnb_business_day WHERE business_date=?", String.class, DAY);
        }

        int count(String table) {
            return sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        }

        /** 只有这一件没处理：说得清是哪一单、为什么、去哪处理，预览照样能看，签不了 */
        void blocks(String kind, String ref, String reason, String handleAt, Long amount) {
            assertThat(report().issues()).extracting(Issue::kind, Issue::sourceRef, Issue::reason, Issue::handleAt,
                    Issue::amountMinor).containsExactly(tuple(kind, ref, reason, handleAt, amount));
            day();
            var preview = preview();
            assertThatThrownBy(() -> sign(preview)).isInstanceOfSatisfying(BizDetailedException.class, e -> {
                assertThat(e.errorCode()).isEqualTo(ErrorCode.FOOD_DAY_UNRESOLVED);
                assertThat(e.details().get("issues")).as("拒绝时带回清单").isEqualTo(preview.report().issues());
            });
            assertThat(dayStatus()).isEqualTo("OPEN");
        }

        void batch(String no, String check, String status, String payMode) {
            sql.update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,check_no,status,pay_mode,business_date,"
                    + "frozen_request,fulfillment) VALUES('E','S',?,?,?,?,?,?,'DINE_IN')", no, check, status, payMode, DAY,
                    frozen());
            for (int i = 1; i <= 2; i++)
                sql.update("INSERT INTO fnb_order_line(entity_no,batch_no,food_line_no,source_line_ref,sku_no,qty,unit) "
                        + "VALUES('E',?,?,?,?,1,'EA')", no, no + "-L" + i, "" + i, "SKU" + i);
        }

        /** 自己有收款单的一批 */
        void prepaid(String no, String status, long total, long paid, long refunded) {
            batch(no, null, "ACCEPTED", "PREPAY");
            bound(no, status, total, paid, refunded);
        }

        /** 给一批配上收款单 */
        void bound(String no, String status, long total, long paid, long refunded) {
            sql.update("INSERT INTO fnb_core_order_binding(entity_no,binding_no,batch_no,payment_root_no,store_order_no,"
                    + "status) VALUES('E',?,?,?,?,'BOUND')", "K-" + no, no, "ROOT-" + no, "SO-" + no);
            views.put("SO-" + no, new View("SO-" + no, no, status, "CNY", total, paid, refunded));
            core.put(no, result(no, View.AWAITING_PAYMENT.equals(status) ? "WAIT_PAY" : status, total));
        }

        IndustryOrderPort.Result result(String no, String status, long total) {
            return new IndustryOrderPort.Result("ROOT-" + no, "SO-" + no, "Q", status, "CNY", total, 1, 3, List.of(),
                    "PREPAY", "COMPLETED", false, null, null, null);
        }

        void currency(String no, String currency) {
            var v = views.get("SO-" + no);
            views.put(v.storeOrderNo(), new View(v.storeOrderNo(), no, v.status(), currency, v.totalMinor(), v.paidMinor()));
            core.put(no, new IndustryOrderPort.Result("ROOT-" + no, "SO-" + no, "Q", "PAID", currency, v.totalMinor(), 1, 3,
                    List.of(), "PREPAY", "COMPLETED", false, null, null, null));
        }

        /** 店员后付外带：零售有一张待付款的单 */
        void pickup(String no) {
            batch(no, null, "ACCEPTED", "POSTPAY");
            sql.update("UPDATE fnb_order_batch SET fulfillment='PICKUP' WHERE batch_no=?", no);
            bound(no, View.AWAITING_PAYMENT, 1200, 0, 0);
        }

        void paidPickup(String batch) {
            pickupBill(batch, "SETTLED", "OS-" + batch, 1200);
            views.put("OS-" + batch, new View("OS-" + batch, "SET-" + batch, "PAID", "CNY", 1200, 1200, 0));
        }

        void paidPickup(String batch, Instant at) {
            paidPickup(batch);
            sql.update("INSERT INTO fnb_operation_receipt(entity_no,store_no,operation_no,object_type,object_no,action,"
                    + "created_at) VALUES('E','S',?,'ORDER_BATCH',?,'COLLECTED',?)", "OP-" + batch, batch, utc(at));
        }

        /** 收清后关掉的桌 */
        void closed(String check, Instant at) {
            sql.update("UPDATE fnb_check SET status='CLOSED',closed_at=? WHERE check_no=?", utc(at), check);
        }

        private static LocalDateTime utc(Instant at) {
            return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        }

        ReportVO on(int later) {
            return service.report("E", "S", "A", new PreviewReq(DAY.plusDays(later), "CNY"));
        }

        List<String> late(int later) {
            return on(later).lateCollected().stream().map(Issue::sourceRef).toList();
        }

        CloseVO preview(int later) {
            return service.preview("E", "S", "MAKER", new PreviewReq(DAY.plusDays(later), "CNY"), owners,
                    "KEY" + ++keys);
        }

        /** 送单没落定的一张：先付单、后付外带，或人走了帐单还开着的一桌 */
        void pendingOrder(String way) {
            boolean table = "TABLE".equals(way);
            batch("B1", table ? "C1" : null, "UNKNOWN", "PREPAY".equals(way) ? "PREPAY" : "POSTPAY");
            if (table) check("C1", DAY, "OPEN", "RELEASED");
            else sql.update("UPDATE fnb_order_batch SET fulfillment='PICKUP' WHERE batch_no='B1'");
        }

        /** 第 {@code from} 天没落定的几件，两个人同意留到第 {@code to} 天，然后签掉 */
        CloseVO carryOver(int from, int to) {
            var next = service.open("E", "S", "MAKER", DAY.plusDays(to), "OPEN" + ++keys);
            var preview = preview(from);
            for (var row : service.exceptions("E", "S", "A", preview.closeNo())) {
                var proposed = service.proposeCarry("E", "S", "MAKER", preview.closeNo(), row.exceptionNo(),
                        new ProposeCarryReq(row.version(), "OWNER", next.dayNo(), "明天接着查"), "KEY" + ++keys);
                service.approveCarry("E", "S", "CHECKER", preview.closeNo(), row.exceptionNo(),
                        new ApproveCarryReq(proposed.version()), "KEY" + ++keys);
            }
            return accept(preview);
        }

        /** {@link #pendingOrder} 那张查清成单、付清 1200；{@code at} 为空就是没有收款时刻 */
        void settledLater(String way, Instant at) {
            sql.update("UPDATE fnb_order_batch SET status='ACCEPTED' WHERE batch_no='B1'");
            switch (way) {
                case "PREPAY" -> {
                    bound("B1", "PAID", 1200, 1200, 0);
                    if (at != null) sql.update("UPDATE fnb_order_batch SET accepted_at=? WHERE batch_no='B1'", utc(at));
                }
                case "PICKUP" -> {
                    bound("B1", View.AWAITING_PAYMENT, 1200, 0, 0);
                    if (at == null) paidPickup("B1");
                    else paidPickup("B1", at);
                }
                default -> {
                    closed("C1", at);
                    bill("SET1", "C1", "PAID", 1200, 1200, 0, Map.of("B1", 1200L));
                }
            }
        }

        /** 按批次结帐的那张单，和批次原来的零售订单不是同一张 */
        void pickupBill(String batch, String status, String storeOrder, long due) {
            sql.update("DELETE FROM fnb_settlement WHERE quote_ref=?", "BATCH:" + batch);
            sql.update("INSERT INTO fnb_settlement(entity_no,store_no,settlement_no,quote_ref,status,currency,due_amount,"
                    + "core_cashier_ref) VALUES('E','S',?,?,?,'CNY',?,?)", "SET-" + batch, "BATCH:" + batch, status, due,
                    storeOrder);
        }

        /** 后付的一批，不建零售订单 */
        void postpaid(String no, String check) {
            batch(no, check, "ACCEPTED", "POSTPAY");
        }

        void check(String no, LocalDate date, String status, String service) {
            sql.update("INSERT INTO fnb_check(entity_no,store_no,check_no,business_date,status,service_state,pay_mode) "
                    + "VALUES('E','S',?,?,?,?,'POSTPAY')", no, date, status, service);
            sql.update("INSERT INTO fnb_table(entity_no,store_no,table_no,code) VALUES('E','S',?,?)", "T-" + no, "桌" + no);
            sql.update("INSERT INTO fnb_table_occupancy(entity_no,table_no,check_no) VALUES('E',?,?)", "T-" + no, no);
        }

        void bill(String no, String check, String status, long total, long paid, long refunded, Map<String, Long> dues) {
            sql.update("INSERT INTO fnb_settlement(entity_no,store_no,settlement_no,quote_ref,status,currency,due_amount,"
                    + "core_cashier_ref,request_snapshot) VALUES('E','S',?,?,'SETTLED','CNY',?,?,?)", no, "CHECK:" + check,
                    total, "SO-" + no, json.writeValueAsString(Map.of("seenBatchNos", dues.keySet())));
            dues.forEach((batch, due) -> sql.update("INSERT INTO fnb_settlement_item(entity_no,scope_no,settlement_no,"
                    + "check_no,payment_root_no,store_order_no,due_amount,scope_key) VALUES('E',?,?,?,?,?,?,?)",
                    no + batch, no, check, "SO-" + no, "SO-" + no, due, "CHECK:" + check + ":" + batch));
            views.put("SO-" + no, new View("SO-" + no, no, status, "CNY", total, paid, refunded));
        }

        void returned(String no, String batch, String status, String cash) {
            sql.update("INSERT INTO fnb_return(entity_no,store_no,return_no,batch_no,status,financial_status) "
                    + "VALUES('E','S',?,?,?,?)", no, batch, status, cash);
        }

        /** 门店当地那天几点 */
        Instant at(LocalDate date, int hour) {
            return date.atTime(hour, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant();
        }

        void prepaid(String no, long refunded) {
            views.computeIfPresent("SO-" + no, (key, v) -> new View(key, no, v.status(), v.currency(), v.totalMinor(),
                    v.paidMinor(), refunded));
        }

        /** 付款退菜退成了一笔 */
        void refunded(String returnNo, String storeOrder, long amount, Instant at) {
            var view = new IndustryOrderRefundPort.View("RF-" + returnNo, storeOrder, "SUCCEEDED", amount, 0, "CNY",
                    List.of(), null, null);
            sql.update("INSERT INTO fnb_return_amendment(entity_no,store_no,approval_no,return_no,status,receipt_snapshot,"
                    + "updated_at) VALUES('E','S',?,?,'CONFIRMED',?,?)", "A-" + returnNo, returnNo,
                    json.writeValueAsString(new ReturnRefundRecords.Progress(List.of(
                            new ReturnRefundRecords.Attempt("K" + returnNo, null, view, at)), true, null)),
                    LocalDateTime.ofInstant(at, ZoneId.systemDefault()));
        }

        /** 订单中心直接退了一笔 */
        void directRefund(String no, String batch, long amount, Instant at) {
            sql.update("INSERT INTO fnb_order_exception(entity_no,store_no,exception_no,kind,batch_no,status,detail_json,"
                    + "created_at) VALUES('E','S',?,'REFUNDED_ELSEWHERE',?,'HANDLED',?,?)", no, batch,
                    json.writeValueAsString(OrderExceptionRecords.Detail.refund("SO-" + batch, amount, amount, "CNY", null)),
                    LocalDateTime.ofInstant(at, ZoneOffset.UTC));
        }

        void exception(String no, String kind, String status) {
            sql.update("INSERT INTO fnb_order_exception(entity_no,store_no,exception_no,kind,batch_no,status) "
                    + "VALUES('E','S',?,?,'B1',?)", no, kind, status);
        }

        /** 两道菜 800、400 */
        private String frozen() {
            return json.writeValueAsString(Map.of("quote", new PricingCheckoutPort.QuoteVO("Q", "ISSUED", null, 1, "h",
                    "CNY", List.of(
                            new PricingCheckoutPort.LineVO("1", "c1", null, "MAIN", "G1", "SKU1", null, null, 800, 800, 0,
                                    800, null),
                            new PricingCheckoutPort.LineVO("2", "c2", null, "MAIN", "G2", "SKU2", null, null, 400, 400, 0,
                                    400, null)),
                    new PricingCheckoutPort.TotalsVO(1200, 0, 1200, 0, 1200, 1200), "d".repeat(64))));
        }
    }
}
