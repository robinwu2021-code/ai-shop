package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.trade.CheckoutPort.CheckoutLineReq;
import ai.neargo.shop.spi.trade.CheckoutPort.CheckoutResult;
import ai.neargo.shop.spi.trade.CheckoutPort.OperationRef;
import ai.neargo.shop.spi.trade.CheckoutPort.SourceLookup;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.AcceptCounterReq;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.ConfirmManualReceipt;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterCheckoutQuote;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterConfirmation;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterCustomerRef;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.ManualMethod;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.PlaceCounterReq;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.PrepareCounterReq;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 订单改造 V4：美业柜台结帐建的门店订单走门店订单的通用收款（TDD-订单改造V4-美业结帐）。
 *
 * <p>只在原生 MySQL 上跑（{@code SHOP_TEST_DB=mysql}）：收款声明、检查约束、JSON 函数在 H2 上不成立。
 * 与 {@link ManualCounterPurchaseIT} 同一套柜台结帐，但不要求那边的「实际来源」打包目录。
 */
class BeautyCounterStoreOrderIT extends CheckoutFlowFixture {
    @Autowired ManualServiceAdmissionPort manual;
    @Autowired StoreOrderSettlementService storeOrderPayments;
    @Autowired OfflineRecordService storeOrderCash;
    @Autowired StoreTerminalPaymentService terminals;
    @Autowired StoreOrderRefundService refunds;
    String member;

    @BeforeEach
    void counterCustomer() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("MySQL");
        }
        jdbc.update(
                "INSERT INTO mch_qualification(qual_no,entity_no,qual_type,qual_name,qual_number,status,"
                        + "created_at,updated_at) VALUES (?,?,'BUSINESS_LICENSE','counter license',"
                        + "'FIXTURE','VALID',NOW(),NOW())",
                "license-" + sku, entity);
        member = "member-" + sku;
        String person = "person-" + sku;
        jdbc.update(
                "INSERT INTO usr_person(person_no,phone_hash,user_no,status,created_at,updated_at)"
                        + " VALUES (?,?,?,'ACTIVE',NOW(),NOW())",
                person, CheckoutDigests.hash(person), buyer);
        jdbc.update(
                "INSERT INTO mbr_member(member_no,entity_no,person_no,status,source,joined_at,"
                        + "created_at,updated_at) VALUES (?,?,?,'ACTIVE','MANUAL',?,NOW(),NOW())",
                member, entity, person, System.currentTimeMillis());
    }

    @Override
    protected <T> T asMerchant(Supplier<T> work) {
        return ManualServiceAdmissionIT.currentCashier(tokens, actor, work);
    }

    PrepareCounterReq counterRequest(String suffix, CounterCustomerRef customer) {
        return new PrepareCounterReq(new OperationRef("BEAUTY", "counter-" + suffix + '-' + sku),
                "prepare-" + suffix + '-' + sku, customer, 1, "a".repeat(64),
                List.of(new CheckoutLineReq("service-line", sku, 1)), null, Map.of(), null);
    }

    CounterCheckoutQuote prepare(PrepareCounterReq request) {
        return asMerchant(() -> manual.prepareCounter(scope, request));
    }

    CounterConfirmation accept(CounterCheckoutQuote quote) {
        return asMerchant(() -> manual.acceptCounter(scope, new AcceptCounterReq(
                quote.quote().operation(), "accept-" + quote.quote().operation().operationNo(),
                quote.quote().quoteNo(), quote.quote().quoteRevision(), quote.quote().quoteHash(),
                quote.party().identityRevision(), testClock.instant().truncatedTo(ChronoUnit.MILLIS),
                "MERCHANT_RECORDED_IN_PERSON")));
    }

    CheckoutResult place(CounterConfirmation confirmation) {
        return asMerchant(() -> manual.placeCounter(scope, new PlaceCounterReq(confirmation.operation(),
                confirmation.confirmationNo(), "place-" + confirmation.operation().operationNo())));
    }

    /**
     * 订单改造 V4：柜台结帐建的是门店订单（WAIT_PAY、pay_stage=NONE、不设付款期限），钱经门店订单的通用收款收齐
     * （这里出码收一部分、现金收其余整元），交易域自动记 STORE_ORDER 收款并转已付 / 履约中；
     * 提交后 STORE_ORDER_PAID 事件推进库存确认 → ADMITTED，美业拿到的来源就是已收。收过钱后人工确认收款不再收。
     */
    @Test
    void counterOrderIsPaidThroughStoreOrderCollection() throws Exception {
        var quote = prepare(counterRequest("store-order", new CounterCustomerRef("USER", member, null, null)));
        var created = place(accept(quote));
        var placed = jdbc.queryForMap(
                "SELECT g.status AS parent_status,g.pay_deadline_at AS deadline,s.status AS child_status,"
                        + "s.pay_stage AS stage,s.currency AS currency,s.caller AS caller"
                        + " FROM ord_pay_group g JOIN ord_store_order s ON s.pay_group_no=g.pay_group_no"
                        + " WHERE g.pay_group_no=?",
                created.orderNo());
        assertThat(placed).containsEntry("parent_status", "WAIT_PAY").containsEntry("child_status", "WAIT_PAY")
                .containsEntry("stage", "NONE").containsEntry("caller", "BEAUTY");
        // 币别按门店所属市场（测试主体没设市场，落到独立部署的默认市场 TWD），不再写死 CNY
        String currency = (String) placed.get("currency");
        assertThat(currency).isEqualTo("TWD");
        assertThat(quote.quote().currency()).isEqualTo(currency);
        assertThat(placed.get("deadline")).isNull();
        // 刷卡（终端收款）认这张单：原来只认门店零售单，美业柜台单回 NOT_FOUND
        assertThat(asMerchant(() -> terminals.list(
                new StoreTerminalPaymentService.Scope(entity, store, actor), created.subOrderNo()))).isEmpty();
        long due = quote.quote().dueMinor();
        assertThat(DataScopeContext.executeWithoutScope(() -> storeOrderPayments.attachCollection(
                new PaidCollection(
                        "PYO-V4-" + sku, store, created.subOrderNo(), currency, due - 100, "WX_NATIVE")))).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class,
                created.subOrderNo())).isEqualTo("WAIT_PAY");
        long revision = jdbc.queryForObject("SELECT version FROM ord_pay_group WHERE pay_group_no=?", Long.class,
                created.orderNo());
        assertThatThrownBy(() -> asMerchant(() -> manual.confirm(scope, new ConfirmManualReceipt(
                        quote.quote().operation(), "receipt-after-collection-" + sku, revision, ManualMethod.CASH,
                        due, currency, testClock.instant().truncatedTo(ChronoUnit.MILLIS), null))))
                .isInstanceOf(BizException.class);
        storeOrderCash.record(new OfflineRecordService.Scope(entity, store, actor),
                new OfflineRecordService.RecordCmd(
                        "cash-v4-" + sku, 100, currency, "CASH", created.subOrderNo(), null, null, null));
        var paid = jdbc.queryForMap(
                "SELECT g.status AS parent_status,g.receipt_provenance AS provenance,g.pay_channel AS channel,"
                        + "s.status AS child_status FROM ord_pay_group g JOIN ord_store_order s"
                        + " ON s.pay_group_no=g.pay_group_no WHERE g.pay_group_no=?",
                created.orderNo());
        assertThat(paid).containsEntry("parent_status", "PAID").containsEntry("provenance", "MANUAL_DECLARATION")
                .containsEntry("child_status", "FULFILLING");
        assertThat(paid.get("channel")).isNull();
        var declaration = jdbc.queryForMap(
                "SELECT method,declared_minor,currency,sub_order_no FROM ord_manual_service_admission"
                        + " WHERE order_no=?",
                created.orderNo());
        assertThat(declaration).containsEntry("method", "STORE_ORDER").containsEntry("currency", currency)
                .containsEntry("sub_order_no", created.subOrderNo());
        assertThat(((Number) declaration.get("declared_minor")).longValue()).isEqualTo(due);
        assertThat(jdbc.queryForList("SELECT event_type FROM sys_outbox WHERE aggregate_id IN (?,?)", String.class,
                created.orderNo(), created.subOrderNo())).doesNotContain("ORDER_PAID", "SUB_ORDER_PAID");
        String phase = null;
        for (int i = 0; i < 100; i++) {
            phase = jdbc.queryForObject("SELECT phase FROM ord_manual_service_admission WHERE order_no=?",
                    String.class, created.orderNo());
            if ("ADMITTED".equals(phase)) break;
            Thread.sleep(100);
        }
        assertThat(phase).as("STORE_ORDER_PAID 提交后推进库存确认").isEqualTo("ADMITTED");
        var source = asMerchant(() -> manual.source(scope,
                new SourceLookup(quote.quote().operation(), created.subOrderNo())));
        assertThat(source.admissionKind()).isEqualTo("MANUAL_OFFLINE");
        assertThat(source.lines()).hasSize(1);
        assertThat(source.declaration().method()).isEqualTo(ManualMethod.STORE_ORDER);
        assertThat(source.declaration().admissionState()).isEqualTo("ADMITTED");
    }

    /**
     * 订单领域 E4、A3：美业柜台单从门店订单退款。先退现金那笔 —— 美业仍是已收、来源版本不变（不打断已准备好的服务），
     * 来源上看得到已退；再退完 —— 门店订单 REFUNDED，那笔美业收款转 CANCELLED，库存还回去，来源仍能对上帐。
     */
    @Test
    void counterOrderRefundsAndTheReceiptIsReversed() throws Exception {
        var quote = prepare(counterRequest("refund", new CounterCustomerRef("USER", member, null, null)));
        int stockBefore = stock();
        var created = place(accept(quote));
        String no = created.subOrderNo();
        long due = quote.quote().dueMinor();
        DataScopeContext.executeWithoutScope(() -> storeOrderPayments.attachCollection(
                new PaidCollection("PYO-E4-" + sku, store, no, "TWD", due - 100, "WX_NATIVE")));
        storeOrderCash.record(new OfflineRecordService.Scope(entity, store, actor),
                new OfflineRecordService.RecordCmd("cash-e4-" + sku, 100, "TWD", "CASH", no, null, null, null));
        awaitPhase(no, "ADMITTED");
        var lookup = new SourceLookup(quote.quote().operation(), no);
        var before = asMerchant(() -> manual.source(scope, lookup));
        assertThat(before.refundedMinor()).isZero();

        // 正式库（n_trade V1）这一列可空，旧的测试建表脚本是 NOT NULL；现金腿没有支付单号
        jdbc.execute("ALTER TABLE ord_refund_obligation MODIFY payload_json MEDIUMTEXT NULL");
        var refundScope = new StoreOrderRefundService.Scope(entity, store, actor, true, true);
        var part = refunds.refund(refundScope,
                new StoreOrderRefundService.RefundCmd(no, 100L, "少做一项", "refund-part-" + sku));
        assertThat(part.legs()).singleElement().satisfies(leg -> assertThat(leg.kind()).isEqualTo("CASH"));
        assertThat(status(no)).isEqualTo("FULFILLING");
        var partly = asMerchant(() -> manual.source(scope, lookup));
        assertThat(partly.admissionState()).isEqualTo("ADMITTED");
        assertThat(partly.refundedMinor()).isEqualTo(100);
        assertThat(partly.manualObservationRevision()).isEqualTo(before.manualObservationRevision());
        assertThat(partly.manualObservationHash()).isEqualTo(before.manualObservationHash());

        DataScopeContext.executeWithoutScope(() -> storeOrderPayments.recordCollectionRefund(
                "PYO-E4-" + sku, "RF-E4-" + sku, due - 100, java.time.LocalDateTime.now(), actor));
        assertThat(status(no)).isEqualTo("REFUNDED");
        awaitPhase(no, "CANCELLED");
        var refunded = asMerchant(() -> manual.source(scope, lookup));
        assertThat(refunded.admissionState()).isEqualTo("CANCELLED");
        assertThat(refunded.refundedMinor()).isEqualTo(due);
        assertThat(refunded.declaration().declaredMinor()).isEqualTo(due);
        assertThat(refunded.lines()).isEmpty();
        assertThat(stock()).as("没做的服务，库存还回去").isEqualTo(stockBefore);
        assertThat(jdbc.queryForList("SELECT event_type FROM sys_outbox WHERE aggregate_id=?", String.class, no))
                .as("付清没发 SUB_ORDER_PAID，退款也不发对应的").doesNotContain("SUB_ORDER_REFUNDED");
    }

    private String status(String no) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class, no);
    }

    private int stock() {
        return jdbc.queryForObject("SELECT sellable_qty FROM prd_store_sku WHERE sku_no=? AND store_no=''", Integer.class, sku);
    }

    private void awaitPhase(String no, String expected) throws Exception {
        String phase = null;
        for (int i = 0; i < 100 && !expected.equals(phase); i++) {
            phase = jdbc.queryForObject("SELECT phase FROM ord_manual_service_admission WHERE sub_order_no=?",
                    String.class, no);
            if (!expected.equals(phase)) Thread.sleep(100);
        }
        assertThat(phase).isEqualTo(expected);
    }
}
