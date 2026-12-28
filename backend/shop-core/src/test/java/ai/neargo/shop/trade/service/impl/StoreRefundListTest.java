package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Purpose;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Source;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import ai.neargo.shop.trade.payment.StoreRefundCodes.Origin;
import ai.neargo.shop.trade.payment.StoreRefundCodes.State;
import ai.neargo.shop.trade.service.StoreRefundListService.Leg;
import ai.neargo.shop.trade.service.StoreRefundListService.PaySource;
import ai.neargo.shop.trade.service.StoreRefundListService.Query;
import ai.neargo.shop.trade.service.StoreRefundListService.Row;
import ai.neargo.shop.trade.support.StoreCalendars;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 门店退款单列表（TDD-Pocket只读数据补充 §7.2）：直接跑列表的 SQL，退款来源三处各放几笔 */
class StoreRefundListTest {

    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    /** 台北 12-24 正午 */
    private static final Instant NOON = Instant.parse("2026-12-24T04:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    private final QuotedSaleTables db = new QuotedSaleTables();
    private StoreRefundListServiceImpl list;

    @BeforeEach
    void wire() {
        var calendars = mock(StoreCalendars.class);
        when(calendars.of("E1")).thenReturn(new BusinessCalendar(TAIPEI, Clock.fixed(NOON, ZoneOffset.UTC)));
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.staffDisplayNames(eq("E1"), any())).thenReturn(Map.of("SF-1", "阿明"));
        list = new StoreRefundListServiceImpl(db.refunds, calendars, merchants);
        order("SO1", "S1");
        order("SO9", "S2");
    }

    @Test
    void oneRefundIsOneRowWithEachReceiptInside() {
        receipt("R1", "SO1", Source.OFFLINE, "CASH", null, 500);
        receipt("R2", "SO1", Source.STORE_COLLECT, null, "PO-2", 800);
        planned("SRX-1", "SO1", "COLLECT", "R2", "PO-2", 800, "FAILED", "RF-2", "REFUND:1163", 0);
        planned("SRX-1", "SO1", "CASH", "R1", null, 200, "SUCCEEDED", "K-1", null, 0);

        var row = only();
        assertThat(row).returns("SRX-1", Row::refundNo).returns(Origin.ORDER, Row::origin).returns("SO1", Row::storeOrderNo)
                .returns(1000L, Row::amountMinor).returns("TWD", Row::currency).returns(State.FAILED, Row::state)
                .returns("SF-1", Row::operatorNo).returns("阿明", Row::operatorName)
                .returns(NOON.toEpochMilli(), Row::requestedAt).returns(NOON.toEpochMilli() + 5000, Row::finishedAt);
        assertThat(row.legs()).extracting(Leg::kind, Leg::paymentMethod, Leg::payOrderNo, Leg::amountMinor, Leg::state)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("COLLECT", "LINEPAY", "PO-2", 800L, State.FAILED),
                        org.assertj.core.groups.Tuple.tuple("CASH", "CASH", null, 200L, State.SUCCEEDED));
        assertThat(row.legs().getFirst().failMessage()).isNotBlank();
        assertThat(row.legs().getLast().failMessage()).isNull();
    }

    /** 店里自己刷卡机收的，方式用对外的词，与收款终端分得开 */
    @Test
    void theShopsOwnCardReaderIsNamedAsSuch() {
        receipt("R1", "SO1", Source.OFFLINE, "CARD", null, 500);
        planned("SRX-1", "SO1", "EXTERNAL", "R1", null, 500, "SUCCEEDED", "K-1", null, 0);
        assertThat(only().legs()).singleElement().returns("EXTERNAL_POS", Leg::paymentMethod);
    }

    /** 同一笔钱在退款单、终端退款、流水里各有一行，只列一次 */
    @Test
    void theSameMoneyIsListedOnce() {
        receipt("R1", "SO1", Source.STORE_COLLECT, "CARD", "PO-1", 500);
        planned("SRX-1", "SO1", "CARD", "R1", "PO-1", 300, "SUCCEEDED", "TRA-1", null, 0);
        terminal("TRA-1", "RF-1", "PO-1", 300, "SUCCEEDED", null, "AUTO", 0);
        paidBack("RF-1", "SO1", "R1", Source.STORE_COLLECT, "CARD", 300, RefundKind.REFUND, 0);
        terminal("TRA-2", "RF-2", "PO-1", 200, "SUCCEEDED", null, "AUTO", 1);
        paidBack("RF-2", "SO1", "R1", Source.STORE_COLLECT, "CARD", 200, RefundKind.REFUND, 1);

        assertThat(all()).extracting(Row::refundNo, Row::origin, Row::amountMinor).containsExactly(
                org.assertj.core.groups.Tuple.tuple("TRA-2", Origin.TERMINAL, 200L),
                org.assertj.core.groups.Tuple.tuple("SRX-1", Origin.ORDER, 300L));
    }

    /** 只有流水的：没挂订单的现金整笔退、在支付那边退的。异常收款退回不算退款，记错作废的没退过钱 */
    @Test
    void refundsKnownOnlyFromTheLedgerAreListed() {
        receipt("R1", null, Source.OFFLINE, "CASH", null, 500);
        db.sql.update("UPDATE ord_payment SET status=? WHERE record_no='R1'", Status.REVERSED);
        ledger("R1-B", null, null, "R1", Source.OFFLINE, "CASH", -500, Purpose.PAY, null, 0);
        receipt("R2", "SO1", Source.STORE_COLLECT, null, "PO-2", 800);
        paidBack("RF-2", "SO1", "R2", Source.STORE_COLLECT, null, 800, RefundKind.REFUND, 1);
        paidBack("RF-3", "SO1", "R2", Source.STORE_COLLECT, null, 70, RefundKind.RETURN, 2);

        var rows = all();
        assertThat(rows).extracting(Row::refundNo).containsExactly("RF-2", "R1-B");
        assertThat(rows).allSatisfy(r -> assertThat(r).returns(Origin.RECORD, Row::origin).returns(State.SUCCEEDED, Row::state));
        assertThat(rows.getFirst().legs()).singleElement().returns("PO-2", Leg::payOrderNo);
        assertThat(rows.getLast()).returns(null, Row::storeOrderNo).returns(NOON.toEpochMilli(), Row::finishedAt);
    }

    @ParameterizedTest
    @CsvSource({"PREPARING,,PROCESSING", "UNKNOWN,PREPARE_UNKNOWN,TO_CONFIRM", "PREPARED,,TERMINAL_REQUIRED",
            "PROCESSING,,PROCESSING", "PROCESSING,MANUAL_CONFIRM,TO_CONFIRM", "FAILED,X,FAILED", "EXPIRED,,FAILED",
            "SUCCEEDED,,SUCCEEDED"})
    void terminalStatesAreTranslatedTheSameWithOrWithoutAPlan(String status, String failCode, String shown) {
        receipt("R1", "SO1", Source.STORE_COLLECT, "CARD", "PO-1", 500);
        terminal("TRA-1", null, "PO-1", 300, status, failCode, "AUTO", 0);
        assertThat(only().state()).isEqualTo(shown);
        String plan = Set.of("SUCCEEDED", "FAILED").contains(shown) ? shown : "PROCESSING";
        planned("SRX-1", "SO1", "CARD", "R1", "PO-1", 300, plan, "TRA-1", failCode, 0);
        assertThat(only()).returns("SRX-1", Row::refundNo).returns(shown, Row::state);
    }

    /** 退回异常收款、不用再付钱的按行退、别家店的，都不列 */
    @Test
    void whatIsNotARefundOfThisStoreIsLeftOut() {
        terminal("TRA-1", null, "PO-1", 300, "SUCCEEDED", null, "RETURN", 0);
        planned("SRX-1", "SO1", "CASH", "R1", null, 0, "SKIPPED", null, null, 0);
        planned("SRX-2", "SO9", "CASH", "R1", null, 300, "SUCCEEDED", "K-2", null, 0);
        planned("RF-old", "SO1", "CASH", "R1", null, 300, "SUCCEEDED", "K-3", null, 0);
        assertThat(all()).isEmpty();
    }

    @Test
    void statesFilterTheWholeRefund() {
        planned("SRX-1", "SO1", "CASH", "R1", null, 100, "SUCCEEDED", "K-1", null, 0);
        planned("SRX-2", "SO1", "CASH", "R1", null, 100, "SUCCEEDED", "K-2", null, 1);
        planned("SRX-2", "SO1", "COLLECT", "R2", "PO-2", 100, "FAILED", "RF-2", null, 1);
        planned("SRX-3", "SO1", "COLLECT", "R3", "PO-3", 100, "PROCESSING", "RF-3", null, 2);

        assertThat(rows(List.of(State.SUCCEEDED))).extracting(Row::refundNo).containsExactly("SRX-1");
        assertThat(rows(List.of(State.FAILED, State.PROCESSING))).extracting(Row::refundNo).containsExactly("SRX-3", "SRX-2");
        assertThat(rows(List.of(State.PROCESSING))).singleElement().returns(null, Row::finishedAt);
        assertThatThrownBy(() -> rows(List.of("DONE"))).isInstanceOf(BizException.class);
    }

    /**
     * 售后每次再退，退的都是还没退成的那部分（D36）：后一次发起了，前一次失败的那笔就由它接手，不再单独列。
     * 前一次已经退成的那笔照列；最后一次仍失败、不是替售后退的、别的售后的，都不受影响。
     */
    @Test
    void aFailureTakenOverByALaterAttemptOfTheSameAfterSaleIsNotListedAgain() {
        forAfterSale("SRX-1", "AS1", "COLLECT", 300, "SUCCEEDED", 0);
        forAfterSale("SRX-1", "AS1", "COLLECT", 700, "FAILED", 0);
        assertThat(rows(List.of(State.FAILED))).as("还没人接手").extracting(Row::refundNo).containsExactly("SRX-1");

        forAfterSale("SRX-2", "AS1", "CASH", 700, "FAILED", 1);
        assertThat(rows(List.of(State.FAILED))).as("又失败了，只列最后一次").extracting(Row::refundNo)
                .containsExactly("SRX-2");

        forAfterSale("SRX-3", "AS1", "CASH", 700, "SUCCEEDED", 2);
        planned("SRX-4", "SO1", "COLLECT", "R1", "PO-1", 50, "FAILED", "RF-4", null, 3);
        forAfterSale("SRX-5", "AS2", "COLLECT", 80, "FAILED", 4);
        assertThat(rows(List.of(State.FAILED))).extracting(Row::refundNo).containsExactly("SRX-5", "SRX-4");
        assertThat(rows(List.of(State.SUCCEEDED))).extracting(Row::refundNo, Row::amountMinor).containsExactly(
                org.assertj.core.groups.Tuple.tuple("SRX-3", 700L), org.assertj.core.groups.Tuple.tuple("SRX-1", 300L));
        assertThat(all()).hasSize(4);
    }

    /** 店员在柜台换一笔重退：同一笔收款、同样金额，后来那笔退成了，前一条失败才收起；还在退、又失败的，两条都列 */
    @Test
    void aCounterFailureIsPutAwayOnlyOnceTheRetrySucceeds() {
        counter("SRX-1", "R1", 300, "FAILED", 0);
        counter("SRX-2", "R1", 300, "PROCESSING", 1);
        assertThat(all()).as("还在退").extracting(Row::refundNo).containsExactly("SRX-2", "SRX-1");

        settle("SRX-2", "FAILED");
        assertThat(all()).as("又失败").extracting(Row::refundNo).containsExactly("SRX-2", "SRX-1");

        settle("SRX-2", "SUCCEEDED");
        assertThat(all()).as("退成了").extracting(Row::refundNo).containsExactly("SRX-2");
        assertThat(rows(List.of(State.FAILED))).isEmpty();
        assertThat(db.sql.queryForObject("SELECT state FROM ord_refund_obligation WHERE execution_no='SRX-1'", String.class))
                .as("记录不动").isEqualTo("FAILED");
    }

    /** 金额、收款、订单不同，先退成的，替售后退的：都不算重退，失败照列 */
    @Test
    void whatIsNotARetryLeavesTheFailureListed() {
        order("SO2", "S1");
        counter("SRX-0", "R1", 300, "SUCCEEDED", 0);
        counter("SRX-1", "R1", 300, "FAILED", 1);
        counter("SRX-2", "R1", 200, "SUCCEEDED", 2);
        counter("SRX-3", "R2", 300, "SUCCEEDED", 3);
        planned("SRX-4", "SO2", "CASH", "R1", null, 300, "SUCCEEDED", null, null, 4);
        forAfterSale("SRX-5", "AS1", "CASH", 300, "SUCCEEDED", 5);
        assertThat(rows(List.of(State.FAILED))).extracting(Row::refundNo).containsExactly("SRX-1");
    }

    /** 按商品退的，还要行与件数相同（先后不论，只补零头的行不算） */
    @Test
    void refundsByLineAreARetryOnlyForTheSameLines() {
        counter("SRX-1", "R1", 300, "FAILED", 0);
        lines("SRX-1", "7:1:100", "8:2:200");
        counter("SRX-2", "R1", 300, "SUCCEEDED", 1);

        lines("SRX-2", "9:1:300");
        assertThat(rows(List.of(State.FAILED))).as("同价的别的商品").hasSize(1);
        lines("SRX-2", "7:2:100", "8:1:200");
        assertThat(rows(List.of(State.FAILED))).as("件数不同").hasSize(1);
        lines("SRX-2", "8:2:200", "7:1:99", "9:0:1");
        assertThat(rows(List.of(State.FAILED))).as("同样几件").isEmpty();
    }

    /** 一次退两笔收款只失败一笔：补退成了，前一次只剩退成的那笔。退哪几行记在第一笔上，补退的照样认得 */
    @Test
    void onlyTheFailedPartOfARefundIsPutAway() {
        counter("SRX-1", "R2", 500, "SUCCEEDED", 0);
        counter("SRX-1", "R1", 300, "FAILED", 0);
        lines("SRX-1", "7:1:800");
        counter("SRX-2", "R1", 300, "SUCCEEDED", 1);
        lines("SRX-2", "7:1:800");
        assertThat(all()).extracting(Row::refundNo, Row::amountMinor, Row::state).containsExactly(
                org.assertj.core.groups.Tuple.tuple("SRX-2", 300L, State.SUCCEEDED),
                org.assertj.core.groups.Tuple.tuple("SRX-1", 500L, State.SUCCEEDED));
    }

    /** 已知认不出、按口径会收起：没记退哪几件的两次同额退款，可能本来是两件事（TDD §2.15） */
    @Test
    void knownLimitTwoRefundsOfTheSameAmountWithoutLinesCountAsARetry() {
        counter("SRX-1", "R1", 300, "FAILED", 0);
        counter("SRX-2", "R1", 300, "SUCCEEDED", 1);
        lines("SRX-2", "7:1:300");
        assertThat(rows(List.of(State.FAILED))).as("只有一边记了退哪几件").isEmpty();
        lines("SRX-2");
        assertThat(rows(List.of(State.FAILED))).as("两边都没记").isEmpty();
    }

    /** 已知认不出、按口径会收起：同一行买了几件，分两次各退同样件数，一败一成（TDD §2.15） */
    @Test
    void knownLimitTheSameLineRefundedTwiceCountsAsARetry() {
        counter("SRX-1", "R1", 300, "FAILED", 0);
        lines("SRX-1", "7:1:300");
        counter("SRX-2", "R1", 300, "SUCCEEDED", 1);
        lines("SRX-2", "7:1:300");
        assertThat(rows(List.of(State.FAILED))).isEmpty();
    }

    /** 收起的不占一页的位置，翻页不重不漏 */
    @Test
    void whatIsPutAwayTakesNoPlaceOnAPage() {
        for (int i = 1; i <= 3; i++) {
            counter("SRX-" + i + "A", "R" + i, 300, "FAILED", i * 2);
            counter("SRX-" + i + "B", "R" + i, 300, "SUCCEEDED", i * 2 + 1);
        }
        var first = list.page("E1", "S1", new Query(null, null, null, null, 2));
        assertThat(first.items()).extracting(Row::refundNo).containsExactly("SRX-3B", "SRX-2B");
        var second = list.page("E1", "S1", new Query(null, null, null, first.nextCursor(), 2));
        assertThat(second.items()).extracting(Row::refundNo).containsExactly("SRX-1B");
        assertThat(second.nextCursor()).isNull();
    }

    /** 日期按门店的一天算：台北 12-24 是 UTC 12-23 16:00 起 */
    @Test
    void datesAreTheStoresOwn() {
        planned("SRX-1", "SO1", "CASH", "R1", null, 100, "SUCCEEDED", "K-1", null, -12 * 60);
        planned("SRX-2", "SO1", "CASH", "R2", null, 100, "SUCCEEDED", "K-2", null, -12 * 60 - 1);

        assertThat(all()).extracting(Row::refundNo).containsExactly("SRX-1");
        var yesterday = new Query(null, TODAY.minusDays(1), TODAY.minusDays(1), null, 20);
        assertThat(list.page("E1", "S1", yesterday).items()).extracting(Row::refundNo).containsExactly("SRX-2");
        assertThatThrownBy(() -> list.page("E1", "S1", new Query(null, TODAY, TODAY.minusDays(1), null, 20)))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> list.page("E1", "S1", new Query(null, TODAY.minusDays(94), TODAY, null, 20)))
                .isInstanceOf(BizException.class);
    }

    /** 同一毫秒发起的也不重不漏 */
    @Test
    void pagesNeitherRepeatNorSkip() {
        for (int i = 1; i <= 5; i++) {
            planned("SRX-" + i, "SO1", "CASH", "R" + i, null, 100, "SUCCEEDED", "K-" + i, null, i / 3);
        }
        var seen = new ArrayList<String>();
        String cursor = null;
        do {
            var page = list.page("E1", "S1", new Query(null, null, null, cursor, 2));
            assertThat(page.items()).hasSizeLessThanOrEqualTo(2);
            page.items().forEach(r -> seen.add(r.refundNo()));
            cursor = page.nextCursor();
        } while (cursor != null);
        assertThat(seen).containsExactly("SRX-5", "SRX-4", "SRX-3", "SRX-2", "SRX-1");
        assertThatThrownBy(() -> list.page("E1", "S1", new Query(null, null, null, "x", 2))).isInstanceOf(BizException.class);
    }

    /** near-pay 的退款单号查得到订单与支付单，退成、在途、失败、终端各一；别的主体查不到 */
    @Test
    void aPayRefundLeadsBackToItsOrder() {
        receipt("R1", "SO1", Source.STORE_COLLECT, null, "PO-1", 500);
        paidBack("RF-1", "SO1", "R1", Source.STORE_COLLECT, null, 100, RefundKind.REFUND, 0);
        planned("SRX-2", "SO1", "COLLECT", "R1", "PO-1", 100, "PROCESSING", "RF-2", null, 0);
        planned("SRX-3", "SO1", "COLLECT", "R1", "PO-1", 100, "FAILED", "RF-3", null, 0);
        terminal("TRA-4", "RF-4", "PO-4", 100, "PREPARED", null, "AUTO", 0);

        var nos = List.of("RF-1", "RF-2", "RF-3", "RF-4", "RF-5");
        var one = new PaySource("SO1", "PO-1");
        assertThat(list.paySources("E1", nos)).containsOnly(Map.entry("RF-1", one), Map.entry("RF-2", one),
                Map.entry("RF-3", one), Map.entry("RF-4", new PaySource("SO1", "PO-4")));
        assertThat(list.paySources("E2", nos)).isEmpty();
        assertThat(list.paySources("E1", List.of())).isEmpty();
    }

    // ------------------------------------------------------------------ 夹具

    private Row only() {
        assertThat(all()).hasSize(1);
        return all().getFirst();
    }

    private List<Row> all() {
        return rows(null);
    }

    private List<Row> rows(List<String> states) {
        return list.page("E1", "S1", new Query(states, null, null, null, 20)).items();
    }

    private void order(String no, String store) {
        db.sql.update("INSERT INTO ord_store_order(tenant_no,store_order_no,entity_no,store_no) VALUES('MAIN',?,'E1',?)", no, store);
    }

    private void planned(String refundNo, String order, String kind, String source, String payOrderNo, long amount,
                         String state, String proof, String error, int minutes) {
        Long finished = Set.of("SUCCEEDED", "FAILED").contains(state) ? NOON.toEpochMilli() + 5000 : null;
        db.sql.update("INSERT INTO ord_refund_obligation(execution_no,store_order_no,kind,source_no,currency,amount_minor,"
                + "payload_json,state,authority_proof,error_code,created_by,created_at,finished_at,entity_no,store_no)"
                + " SELECT ?,?,?,?,'TWD',?,?,?,?,?,'SF-1',?,?,entity_no,store_no FROM ord_store_order"
                + " WHERE tenant_no='MAIN' AND store_order_no=?", refundNo, order, kind, source, amount, payOrderNo, state,
                proof, error, stored(minutes), finished, order);
    }

    private void counter(String refundNo, String source, long amount, String state, int minutes) {
        planned(refundNo, "SO1", "CASH", source, null, amount, state, null, null, minutes);
    }

    private void settle(String refundNo, String state) {
        db.sql.update("UPDATE ord_refund_obligation SET state=? WHERE execution_no=?", state, refundNo);
    }

    /** 退哪几行，写法同 {@link ServiceLineRefunds}：行号:件数:金额；记在这次退款的第一笔上，不给就是没记 */
    private void lines(String refundNo, String... lines) {
        String json = lines.length == 0 ? null : "{\"state\":\"VOID\",\"lines\":["
                + java.util.Arrays.stream(lines).map(l -> l.split(":")).map(l -> "{\"orderItemId\":" + l[0]
                        + ",\"qty\":" + l[1] + ",\"amountMinor\":" + l[2] + "}").collect(java.util.stream.Collectors.joining(","))
                + "],\"worthMinor\":300}";
        db.sql.update("UPDATE ord_refund_obligation SET result_json=? WHERE id=(SELECT MIN(id) FROM ord_refund_obligation"
                + " WHERE execution_no=?)", json, refundNo);
    }

    private void forAfterSale(String refundNo, String afterSaleNo, String kind, long amount, String state, int minutes) {
        planned(refundNo, "SO1", kind, "R1", null, amount, state, null, null, minutes);
        db.sql.update("UPDATE ord_refund_obligation SET after_sale_no=? WHERE execution_no=?", afterSaleNo, refundNo);
    }

    private void terminal(String no, String refundNo, String payOrderNo, long amount, String status, String failCode,
                          String kind, int minutes) {
        db.sql.update("INSERT INTO ord_terminal_refund(refund_attempt_no,entity_no,store_no,store_order_no,payment_attempt_no,"
                + "pay_order_no,refund_no,kind_requested,amount_minor,currency,status,operator_no,idem_key,request_sha256,"
                + "fail_code,created_at) VALUES(?,'E1','S1','SO1','A-1',?,?,?,?,'TWD',?,'SF-1',?,'H',?,?)",
                no, payOrderNo, refundNo, kind, amount, status, no, failCode, stored(minutes));
    }

    private void receipt(String no, String order, String source, String method, String payOrderNo, long amount) {
        ledger(no, order, payOrderNo, null, source, method, amount, Purpose.PAY, null, -60);
    }

    private void paidBack(String refundNo, String order, String corrects, String source, String method, long amount,
                          String kind, int minutes) {
        ledger(refundNo + "-P", order, null, corrects, source, method, -amount, Purpose.REFUND, kind, minutes);
        db.sql.update("UPDATE ord_payment SET request_key=? WHERE record_no=?", refundNo, refundNo + "-P");
    }

    private void ledger(String no, String order, String payOrderNo, String corrects, String source, String method, long amount,
                        String purpose, String note, int minutes) {
        db.sql.update("INSERT INTO ord_payment(record_no,entity_no,store_no,store_order_no,pay_order_no,corrects_record_no,"
                + "source,method,pay_channel,amount_minor,currency,purpose,note,status,recorded_by,received_at,created_at)"
                + " VALUES(?,'E1','S1',?,?,?,?,?,'LINEPAY',?,'TWD',?,?,?,'SF-1',?,?)", no, order, payOrderNo, corrects, source,
                method, amount, purpose, note, Status.CONFIRMED,
                LocalDateTime.ofInstant(NOON.plusSeconds(minutes * 60L), ZoneOffset.UTC), stored(minutes));
    }

    /** 建行时间按 JVM 时区存 */
    private static LocalDateTime stored(int minutes) {
        return LocalDateTime.ofInstant(NOON.plusSeconds(minutes * 60L), ZoneId.systemDefault());
    }
}
