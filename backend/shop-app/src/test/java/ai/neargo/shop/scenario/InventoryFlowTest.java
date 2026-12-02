package ai.neargo.shop.scenario;

import org.springframework.jdbc.core.JdbcTemplate;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.SysOutboxMapper;
import ai.neargo.shop.invbridge.InventoryBackfillService;
import ai.neargo.shop.product.entity.PrdGoods;
import ai.neargo.shop.product.entity.PrdSku;
import ai.neargo.shop.product.mapper.ProductMappers.SkuMapper;
import ai.neargo.inventory.domain.entity.InvOutbox;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboxMapper;
import ai.neargo.inventory.domain.service.InventoryEventSink;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import ai.neargo.inventory.domain.service.InboundService;
import ai.neargo.inventory.domain.service.InventoryAclService;
import ai.neargo.inventory.domain.service.InventorySnapshotService;
import ai.neargo.inventory.domain.service.InventoryOrderTraceService;
import ai.neargo.inventory.domain.service.LocationService;
import ai.neargo.inventory.domain.service.OutboundService;
import ai.neargo.inventory.domain.service.ReservationService;
import ai.neargo.inventory.domain.service.OriginalReservationRestoreService;
import ai.neargo.inventory.domain.service.ReturnReceiptService;
import ai.neargo.inventory.domain.service.StockCountService;
import ai.neargo.inventory.domain.service.StockQueryService;
import ai.neargo.inventory.domain.service.TransferService;
import ai.neargo.inventory.domain.support.InvEnums;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 进销存主链路。
 *
 * <p>守的是六条不变式里能在单进程内验的那几条，**每一条都对着一件会真出事的事**：
 * <ol>
 *   <li>过账幂等 —— 重复点「过账」不会把库存加两遍</li>
 *   <li>预留不进销量 —— 没付钱的单不该出现在动销榜上</li>
 *   <li>不允许扣成负数 —— 错误停在录入处，而不是流进报表</li>
 *   <li>盘点用**开单那一刻的账面数**算差异 —— 否则中间卖掉的量会被算成盘亏</li>
 *   <li>调拨全程总量守恒（含在途）—— 不守恒的账发现不了错误</li>
 *   <li>销售出库不接受手工创建 —— 否则商家能凭空造销量</li>
 * </ol>
 */
@SpringBootTest
@ActiveProfiles("test")
class InventoryFlowTest {
    @Autowired private JdbcTemplate stockJdbc;

    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired
    SkuMapper skuMapper;
    @Autowired
    ai.neargo.shop.product.mapper.ProductMappers.GoodsMapper goodsMapper;
    @Autowired
    InventoryAclService acl;
    @Autowired
    LocationService locations;
    @Autowired
    InboundService inbound;
    @Autowired
    OutboundService outbound;
    @Autowired
    ReservationService reservations;
    @Autowired
    OriginalReservationRestoreService originalRestores;
    @Autowired
    ReturnReceiptService returnReceipts;
    @Autowired
    StockCountService counts;
    @Autowired
    TransferService transfers;
    @Autowired
    StockQueryService query;
    @Autowired
    InventoryOrderTraceService orderTrace;

    @Autowired
    InventoryBackfillService backfill;

    @Autowired
    InventorySnapshotService snapshots;

    /**
     * **required = false**：一个实现都没有时要让断言说出「没有出口」，
     * 而不是整个测试类因注入失败起不来 —— 那时报的是 UnsatisfiedDependency，
     * 看的人会去查 Spring 装配，而真正的问题是这个 SPI 没人实现。
     */
    @Autowired(required = false)
    java.util.List<InventoryEventSink> sinks;
    @Autowired
    OutboxMapper invOutboxMapper;
    @Autowired
    SysOutboxMapper sysOutboxMapper;

    @Test
    @DisplayName("★★★ 进货 → 下单预留 → 支付出库：预留不动实存，付款才扣")
    void reserveThenCommit() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 100), "老板");
        assertThat(onHand(f)).isEqualTo(100);

        reservations.reserve(f.owner, "SO-" + f.seq, List.of(
                new ReservationService.Line(f.item, f.location, 3)), 900);
        // 预留只动 reserved：实存一件没少，可用少了 3
        assertThat(onHand(f)).isEqualTo(100);
        assertThat(available(f)).isEqualTo(97);

        reservations.commit(f.owner, "SO-" + f.seq, "SYSTEM");
        assertThat(onHand(f)).isEqualTo(97);
        assertThat(available(f)).isEqualTo(97);
    }

    @Test
    @DisplayName("V2 支付转已付款占用，不扣实存也不参与待支付过期；首次子单交接才出库且可重放")
    void paidAllocationIssuesOnlyAtFulfillmentHandoff() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "老板");
        String payNo = "PAY-V2-" + f.seq;
        String firstSubOrder = "SUB-V2-A-" + f.seq;
        String secondSubOrder = "SUB-V2-B-" + f.seq;
        reservations.reserve(f.owner, payNo, List.of(
                new ReservationService.Line(f.item, f.location, 3, firstSubOrder),
                new ReservationService.Line(f.item, f.location, 2, secondSubOrder)), 900, 2);
        reservations.allocatePaidByRef(payNo);

        assertThat(onHand(f)).isEqualTo(10);
        assertThat(available(f)).isEqualTo(5);
        assertThat(reservations.expireOverdue(200)).isZero();

        String first = reservations.issueByFulfillmentRef(firstSubOrder, "店员");
        String retry = reservations.issueByFulfillmentRef(firstSubOrder, "店员");

        assertThat(first).isNotBlank();
        assertThat(retry).isEqualTo(first);
        assertThat(onHand(f)).isEqualTo(7);
        assertThat(available(f)).isEqualTo(5);

        var trace = orderTrace.trace(payNo);
        var issuedLine = trace.reservations().stream().flatMap(reservation -> reservation.lines().stream())
                .filter(line -> firstSubOrder.equals(line.fulfillmentRef())).findFirst().orElseThrow();
        assertThat(issuedLine.locationId()).isEqualTo(f.location);
        assertThat(issuedLine.reservedQty()).isEqualTo(3);
        assertThat(issuedLine.issuedQty()).isEqualTo(3);
        assertThat(issuedLine.issueLedger()).hasSize(1);
        assertThat(issuedLine.issueLedger().getFirst().balanceBefore()).isEqualTo(10);
        assertThat(issuedLine.issueLedger().getFirst().balanceAfter()).isEqualTo(7);

        String refundNo = "RF-V2-" + f.seq;
        originalRestores.restore(refundNo, payNo, List.of(new OriginalReservationRestoreService.ItemQty(f.item, 2)));
        originalRestores.restore(refundNo, payNo, List.of(new OriginalReservationRestoreService.ItemQty(f.item, 2)));
        assertThat(onHand(f)).isEqualTo(9);
        assertThat(available(f)).isEqualTo(7);

        reservations.issueByFulfillmentRef(secondSubOrder, "店员");
        reservations.issueByFulfillmentRef(secondSubOrder, "店员");
        assertThat(onHand(f)).isEqualTo(7);
        assertThat(available(f)).isEqualTo(7);
    }

    @Test
    @DisplayName("V2退货验收独立于退款：可售回原库位，不可售进隔离库位，重放不重复入库")
    void v2ReturnReceiptRoutesByQualityAndIsIdempotent() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "老板");
        String payNo = "PAY-V2-RETURN-" + f.seq;
        String subOrder = "SUB-V2-RETURN-" + f.seq;
        reservations.reserve(f.owner, payNo, List.of(
                new ReservationService.Line(f.item, f.location, 4, subOrder)), 900, 2);
        reservations.allocatePaidByRef(payNo);
        reservations.issueByFulfillmentRef(subOrder, "店员");

        String receiptNo = "RR-" + f.seq;
        List<ReturnReceiptService.Line> accepted = List.of(
                new ReturnReceiptService.Line(f.item, 1, ReturnReceiptService.Quality.SALEABLE),
                new ReturnReceiptService.Line(f.item, 1, ReturnReceiptService.Quality.UNSALEABLE));
        returnReceipts.receive(receiptNo, "AS-" + f.seq, payNo, subOrder, accepted, "店员");
        returnReceipts.receive(receiptNo, "AS-" + f.seq, payNo, subOrder, accepted, "店员");

        String quarantine = locations.quarantineLocation(f.owner);
        assertThat(locationOnHand(f.owner, quarantine, f.item)).isEqualTo(1);
        assertThat(locationOnHand(f.owner, f.location, f.item)).isEqualTo(7);
        assertThat(totalOf(f.owner, f.item)).isEqualTo(8);
        assertThatThrownBy(() -> returnReceipts.receive("RR-OVER-" + f.seq, "AS-" + f.seq,
                payNo, subOrder, List.of(new ReturnReceiptService.Line(f.item, 3,
                        ReturnReceiptService.Quality.SALEABLE)), "店员"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(totalOf(f.owner, f.item)).isEqualTo(8);
    }

    @Test
    void reservationRetryComparesOriginalNormalizedLinesAndLifecycle() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "SYSTEM");
        String ref = "SO-RETRY-" + f.seq;
        String sub = "SUB-RETRY-" + f.seq;
        String id = reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location, 1, sub),
                new ReservationService.Line(f.item, f.location, 2, sub)), 900, 2);
        assertThat(reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location, 3, sub)), 900, 2)).isEqualTo(id);
        assertThatThrownBy(() -> reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location, 4, sub)), 900, 2))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item + "-OTHER", f.location, 3, sub)), 900, 2))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location, 3, sub + "-OTHER")), 900, 2))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location + "-OTHER", 3, sub)), 900, 2))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location, 3, sub)), 900, 1))
                .isInstanceOf(BizException.class);
        var held = reservations.query(f.owner, ref).orElseThrow();
        assertThat(held.reservationId()).isEqualTo(id);
        assertThat(held.lifecycleVersion()).isEqualTo(2);
        assertThat(held.status()).isEqualTo(ReservationService.Status.HELD);
        assertThat(held.lines()).containsExactly(new ReservationService.Line(f.item, f.location, 3, sub));
        reservations.allocatePaidByRef(ref);
        assertThat(reservations.query(f.owner, ref).orElseThrow().status())
                .isEqualTo(ReservationService.Status.ALLOCATED);
        reservations.issueByFulfillmentRef(sub, "SYSTEM");
        assertThat(reservations.query(f.owner, ref).orElseThrow().status())
                .isEqualTo(ReservationService.Status.COMMITTED);
        assertThat(reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location, 3, sub)), 900, 2)).isEqualTo(id);
        assertThat(onHand(f)).isEqualTo(7);
        assertThat(available(f)).isEqualTo(7);
    }

    @Test
    void reservationQueryDistinguishesAbsenceFromCancellationTombstone() {
        Fixture f = fixture();
        String ref = "SO-QUERY-" + f.seq;
        assertThat(reservations.query(f.owner, ref)).isEmpty();
        reservations.cancelByRef(f.owner, ref);
        var cancelled = reservations.query(f.owner, ref).orElseThrow();
        assertThat(cancelled.status()).isEqualTo(ReservationService.Status.RELEASED);
        assertThat(cancelled.lines()).isEmpty();
        assertThatThrownBy(() -> reservations.reserve(f.owner, ref,
                List.of(new ReservationService.Line(f.item, f.location, 1)), 900))
                .isInstanceOf(BizException.class);
    }

    @Test
    void receiptAndRestoreShareOriginalCapacityInBothDirections() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "SYSTEM");
        String ref = "SO-SHARED-RETURN-" + f.seq;
        String sub = "SUB-SHARED-RETURN-" + f.seq;
        reservations.reserve(f.owner, ref,
                List.of(new ReservationService.Line(f.item, f.location, 4, sub)), 900, 2);
        reservations.allocatePaidByRef(ref);
        reservations.issueByFulfillmentRef(sub, "SYSTEM");
        returnReceipts.receive("RR-SHARED-" + f.seq, "AS-SHARED-" + f.seq, ref, sub,
                List.of(new ReturnReceiptService.Line(f.item, 2, ReturnReceiptService.Quality.SALEABLE)), "SYSTEM");
        assertThatThrownBy(() -> originalRestores.restore("RF-OVER-" + f.seq, ref,
                List.of(new OriginalReservationRestoreService.ItemQty(f.item, 3))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(onHand(f)).isEqualTo(8);
        originalRestores.restore("RF-REST-" + f.seq, ref,
                List.of(new OriginalReservationRestoreService.ItemQty(f.item, 2)));
        originalRestores.restore("RF-REST-" + f.seq, ref,
                List.of(new OriginalReservationRestoreService.ItemQty(f.item, 2)));
        assertThatThrownBy(() -> returnReceipts.receive("RR-OVER-SHARED-" + f.seq,
                "AS-SHARED-" + f.seq, ref, sub,
                List.of(new ReturnReceiptService.Line(f.item, 1, ReturnReceiptService.Quality.SALEABLE)), "SYSTEM"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(onHand(f)).isEqualTo(10);
    }

    @Test
    void postpaidAcceptanceSurvivesExpiryAndLatePaymentNeverRedeductsIssue() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "SYSTEM");
        String ref = "SO-POSTPAID-" + f.seq;
        String first = "SUB-POSTPAID-A-" + f.seq;
        String second = "SUB-POSTPAID-B-" + f.seq;
        List<ReservationService.Line> original = List.of(
                new ReservationService.Line(f.item, f.location, 2, first),
                new ReservationService.Line(f.item, f.location, 2, second));
        String reservationId = reservations.reserve(f.owner, ref, original, -60, 3);
        assertThat(reservations.issueByFulfillmentRef(first, "SYSTEM")).isNull();
        assertThat(onHand(f)).isEqualTo(10);
        reservations.acceptUnpaid(f.owner, ref);
        reservations.acceptUnpaid(f.owner, ref);
        reservations.expireOverdue(200);
        var accepted = reservations.query(f.owner, ref).orElseThrow();
        assertThat(accepted.status()).isEqualTo(ReservationService.Status.ACCEPTED_UNPAID);
        assertThat(accepted.paymentAcknowledged()).isFalse();
        assertThat(available(f)).isEqualTo(6);
        assertThat(reservations.reserve(f.owner, ref, original.reversed(), 900, 3)).isEqualTo(reservationId);
        assertThatThrownBy(() -> reservations.reserve(f.owner, ref, original, 900, 2))
                .isInstanceOf(BizException.class);

        String outboundNo = reservations.issueByFulfillmentRef(first, "SYSTEM");
        assertThat(reservations.issueByFulfillmentRef(first, "SYSTEM")).isEqualTo(outboundNo);
        var partial = reservations.query(f.owner, ref).orElseThrow();
        assertThat(partial.status()).isEqualTo(ReservationService.Status.PARTIAL_UNPAID);
        assertThat(partial.paymentAcknowledged()).isFalse();
        assertThat(onHand(f)).isEqualTo(8);
        assertThat(available(f)).isEqualTo(6);

        reservations.allocatePaidByRef(ref);
        reservations.allocatePaidByRef(ref);
        assertThat(reservations.commit(f.owner, ref, "PAYMENT")).isEqualTo(outboundNo);
        var paid = reservations.query(f.owner, ref).orElseThrow();
        assertThat(paid.status()).isEqualTo(ReservationService.Status.PARTIALLY_COMMITTED);
        assertThat(paid.paymentAcknowledged()).isTrue();
        assertThat(onHand(f)).isEqualTo(8);
        reservations.issueByFulfillmentRef(second, "SYSTEM");
        assertThat(reservations.query(f.owner, ref).orElseThrow().status())
                .isEqualTo(ReservationService.Status.COMMITTED);
        assertThat(onHand(f)).isEqualTo(6);
        assertThat(available(f)).isEqualTo(6);
    }

    @Test
    void fullyIssuedUnpaidOrderRemainsUnpaidUntilPaymentCommit() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "SYSTEM");
        String ref = "SO-CREDIT-ISSUE-" + f.seq;
        String sub = "SUB-CREDIT-ISSUE-" + f.seq;
        reservations.reserve(f.owner, ref, List.of(new ReservationService.Line(f.item, f.location, 3, sub)), 900, 3);
        reservations.acceptUnpaid(f.owner, ref);
        String outboundNo = reservations.issueByFulfillmentRef(sub, "SYSTEM");
        var issued = reservations.query(f.owner, ref).orElseThrow();
        assertThat(issued.status()).isEqualTo(ReservationService.Status.ISSUED_UNPAID);
        assertThat(issued.paymentAcknowledged()).isFalse();
        assertThat(onHand(f)).isEqualTo(7);
        assertThat(reservations.commit(f.owner, ref, "PAYMENT")).isEqualTo(outboundNo);
        assertThat(reservations.commit(f.owner, ref, "PAYMENT")).isEqualTo(outboundNo);
        assertThat(reservations.issueByFulfillmentRef(sub, "SYSTEM")).isEqualTo(outboundNo);
        var paid = reservations.query(f.owner, ref).orElseThrow();
        assertThat(paid.status()).isEqualTo(ReservationService.Status.COMMITTED);
        assertThat(paid.paymentAcknowledged()).isTrue();
        assertThat(onHand(f)).isEqualTo(7);
    }

    @Test
    void postpaidCancellationReleasesOnlyUnissuedAndReturnsRequireOriginalIssue() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "SYSTEM");
        String ref = "SO-CREDIT-CANCEL-" + f.seq;
        String issuedSub = "SUB-CREDIT-SENT-" + f.seq;
        String cancelledSub = "SUB-CREDIT-CANCEL-" + f.seq;
        reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location, 2, issuedSub),
                new ReservationService.Line(f.item, f.location, 3, cancelledSub)), 900, 3);
        reservations.acceptUnpaid(f.owner, ref);
        reservations.issueByFulfillmentRef(issuedSub, "SYSTEM");
        reservations.cancelByRef(f.owner, ref);
        reservations.cancelByRef(f.owner, ref);
        var cancelled = reservations.query(f.owner, ref).orElseThrow();
        assertThat(cancelled.status()).isEqualTo(ReservationService.Status.PARTIAL_RELEASED);
        assertThat(cancelled.paymentAcknowledged()).isFalse();
        assertThat(reservations.issueByFulfillmentRef(cancelledSub, "SYSTEM")).isNull();
        assertThat(onHand(f)).isEqualTo(8);
        assertThat(available(f)).isEqualTo(8);
        assertThatThrownBy(() -> originalRestores.restore("RF-CREDIT-OVER-" + f.seq, ref,
                List.of(new OriginalReservationRestoreService.ItemQty(f.item, 3))))
                .isInstanceOf(IllegalStateException.class);
        originalRestores.restore("RF-CREDIT-RETURN-" + f.seq, ref,
                List.of(new OriginalReservationRestoreService.ItemQty(f.item, 2)));
        assertThat(onHand(f)).isEqualTo(10);
        reservations.allocatePaidByRef(ref);
        assertThat(reservations.query(f.owner, ref).orElseThrow().paymentAcknowledged()).isTrue();
        assertThat(onHand(f)).isEqualTo(10);
    }

    @Test
    void partialCancellationBeforeAcceptanceDoesNotProtectRemainderFromExpiry() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "SYSTEM");
        String ref = "SO-CREDIT-PREACCEPT-" + f.seq;
        String cancelledSub = "SUB-CREDIT-PREACCEPT-VOID-" + f.seq;
        reservations.reserve(f.owner, ref, List.of(
                new ReservationService.Line(f.item, f.location, 2, cancelledSub),
                new ReservationService.Line(f.item, f.location, 3, "SUB-CREDIT-PREACCEPT-LIVE-" + f.seq)), -60, 3);
        reservations.releaseAllocatedByFulfillmentRef(cancelledSub);
        assertThat(reservations.query(f.owner, ref).orElseThrow().status())
                .isEqualTo(ReservationService.Status.HELD);
        assertThat(available(f)).isEqualTo(7);
        reservations.expireOverdue(200);
        assertThat(reservations.query(f.owner, ref).orElseThrow().status())
                .isEqualTo(ReservationService.Status.EXPIRED);
        assertThat(onHand(f)).isEqualTo(10);
        assertThat(available(f)).isEqualTo(10);
    }

    @Test
    void postpaidPaymentBeforeHandoffOnlyAllocatesAndKeepsIssueAtHandoff() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "SYSTEM");
        String ref = "SO-CREDIT-EARLYPAY-" + f.seq;
        String sub = "SUB-CREDIT-EARLYPAY-" + f.seq;
        reservations.reserve(f.owner, ref, List.of(new ReservationService.Line(f.item, f.location, 3, sub)), 900, 3);
        reservations.acceptUnpaid(f.owner, ref);
        assertThat(reservations.commit(f.owner, ref, "PAYMENT")).isNull();
        assertThat(reservations.query(f.owner, ref).orElseThrow().status())
                .isEqualTo(ReservationService.Status.ALLOCATED);
        assertThat(onHand(f)).isEqualTo(10);
        assertThat(available(f)).isEqualTo(7);
        reservations.issueByFulfillmentRef(sub, "SYSTEM");
        reservations.allocatePaidByRef(ref);
        assertThat(onHand(f)).isEqualTo(7);
        assertThat(available(f)).isEqualTo(7);
    }

    @Test
    void creditAcceptanceRejectsMissingOrdinaryAndCancelledReservations() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "SYSTEM");
        String missing = "SO-CREDIT-MISSING-" + f.seq;
        assertThatThrownBy(() -> reservations.acceptUnpaid(f.owner, missing)).isInstanceOf(BizException.class);
        assertThat(reservations.query(f.owner, missing)).isEmpty();
        String ordinary = "SO-ORDINARY-" + f.seq;
        reservations.reserve(f.owner, ordinary, List.of(new ReservationService.Line(f.item, f.location, 2)), 900, 2);
        assertThatThrownBy(() -> reservations.acceptUnpaid(f.owner, ordinary)).isInstanceOf(BizException.class);
        String cancelled = "SO-CREDIT-VOID-" + f.seq;
        reservations.reserve(f.owner, cancelled, List.of(new ReservationService.Line(f.item, f.location, 3)), 900, 3);
        reservations.release(f.owner, cancelled);
        assertThatThrownBy(() -> reservations.acceptUnpaid(f.owner, cancelled)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> reservations.commit(f.owner, cancelled, "PAYMENT"))
                .isInstanceOf(BizException.class);
        assertThat(onHand(f)).isEqualTo(10);
        assertThat(available(f)).isEqualTo(8);
    }

    @Test
    @DisplayName("V1 已付款订单在实际发货事件重放时不二次扣库存")
    void legacyPaymentDeductLifecycleIgnoresLaterHandoffIssue() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 8), "老板");
        String payNo = "PAY-V1-" + f.seq;
        String subOrderNo = "SUB-V1-" + f.seq;
        reservations.reserve(f.owner, payNo, List.of(new ReservationService.Line(f.item, f.location, 3, subOrderNo)), 900, 1);
        reservations.commit(f.owner, payNo, "SYSTEM");
        int afterPayment = onHand(f);

        reservations.issueByFulfillmentRef(subOrderNo, "SYSTEM");

        assertThat(afterPayment).isEqualTo(5);
        assertThat(onHand(f)).isEqualTo(afterPayment);
    }

    @Test
    @DisplayName("V2 未交接退款只释放对应子单占用，不生成入库，也不释放同主单其他门店子单")
    void preHandoffRefundReleasesOnlyItsSubOrderAllocation() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "老板");
        String payNo = "PAY-V2-REFUND-" + f.seq;
        String refundSub = "SUB-V2-REFUND-" + f.seq;
        String liveSub = "SUB-V2-LIVE-" + f.seq;
        reservations.reserve(f.owner, payNo, List.of(
                new ReservationService.Line(f.item, f.location, 3, refundSub),
                new ReservationService.Line(f.item, f.location, 2, liveSub)), 900, 2);
        reservations.allocatePaidByRef(payNo);

        reservations.releaseAllocatedByFulfillmentRef(refundSub);
        reservations.releaseAllocatedByFulfillmentRef(refundSub);

        assertThat(onHand(f)).isEqualTo(10);
        assertThat(available(f)).isEqualTo(8);
        reservations.issueByFulfillmentRef(refundSub, "SYSTEM");
        reservations.issueByFulfillmentRef(liveSub, "SYSTEM");
        assertThat(onHand(f)).isEqualTo(8);
        assertThat(available(f)).isEqualTo(8);
    }

    @Test
    @DisplayName("★★★ 重复 commit 不会扣两遍 —— 幂等靠自然键，不靠调用方记得只调一次")
    void commitIsIdempotent() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "老板");
        reservations.reserve(f.owner, "SO-" + f.seq, List.of(
                new ReservationService.Line(f.item, f.location, 2)), 900);

        String first = reservations.commit(f.owner, "SO-" + f.seq, "SYSTEM");
        String again = reservations.commit(f.owner, "SO-" + f.seq, "SYSTEM");

        assertThat(again).isEqualTo(first);
        assertThat(onHand(f)).isEqualTo(8);
    }

    @Test
    @DisplayName("★★★ 到期预留要能数出「还积着多少」—— 只报本轮回收数，答不出回收有没有出问题")
    void overdueBacklogIsCountable() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "老板");

        /*
         * **负 ttl：这一笔一落库就已经过期。** 用 0 不行 —— `expires_at` 会正好
         * 等于 now，而判据是严格小于（`expires_at < now()`），同一时刻不算过期。
         * 这不是钻空子：真实场景里「过期」永远是时间走过去造成的，
         * 测试里没法等，只能把它放在过去。
         */
        reservations.reserve(f.owner, "SO-overdue-" + f.seq, List.of(
                new ReservationService.Line(f.item, f.location, 2)), -60);

        assertThat(reservations.countOverdue())
                .as("刚落的这一笔已经过期，该被数进来").isGreaterThan(0);

        /*
         * **回收之后要归零。** 这条断言才是这个数的意义所在：
         * 它不为零就说明回收没跟上 —— 而回收不跟上时，那批货被永久占着，
         * 商家看到的是「有货卖不出去」，任何地方都不会报错。
         */
        reservations.expireOverdue(200);
        assertThat(reservations.countOverdue())
                .as("回收完就该归零；不归零 = 这个任务出问题了，而这正是要报出来的那件事")
                .isZero();
        assertThat(onHand(f)).as("回收不改在手数，只是把占住的放开").isEqualTo(10);
    }

    @Test
    @DisplayName("★★★ 释放后可用回来，且没有产生任何流水 —— 没成交的单不进销量")
    void releaseLeavesNoLedger() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "老板");
        int before = query.ledger(f.owner, f.item, null, f.location, null, 50).entries().size();

        reservations.reserve(f.owner, "SO-" + f.seq, List.of(
                new ReservationService.Line(f.item, f.location, 4)), 900);
        reservations.release(f.owner, "SO-" + f.seq);

        assertThat(available(f)).isEqualTo(10);
        assertThat(query.ledger(f.owner, f.item, null, f.location, null, 50).entries()).hasSize(before);
    }

    @Test
    @DisplayName("作废的盘点单不能再过账 —— 否则盈亏单照写、状态翻回 POSTED（TDD-pocket接口路径对齐 §3）")
    void voidedCountCannotBePosted() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 2), "老板");
        String countNo = counts.open(f.owner, f.location, List.of(f.item), "老板");
        counts.fill(f.owner, countNo, List.of(new StockCountService.Filled(f.item, 5, InvEnums.Reason.CHECK)));   // 盘盈 3
        counts.cancel(f.owner, countNo, "老板");

        assertThatThrownBy(() -> counts.post(f.owner, countNo, "老板")).isInstanceOf(RuntimeException.class);
        assertThat(onHand(f)).isEqualTo(2);
    }

    @Test
    @DisplayName("★★★ 出库不许把实存扣成负数 —— 错误停在录入处，不流进报表")
    void cannotGoNegative() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 2), "老板");

        assertThatThrownBy(() -> outbound.postDirectly(new OutboundService.Draft(
                f.owner, f.location, InvEnums.OutboundPurpose.SCRAP, null, null,
                InvEnums.Reason.BROKEN, LocalDateTime.now(), null,
                List.of(new OutboundService.Line(f.item, 5, null))), "张伟"))
                .isInstanceOf(BizException.class);

        assertThat(onHand(f)).isEqualTo(2);
    }

    @Test
    @DisplayName("★★★ 销售出库不接受手工创建 —— 否则商家能凭空造销量")
    void saleCannotBeHandMade() {
        Fixture f = fixture();
        assertThatThrownBy(() -> outbound.createDraft(new OutboundService.Draft(
                f.owner, f.location, InvEnums.OutboundPurpose.SALE, "SO-fake", null, null,
                LocalDateTime.now(), null, List.of(new OutboundService.Line(f.item, 1, null)))))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("盘点冻结实物出入库，不能把开盘后的交接重复算成盘亏")
    void countFreezesPhysicalMutationsUntilPosting() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "老板");

        String countNo = counts.open(f.owner, f.location, List.of(f.item), "张伟");
        // 开盘后可建立预留，但实际交接出库被截止守卫阻止。
        reservations.reserve(f.owner, "SO-" + f.seq, List.of(
                new ReservationService.Line(f.item, f.location, 2)), 900);
        assertThatThrownBy(() -> reservations.commit(f.owner, "SO-" + f.seq, "SYSTEM"))
                .isInstanceOf(BizException.class);
        assertThat(onHand(f)).isEqualTo(10);

        // 实盘 8：只生成 -2 一次。
        counts.fill(f.owner, countNo, List.of(
                new StockCountService.Filled(f.item, 8, InvEnums.Reason.BROKEN)));
        counts.post(f.owner, countNo, "张伟");
        assertThat(onHand(f)).isEqualTo(8);
        counts.post(f.owner, countNo, "张伟");
        assertThat(onHand(f)).isEqualTo(8);
    }

    @Test
    @DisplayName("未录入实盘数量的盘点不能过账，实盘0仍是有效输入")
    void countRequiresEveryLineAndAcceptsZero() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 3), "老板");
        String countNo = counts.open(f.owner, f.location, List.of(f.item), "张伟");
        assertThatThrownBy(() -> counts.post(f.owner, countNo, "张伟")).isInstanceOf(BizException.class);
        counts.fill(f.owner, countNo, List.of(new StockCountService.Filled(f.item, 0, InvEnums.Reason.BROKEN)));
        counts.post(f.owner, countNo, "张伟");
        assertThat(onHand(f)).isZero();
    }

    @Test
    @DisplayName("期初对齐重试使用稳定操作号，不重复生成盘点凭证")
    void countAdjustmentWithOperationNoIsIdempotent() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 10), "老板");
        counts.adjustOneIdempotent(f.owner, f.location, f.item, 8, InvEnums.Reason.CHECK, "Codex", "ALIGN-LINE-1");
        int ledgerAfterFirst = query.ledger(f.owner, f.item, null, f.location, null, 50).entries().size();

        counts.adjustOneIdempotent(f.owner, f.location, f.item, 8, InvEnums.Reason.CHECK, "Codex", "ALIGN-LINE-1");

        assertThat(onHand(f)).isEqualTo(8);
        assertThat(query.ledger(f.owner, f.item, null, f.location, null, 50).entries()).hasSize(ledgerAfterFirst);
        assertThatThrownBy(() -> counts.adjustOneIdempotent(f.owner, f.location, f.item, 7,
                InvEnums.Reason.CHECK, "Codex", "ALIGN-LINE-1")).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("弱网重试并发到达：盘点过账、调拨收货各只过账一次（TDD-库存过账并发与线下销售防重 AC1）")
    void concurrentReceiveAndPostEachHappenOnce() throws Exception {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 2), "老板");
        String countNo = counts.open(f.owner, f.location, List.of(f.item), "老板");
        counts.fill(f.owner, countNo, List.of(new StockCountService.Filled(f.item, 5, InvEnums.Reason.CHECK)));
        twice(() -> counts.post(f.owner, countNo, "老板"));
        assertThat(onHand(f)).as("盘盈 3 只记一次：2 → 5，不是 8").isEqualTo(5);

        Fixture g = fixture();
        String to = locations.createWarehouse(g.owner, "二店-" + g.seq, "老板");
        inbound.postDirectly(purchase(g, 20), "老板");
        String no = transfers.create(g.owner, g.location, to, List.of(new TransferService.Line(g.item, 8)), "老板");
        transfers.ship(g.owner, no, null, null, null, "老板");
        twice(() -> transfers.receive(g.owner, no, "老板"));
        assertThat(locationOnHand(g.owner, to, g.item)).isEqualTo(8);
        assertThat(locationOnHand(g.owner, locations.transitLocation(g.owner), g.item)).isZero();
    }

    /** 两个线程同时起跑执行同一个动作；任何一边抛错都算失败 */
    private static void twice(Runnable action) throws Exception {
        var start = new java.util.concurrent.CyclicBarrier(2);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    action.run();
                    return null;
                }));
            }
            for (var future : futures) future.get(30, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("★★★ 调拨全程总量守恒 —— 包括货在在途库位上的那一段")
    void transferConservesTotal() {
        Fixture f = fixture();
        String to = locations.createWarehouse(f.owner, "二店-" + f.seq, "老板");
        inbound.postDirectly(purchase(f, 20), "老板");
        int total = totalOf(f.owner, f.item);

        String no = transfers.create(f.owner, f.location, to,
                List.of(new TransferService.Line(f.item, 8)), "老板");
        // 这条用例验的是「合计一件不差」，与承运方无关 —— 三个新参数传 null
        transfers.ship(f.owner, no, null, null, null, "老板");
        // 发出之后、收到之前：来源少了 8，在途多了 8，**合计一件不差**
        assertThat(totalOf(f.owner, f.item)).isEqualTo(total);

        transfers.receive(f.owner, no, "老板");
        assertThat(totalOf(f.owner, f.item)).isEqualTo(total);
    }

    @Test
    @DisplayName("★★★ 调拨草稿能作废，已发出的不能 —— 那时要的是退回不是作废")
    void transferDraftCanBeVoidedButShippedCannot() {
        Fixture f = fixture();
        String to = locations.createWarehouse(f.owner, "二店-" + f.seq, "老板");
        inbound.postDirectly(purchase(f, 20), "老板");
        int total = totalOf(f.owner, f.item);

        /*
         * 建错一张就作废掉。**此前调拨一张撤销路径都没有**：单据列表的作废按钮
         * 只放行出入库单，详情页也没有口子，于是错单永远挂在那儿
         *（2026-09-02 生产上有三张这样的草稿）。
         */
        String draft = transfers.create(f.owner, f.location, to,
                List.of(new TransferService.Line(f.item, 8)), "老板");
        transfers.cancel(f.owner, draft, "老板");
        assertThat(transfers.detail(f.owner, draft).status())
                .as("作废之后状态要变 —— VOIDED 这一档早就定义了，只是从来没人写进去")
                .isEqualTo(InvEnums.TransferStatus.VOIDED);
        assertThat(totalOf(f.owner, f.item))
                .as("草稿本来就没动过库存，作废它一件都不该少").isEqualTo(total);
        // 幂等：弱网下重复提交是常事
        transfers.cancel(f.owner, draft, "老板");

        /*
         * **已发出的不给。** 货正停在在途库位上，把它弄回去是「退回」——
         * 得再走一遍成对的一出一入。混成同一个动作的话，账上会凭空少一批货。
         */
        String shipped = transfers.create(f.owner, f.location, to,
                List.of(new TransferService.Line(f.item, 5)), "老板");
        transfers.ship(f.owner, shipped, null, null, null, "老板");
        assertThatThrownBy(() -> transfers.cancel(f.owner, shipped, "老板"))
                .as("已发出的调拨不能作废")
                .isInstanceOf(BizException.class);
        assertThat(totalOf(f.owner, f.item))
                .as("被拒之后账上一件不差 —— 半路失败把货吃掉才是最坏的结果")
                .isEqualTo(total);
    }

    @Test
    @DisplayName("★★ 作废已过账的入库单写反向流水，不删原行")
    void voidWritesReverseLedger() {
        Fixture f = fixture();
        String no = inbound.postDirectly(purchase(f, 6), "老板");
        int rowsBefore = query.ledger(f.owner, f.item, null, f.location, null, 50).entries().size();

        inbound.voidOrder(f.owner, no, "老板");

        assertThat(onHand(f)).isZero();
        // 原行还在，多出一行反向 —— 不是把那一行改掉或删掉
        assertThat(query.ledger(f.owner, f.item, null, f.location, null, 50).entries())
                .hasSize(rowsBefore + 1);
    }

    @Test
    @DisplayName("★★★ 搬过来的条目要有**商品名** —— 不是货号，那个商家认不出来")
    void migratedItemCarriesGoodsTitle() {
        /*
         * 线上实测到的：库存清单上是一列 `G0001 · 10斤装`、
         * `G202608172140220000026 · 500g`。搬运把 `goodsNo` 当成 name 传了，
         * 而可读的名字在 `prd_goods.title` 上，SKU 上没有。
         *
         * 界面照常渲染、接口照常 200 —— 只是商家看不懂自己的库存。
         */
        int seq = SEQ.incrementAndGet();
        String goodsNo = "G-TITLE-" + seq;
        String skuNo = "SKU-TITLE-" + seq;
        String title = "东北五常大米-" + seq;

        PrdGoods goods = new PrdGoods();
        goods.setGoodsNo(goodsNo);
        goods.setEntityNo("E-TITLE-" + seq);
        goods.setTitle(title);
        goods.setType("STANDARD");
        goodsMapper.insert(goods);

        PrdSku sku = new PrdSku();
        sku.setSkuNo(skuNo);
        sku.setGoodsNo(goodsNo);
        sku.setEntityNo("E-TITLE-" + seq);
        sku.setMarket("CN");
        sku.setPrice(3900L);
        skuMapper.insert(sku);
        SkuBalanceFixture.seed(stockJdbc, sku.getSkuNo(), 12, 0);

        try {
            Long cursor = null;
            do {
                cursor = backfill.run(false, 500, cursor).nextAfterId();
            } while (cursor != null);

            String ownerId = acl.ownerOfSku(skuNo);
            String itemId = acl.itemIdOfSku(skuNo);
            assertThat(itemId).as("前提：这个 SKU 应当已经搬过来了").isNotNull();

            assertThat(query.itemDetail(ownerId, itemId).name())
                    .as("条目名是货号而不是商品名 —— 商家在库存清单上看到的就是这一串")
                    .isEqualTo(title);
        } finally {
            skuMapper.delete(Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, skuNo));
            goodsMapper.delete(Wrappers.<PrdGoods>lambdaQuery().eq(PrdGoods::getGoodsNo, goodsNo));
        }
    }

    @Test
    @DisplayName("★★★ 搬完之后**从门店视角**要看得见货 —— 否则商家点进库存是一片空")
    void storeViewSeesMigratedStock() {
        /*
         * 复现线上那一幕：商家的库存是主体级的（一行门店库存都没有），
         * 搬运把它落到默认仓；而 B 端九屏解析到的是**门店自己那个空库位**，
         * 于是「库存」页一件都没有，货却一件没少地躺在仓库里，且不报错。
         *
         * 平台侧的语义在 StockPortImpl：按 SKU 判定，该 SKU 一行门店库存都没有时
         * 就是主体级，**每个门店都从主体池卖** —— 门店确实是从那个仓取货的。
         */
        int seq = SEQ.incrementAndGet();
        String entityNo = "E-STOREVIEW-" + seq;
        String skuNo = "SKU-STOREVIEW-" + seq;
        String storeNo = "ST-STOREVIEW-" + seq;

        PrdSku sku = new PrdSku();
        sku.setSkuNo(skuNo);
        sku.setGoodsNo("G-STOREVIEW-" + seq);
        sku.setEntityNo(entityNo);
        sku.setMarket("CN");
        sku.setPrice(2500L);
        skuMapper.insert(sku);
        SkuBalanceFixture.seed(stockJdbc, sku.getSkuNo(), 60, 0);

        try {
            String ownerId = acl.ownerIdOf(entityNo);

            // ① 新建的门店库位必须自带发货源 —— 不带就会解析到自己那个空库位
            String storeLoc = acl.locationIdOf(entityNo, storeNo);
            assertThat(locations.resolveStockLocation(ownerId, storeLoc))
                    .as("新建门店库位没有发货源 —— 商家第一次点开库存就会看到空的")
                    .isEqualTo(locations.defaultLocation(ownerId));

            // ② 把发货源抹掉，模拟「修复之前就已经建出来的」那些库位
            locations.setSource(ownerId, storeLoc, null, "测试");
            assertThat(locations.resolveStockLocation(ownerId, storeLoc)).isEqualTo(storeLoc);

            // ③ 真搬一遍（扫到末尾，确保这个新 SKU 被扫到）
            Long cursor = null;
            do {
                cursor = backfill.run(false, 500, cursor).nextAfterId();
            } while (cursor != null);

            // ④ 按 B 端的解析方式取数：必须看得见
            String resolved = locations.resolveStockLocation(ownerId, storeLoc);
            assertThat(resolved)
                    .as("搬运没有把空的门店库位指回主体默认仓")
                    .isEqualTo(locations.defaultLocation(ownerId));
            assertThat(query.summary(ownerId, resolved).itemCount())
                    .as("从门店视角一件都看不到 —— 货在默认仓，而九屏看的是门店库位")
                    .isGreaterThan(0);
        } finally {
            // 共享库：造的 SKU 要收走，否则别的用例只跑一批时会被它挤掉 fixture
            skuMapper.delete(Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, skuNo));
        }
    }

    @Test
    @DisplayName("★★★ 只算不写就是一行都不写 —— dry-run 曾经建了 owner/item/ref/location")
    void dryRunWritesNothing() {
        /*
         * 造一个**一定没搬过**的 SKU。
         *
         * 不造的话，库里已经全搬完时 upsertItem 什么都不会插，这条断言就是空的 ——
         * 它会永远绿着，而它本来要拦的正是「排练写了真数据」。
         */
        int seq = SEQ.incrementAndGet();
        String skuNo = "SKU-DRY-" + seq;
        PrdSku sku = new PrdSku();
        sku.setSkuNo(skuNo);
        sku.setGoodsNo("G-DRY-" + seq);
        sku.setEntityNo("E-DRY-" + seq);
        sku.setMarket("CN");
        sku.setPrice(1000L);
        skuMapper.insert(sku);
        SkuBalanceFixture.seed(stockJdbc, sku.getSkuNo(), 7, 0);

        try {
            assertThat(acl.itemIdOfSku(skuNo)).as("前提：它还没搬过").isNull();

            // 扫到末尾 —— 只跑一批的话这个新 SKU 可能压根没被扫到
            Long cursor = null;
            int pending = 0;
            do {
                InventoryBackfillService.Report r = backfill.run(true, 500, cursor);
                cursor = r.nextAfterId();
                pending += r.pending();
            } while (cursor != null);

            assertThat(pending).as("没搬过的必须出现在待搬里").isGreaterThan(0);
            assertThat(acl.itemIdOfSku(skuNo))
                    .as("「只算不写」写了主数据 —— ownerIdOf/upsertItem/locationIdOf 都是"
                            + "「没有就建」，而它们原来在 dryRun 判断之前无条件执行")
                    .isNull();
            assertThat(acl.ownerOfSku(skuNo)).as("业主也不该被建出来").isNull();
        } finally {
            /*
             * **必须把这个 SKU 收走。** 留在库里的话，别的用例里
             * `backfill.run(false, 500, null)` 只跑一批 —— 多出来的 SKU 会把
             * 它自己的 fixture 挤出那一批，于是它的 SKU 没被搬，断言在
             * 「付款之后实存真扣」那一行红掉，而报错与 dry-run 毫无关系。
             * 单独跑绿、合起来跑红，就是这么来的。
             */
            skuMapper.delete(Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, skuNo));
        }
    }

    @Test
    @DisplayName("★★★ 存量搬运幂等 —— 重跑不会把库存搬两遍")
    void backfillIsIdempotent() {
        // 平台侧的存量（DevSeeder 种的 SKU）搬一批。**同一个窗口**跑两次
        InventoryBackfillService.Report first = backfill.run(false, 50, null);
        int movedFirst = first.moved();
        assertThat(movedFirst).as("第一轮应当搬到东西").isGreaterThan(0);

        InventoryBackfillService.Report second = backfill.run(false, 50, null);
        /*
         * 第二轮一条都不该再搬。
         *
         * 幂等靠的是 INIT 单（source_type=INIT + source_ref=平台键），
         * **不是「余额是不是 0」** —— 搬完之后正常出入库会让余额变成任何数，
         * 拿它当判据的话，卖掉几件之后重跑会再搬一遍。
         */
        assertThat(second.moved()).as("重跑不该再搬").isZero();
        assertThat(second.skipped()).as("应当全部跳过").isGreaterThan(0);
    }

    @Test
    @DisplayName("★★★ 搬完之后对差必须干净 —— 这是 G3 闸门的判据")
    void backfillLeavesNoDiff() {
        // **搬到末尾**再对差。只搬一批就对差，等于拿「看过的那些」当「全部」
        Long cursor = null;
        do {
            InventoryBackfillService.Report r = backfill.run(false, 50, cursor);
            cursor = r.nextAfterId();
        } while (cursor != null);
        // 完整的搬运 = 余额 + 在途预留（fb690c847）。只搬余额时，库里只要有别的用例下单留下的锁，
        // 平台 held>0 而进销存 reserved=0，对差就永远不干净 —— 那不是本条要测的东西。
        // 一次搬完：它按 status=LOCKED 选、平台侧状态不变，重复调用会反复选中同一批（幂等地「再搬」一次），
        // 所以不能写成「搬到返回 0 为止」的循环 —— 那是死循环。
        backfill.migrateHeldLocks(10_000);

        InventoryBackfillService.Report diff = backfill.diffOnly(5000);

        assertThat(diff.clean())
                .as("搬过的条目两边的数必须一致且没有待搬的，否则不得切真相源；"
                        + "差异：%s，待搬：%d", diff.diffs(), diff.pending())
                .isTrue();
    }

    @Test
    @DisplayName("★★★ 搬运会**前进** —— 没有游标时第二轮扫的是同一批，第 501 个永远搬不到")
    void backfillAdvancesPastTheFirstBatch() {
        // 一次只搬一个，逼出「有没有前进」这件事
        InventoryBackfillService.Report first = backfill.run(false, 1, null);
        assertThat(first.nextAfterId())
                .as("还没扫完就必须给出下一轮的游标 —— 没有它，下一轮又从第一行开始")
                .isNotNull();

        InventoryBackfillService.Report second = backfill.run(false, 1, first.nextAfterId());
        assertThat(second.scannedSkus()).as("第二轮应当扫到东西").isGreaterThan(0);
        assertThat(second.nextAfterId())
                .as("两轮的游标必须不同，相同就说明原地踏步")
                .isNotEqualTo(first.nextAfterId());
    }

    @Test
    @DisplayName("★★★ 还有没搬的时候 clean 必须是 false —— 它是闸门，不是「看过的那些没问题」")
    void pendingKeepsTheGateClosed() {
        // 只搬一个，剩下的都还没搬
        backfill.run(false, 1, null);
        InventoryBackfillService.Report diff = backfill.diffOnly(5000);

        assertThat(diff.pending())
                .as("没搬的必须出现在报告里；原来它既不算 moved 也不算 skipped，一个字都不出现")
                .isGreaterThan(0);
        assertThat(diff.clean())
                .as("还有 %d 个没搬就说「干净」，等于切换那天这些货全都卖不了", diff.pending())
                .isFalse();
    }

    @Test
    @DisplayName("★★★ 零库存 SKU 不算「待搬」—— 否则这道闸门永远红，等于没有闸门")
    void zeroStockSkuDoesNotKeepTheGateRedForever() {
        /*
         * 写路径自己的规则是「0 库存不落单」（几百个从没进过货的 SKU 会产生
         * 几百张「入 0 件」的期初单，对账上一点用都没有）。而只读对差原来一律
         * 把「没搬过」记成 pending —— 同一件事，两条路给了两个答案。
         *
         * 后果不是数字难看，是**恒红**：clean 要求 pending==0，而零库存是常态
         * （每个新建 SKU 在第一次入库前都是 0），于是「对差连续 N 天为零」
         * 这个 D2 判据永远不可能成立。2026-08-29 inv-recon 上线首跑就撞上了：
         * 209 个 SKU、差异 0，却因 3 个零库存 SKU 报 FAILED。
         *
         * held>0 仍然算待搬 —— 那说明有人占着货而进销存侧一无所知，
         * 切过去那部分会重新可售。所以这里额外造一个 qty=0/held=3 的，
         * 确认它没有被一起放行。
         */
        int seq = SEQ.incrementAndGet();
        String zeroSku = "SKU-ZERO-" + seq;
        String heldSku = "SKU-HELD-" + seq;

        PrdSku zero = new PrdSku();
        zero.setSkuNo(zeroSku);
        zero.setGoodsNo("G-ZERO-" + seq);
        zero.setEntityNo("E-ZERO-" + seq);
        zero.setMarket("CN");
        zero.setPrice(1000L);

        PrdSku held = new PrdSku();
        held.setSkuNo(heldSku);
        held.setGoodsNo("G-HELD-" + seq);
        held.setEntityNo("E-HELD-" + seq);
        held.setMarket("CN");
        held.setPrice(1000L);

        /*
         * **必须先建物料**：pending 有两条来路 —— 一条是「连物料都没有」
         * （那时 continue，不看库存），一条是 moveOne 里「有物料但没搬过」。
         * 生产上那 3 个零库存 SKU 是**有物料**的（209 个 SKU 对 209 条 item_ref），
         * 走的是第二条。测试里直接 insert 一个裸 SKU 会走第一条 —— 那验的是另一件事。
         */
        acl.upsertItem(zero.getEntityNo(), zeroSku, "零库存米", "5斤装", null, null, "BAG");
        acl.upsertItem(held.getEntityNo(), heldSku, "占货米", "5斤装", null, null, "BAG");

        int baseline = backfill.diffOnly(5000).pending();
        skuMapper.insert(zero);
        SkuBalanceFixture.seed(stockJdbc, zero.getSkuNo(), 0, 0);

        try {
            /*
             * **判据用「前后差值」，不用「大于零」。**
             * 只断言 pending>0 的话，没有修复时它同样成立（零库存那个也被算进去），
             * 那条断言证明不了任何事 —— 今晚已经在别处栽过一次同样的坑。
             */
            int withZeroOnly = backfill.diffOnly(5000).pending();
            assertThat(withZeroOnly)
                    .as("插入一个 qty=0/held=0 的 SKU 之后 pending 不该增加 —— "
                            + "增加就说明零库存被算成了待搬，闸门会永远红")
                    .isEqualTo(baseline);

            skuMapper.insert(held);
            SkuBalanceFixture.seed(stockJdbc, held.getSkuNo(), 0, 3);
            InventoryBackfillService.Report r = backfill.diffOnly(5000);

            assertThat(r.pending())
                    .as("qty=0/held=3 的必须算待搬 —— 有人占着货而进销存侧不知道，"
                            + "切过去那部分会重新可售")
                    .isEqualTo(withZeroOnly + 1);
            assertThat(r.diffs())
                    .as("零库存不是「差异」——两边都是 0")
                    .noneMatch(d -> zeroSku.equals(d.skuNo()));
        } finally {
            skuMapper.delete(Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, zeroSku));
            skuMapper.delete(Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, heldSku));
        }
    }

    @Test
    @DisplayName("★★ 日快照可重跑 —— 派生数据，删光重算结果逐字相同")
    void snapshotIsRepeatable() {
        Fixture f = fixture();
        inbound.postDirectly(purchase(f, 12), "老板");
        reservations.reserve(f.owner, "SO-" + f.seq, List.of(
                new ReservationService.Line(f.item, f.location, 5)), 900);
        reservations.commit(f.owner, "SO-" + f.seq, "SYSTEM");

        LocalDate today = LocalDate.now();
        int first = snapshots.buildFor(today);
        int second = snapshots.buildFor(today);

        assertThat(first).as("当天有变动就该有快照行").isGreaterThan(0);
        assertThat(second).as("重跑行数相同 —— 先删后插，不是往上叠").isEqualTo(first);
    }

    // ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("★★★ 进销存的事件有去处 —— SPI 一个实现都没有时，它们会永远堆着")
    void inventoryEventsReachThePlatformOutbox() {
        assertThat(sinks == null ? java.util.List.<InventoryEventSink>of() : sinks)
                .as("InventoryEventSink 一个实现都没有的话，InvOutboxDispatchJob **不标已发**，"
                        + "事件在 inv_outbox 里越堆越多 —— 那是有意的（比静默丢掉好），但不是去处")
                .isNotEmpty();

        Fixture f = fixture();
        long before = sysOutboxMapper.selectCount(Wrappers.<SysOutbox>lambdaQuery()
                .eq(SysOutbox::getAggregateId, f.owner));
        inbound.postDirectly(purchase(f, 5), "老板");

        // R10.3（ADR-067 决策 10）：内嵌部署由平台在库存提交后直接接手，不再落库存库的 inv_outbox
        assertThat(invOutboxMapper.selectCount(Wrappers.<InvOutbox>lambdaQuery()
                .eq(InvOutbox::getOwnerId, f.owner))).as("过账不再写 inv_outbox").isZero();
        long after = sysOutboxMapper.selectCount(Wrappers.<SysOutbox>lambdaQuery()
                .eq(SysOutbox::getAggregateId, f.owner));
        assertThat(after).as("事件要落进平台 outbox，与订单/售后走同一条投递链").isGreaterThan(before);

        SysOutbox row = sysOutboxMapper.selectList(Wrappers.<SysOutbox>lambdaQuery()
                .eq(SysOutbox::getAggregateId, f.owner)).get(0);
        assertThat(row.getEventType())
                .as("**要带域前缀** —— 平台的 eventType 是全局的，"
                        + "进销存的 POSTED 与订单的 POSTED 撞在一起，消费方分不出是谁的")
                .startsWith("INV_");
    }

    private record Fixture(int seq, String owner, String location, String item) {
    }

    /** 每个用例一套独立的业主/库位/物料 —— 用例之间不共享种子，避免「单独跑绿、全量跑红」。 */
    private Fixture fixture() {
        int seq = SEQ.incrementAndGet();
        String entityNo = "E-INV-" + seq;
        String owner = acl.ownerIdOf(entityNo);
        String location = acl.locationIdOf(entityNo, "S-INV-" + seq);
        String item = acl.upsertItem(entityNo, "SKU-INV-" + seq, "测试米", "5斤装",
                null, null, "BAG");
        return new Fixture(seq, owner, location, item);
    }

    private InboundService.Draft purchase(Fixture f, int qty) {
        return new InboundService.Draft(f.owner, f.location, InvEnums.InboundSource.PURCHASE,
                null, null, "老周粮油", LocalDateTime.now(), null,
                List.of(new InboundService.Line(f.item, qty, "BAG", 4200L)));
    }

    private int onHand(Fixture f) {
        return query.itemDetail(f.owner, f.item).onHand();
    }

    private int available(Fixture f) {
        return query.itemDetail(f.owner, f.item).available();
    }

    private int totalOf(String owner, String item) {
        return query.itemDetail(owner, item).onHand();
    }

    private int locationOnHand(String owner, String location, String item) {
        return query.balances(owner, location, "all", 1000).stream()
                .filter(balance -> item.equals(balance.itemId())).mapToInt(balance -> balance.onHand()).findFirst()
                .orElse(0);
    }
}
