package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Issue;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Money;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.SignReq;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.*;
import ai.neargo.shop.food.port.IndustryBatchCollectionPortImpl;
import ai.neargo.shop.food.service.impl.BusinessCloseServiceImpl;
import ai.neargo.shop.food.service.support.BusinessDayFacts;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.UnbilledBatchReceivable;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;
import java.util.function.Consumer;
import java.util.function.Supplier;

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
            assertThat(preview.report().money()).isEqualTo(new Money(3600, 1600, 2000, 0, 0));

            var signed = c.sign(preview);
            assertThat(signed.status()).isEqualTo("SIGNED");
            assertThat(c.dayStatus()).isEqualTo("CLOSED");
            assertThat(c.sign(preview)).isEqualTo(signed);
            assertThat(c.preview()).isEqualTo(signed);
            assertThat(c.count("fnb_close_run")).isEqualTo(1);
        });
    }

    /** 预览过两次，签了后一份；再拿前一份来签，回的是已签的那份 */
    @Test
    void anOlderPreviewCannotReplaceTheSignedOne() {
        run(c -> {
            c.day();
            var first = c.preview();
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
            c.day();
            c.sign(c.preview());
            assertThat(c.dayStatus()).isEqualTo("CLOSING");
            var usd = c.service.preview("E", "S", "MAKER", new PreviewReq(DAY, "USD"), "KEY");
            assertThat(usd.report().money().collectedMinor()).isEqualTo(900);
            c.sign(usd);
            assertThat(c.dayStatus()).isEqualTo("CLOSED");
        });
    }

    @Test
    void factsChangedAfterThePreviewNeedANewPreview() {
        run(c -> {
            c.prepaid("B1", "PAID", 1200, 1200, 0);
            c.day();
            var preview = c.preview();
            c.prepaid("B2", "PAID", 500, 500, 0);
            refused(ErrorCode.CONFLICT, () -> c.sign(preview));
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
            refused(ErrorCode.CONFLICT, () -> c.sign(preview));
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

    /** 放了台没收钱的帐单、没收钱的后付外带：单独列为未收，不混在没处理的里面；怎么关等规则定下来，先不让签 */
    @Test
    void releasedTableAndUnpaidPickupAreListedAsUncollected() {
        run(c -> {
            c.postpaid("B1", "C1");
            c.check("C1", DAY, "OPEN", "RELEASED");
            c.postpaid("B2", null);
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
            c.day();
            var preview = c.preview();
            refused(ErrorCode.CONFLICT, () -> c.sign(preview));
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
            assertThat(c.report().money()).isEqualTo(new Money(1160, 100, 1060, 0, 0));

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
            assertThat(c.report().money()).isEqualTo(new Money(1200, 300, 900, 0, 0));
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
            assertThat(c.report().money()).isEqualTo(new Money(0, 0, 0, 0, 1200));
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
            refused(ErrorCode.CONFLICT, () -> c.sign(preview));
            var row = c.service.exceptions("E", "S", "A", preview.closeNo()).getFirst();
            var proposal = new ProposeCarryReq(row.version(), "OWNER", next.dayNo(), "明天接着查");
            var proposed = c.service.proposeCarry("E", "S", "MAKER", preview.closeNo(), row.exceptionNo(), proposal, "P");
            assertThat(proposed.status()).isEqualTo("ASSIGNED");
            var approve = new ApproveCarryReq(proposed.version());
            refused(ErrorCode.CONFLICT, () -> c.service.approveCarry("E", "S", "MAKER", preview.closeNo(),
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
                    new AdjustmentReq(signed.closeNo(), signed.dayNo(), "ROOT-B1", "原因", "批"), "K1"));
            var request = new AdjustmentReq(signed.closeNo(), next.dayNo(), "ROOT-B1", "原因", "批");
            var first = c.service.adjust("E", "S", "A", request, "K2");
            assertThat(c.service.adjust("E", "S", "A", request, "K3").operationNo()).isEqualTo(first.operationNo());
            assertThat(c.count("fnb_close_adjustment")).isEqualTo(1);
            assertThat(c.service.get("E", "S", "A", signed.closeNo())).isEqualTo(signed);
            assertThat(c.service.report("E", "S", "A", new PreviewReq(DAY.plusDays(1), "CNY")).issues()).isEmpty();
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
        private int keys;

        Context(Fixture f, SqlSessionTemplate session, PlatformTransactionManager manager) {
            sql = f.sql();
            for (var type : List.of(BusinessDayMapper.class, CloseRunMapper.class, CloseBalanceMapper.class,
                    CloseExceptionMapper.class, CloseAdjustmentMapper.class, StorePolicyMapper.class,
                    OrderBatchMapper.class, OrderLineMapper.class, OrderComponentMapper.class, CoreOrderBindingMapper.class,
                    CheckMapper.class, OperationReceiptMapper.class, TableOccupancyMapper.class, TableMapper.class,
                    OrderExceptionMapper.class, KitchenTicketMapper.class, KitchenTaskMapper.class,
                    KitchenEventMapper.class, ReturnMapper.class, ReturnItemMapper.class, SettlementMapper.class,
                    SettlementItemMapper.class))
                if (!session.getConfiguration().hasMapper(type)) session.getConfiguration().addMapper(type);
            tables();
            sql.update("INSERT INTO ind_store_policy(entity_no,store_no,policy_no,industry_code,timezone,cutover_minute,"
                    + "status) VALUES('E','S','P','FNB','Asia/Shanghai',240,'ACTIVE')");

            var storeOrders = mock(IndustryStoreOrderPort.class);
            when(storeOrders.list(any())).thenAnswer(call -> {
                outside();
                List<IndustryStoreOrderPort.Ref> refs = call.getArgument(0);
                return refs.stream().map(r -> views.get(r.storeOrderNo())).filter(java.util.Objects::nonNull).toList();
            });
            var roots = mock(IndustryOrderPort.class);
            when(roots.getForStore(any(), anyString(), anyString())).thenAnswer(call -> {
                outside();
                return core.get(call.<String>getArgument(2).substring("ROOT-".length()));
            });
            var stores = mock(StoreCardQueryPort.class);
            when(stores.cards(any())).thenReturn(Map.of("S", new StoreCard("S", "Store", "E", null, "ACTIVE", true, null,
                    null, null, null, 0, 0)));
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
                    new IndustryBatchCollectionPortImpl(batches, lines, checks, receipts, settlements, items, json),
                    new DiningPostpayCheckout(batches, lines, bindings, checks, settlements, items, () -> roots,
                            () -> storeOrders, json, Clock.systemUTC(), manager)
                            .withReturns(components, returns, returnItems),
                    () -> storeOrders, () -> roots, json);
            service = new BusinessCloseServiceImpl(session.getMapper(BusinessDayMapper.class),
                    session.getMapper(CloseRunMapper.class), session.getMapper(CloseBalanceMapper.class),
                    session.getMapper(CloseExceptionMapper.class), session.getMapper(CloseAdjustmentMapper.class),
                    session.getMapper(StorePolicyMapper.class), facts, operations, stores, idem, json, manager);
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
            sql.execute("CREATE TABLE fnb_check_batch_membership (entity_no VARCHAR(32),check_no VARCHAR(32),"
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
            return service.preview("E", "S", "MAKER", QUERY, "KEY" + ++keys);
        }

        CloseVO sign(CloseVO preview) {
            return service.sign("E", "S", "SIGNER", new SignReq(preview.closeNo(), preview.snapshotHash()), "KEY" + ++keys);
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
            refused(ErrorCode.CONFLICT, () -> sign(preview));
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
