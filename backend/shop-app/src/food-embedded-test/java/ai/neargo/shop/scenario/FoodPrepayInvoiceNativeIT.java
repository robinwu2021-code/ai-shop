package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 先付单的开票资料与后付结帐单一致（X47）：付清就能开票，不用逐张补；自动开票看同一个门店开票时机；退菜后能折让。
 * 结账前先填的统编、载具会不会用在票上（L1）。发票走本地桩供应商，不出网。
 */
class FoodPrepayInvoiceNativeIT extends FoodInvoiceNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    /** 同样两道菜：先付外带、先付堂食、后付外带的结帐单，开出来的票一样 */
    @Test
    void prepaidOrdersFreezeTheSameInvoiceFactsAsTheBill() throws Exception {
        timing("MANUAL");
        var bill = billed(staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "POSTPAY",
                "partyName", "李先生")));
        var facts = facts(bill);
        assertThat(facts).allSatisfy(f -> assertThat(f).startsWith("SKU|STANDARD|GOODS|").doesNotEndWith("|"));

        var pickup = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"));
        var dineIn = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        for (var placed : List.of(pickup, dineIn)) {
            String order = placed.path("subOrderNo").asString();
            payCash(order, placed.path("amountMinor").asLong());
            assertThat(facts(order)).isEqualTo(facts);
            assertThat(readiness(order)).isEqualTo("READY");
            assertThat(cashier(order)).isEqualTo(cashier(bill)).isEqualTo("小陈");
            assertThat(taxed(order)).isEqualTo(taxed(bill));
            var invoice = issue(order);
            assertThat(invoice.path("totalMinor").asLong()).isEqualTo(placed.path("amountMinor").asLong());
            assertThat(readiness(order)).isEqualTo("ISSUED");
        }
    }

    /** 套餐里的菜和加料各自成行，课税别跟着主菜；整份免税时两条路都开成免税 */
    @Test
    void addOnsAndSetDishesAreTaxedWithTheirMainDish() throws Exception {
        timing("MANUAL");
        long before = sql.queryForObject("SELECT MAX(id) FROM prd_sku", Long.class);
        var dish = new FoodComplexDishNativeScenario(host).bundleWithCombo();
        sql.update("UPDATE prd_sku SET tax_class='EXEMPT' WHERE id>?", before);
        String bill = billed(place(dish, Map.of("payMode", "POSTPAY", "partyName", "李先生")));
        var placed = place(dish, Map.of("partyName", "王小姐"));
        String order = placed.path("subOrderNo").asString();
        payCash(order, placed.path("amountMinor").asLong());

        assertThat(readiness(order)).isEqualTo("READY");
        assertThat(taxed(order)).isEqualTo(taxed(bill)).containsOnlyKeys(InvoiceSourcePort.Line.EXEMPT);
        assertThat(issue(order).path("totalMinor").asLong()).isEqualTo(placed.path("amountMinor").asLong());
    }

    /** 商品是「不在课税范围」的取门店默认，与结帐单一致 */
    @Test
    void dishOutOfScopeTakesTheStoreDefault() throws Exception {
        timing("MANUAL");
        sql.update("UPDATE prd_sku SET tax_class='OUT_OF_SCOPE' WHERE sku_no=? AND market='TW'", menu.skuNo());
        try {
            var bill = billed(staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "POSTPAY",
                    "partyName", "李先生")));
            var order = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"))
                    .path("subOrderNo").asString();
            assertThat(facts(order)).isEqualTo(facts(bill))
                    .allSatisfy(f -> assertThat(f).startsWith("SKU|STANDARD|STORE_DEFAULT|"));
        } finally {
            sql.update("UPDATE prd_sku SET tax_class='STANDARD' WHERE sku_no=? AND market='TW'", menu.skuNo());
        }
    }

    /** 门店设了付清就开：先付堂食自动开一张，事件重投、再手动开都还是那一张；退一道菜自动折让 */
    @Test
    void paidOrderIsInvoicedOnceAndAReturnedDishBecomesAnAllowance() throws Exception {
        timing("ON_PAID");
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        payCash(order, placed.path("amountMinor").asLong());
        host.deliver(event(order, "ORDER_PAID"), "invoice-auto-issue");
        assertThat(invoices(order)).hasSize(1);
        String invoice = invoices(order).getFirst();
        assertThat(issue(order).path("invoiceNo").asString()).isEqualTo(invoice);
        assertThat(invoices(order)).hasSize(1);

        acceptPaid(batch, order);
        var refund = stopAndReturn(batch, foodLines(batch).getLast()).path("refund");
        assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        host.deliver(event(order, "SUB_ORDER_REFUNDED"), "invoice-refund-adjust");
        assertThat(invoiceSql().queryForList("SELECT amount_minor FROM ivc_allowance WHERE invoice_no=?",
                Long.class, invoice))
                .containsExactly(refund.path("amountMinor").asLong());
    }

    /** X57：退掉一道菜之后才开票，开的是净收；那笔退款晚到的事件不再折让。先付堂食、后付外带的结帐单都一样 */
    @Test
    void invoiceAfterAReturnedDishIsForWhatIsLeft() throws Exception {
        timing("MANUAL");
        for (var way : List.of("PREPAY", "POSTPAY")) {
            boolean prepay = "PREPAY".equals(way);
            var placed = prepay ? staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                    "tableNo", host.table(staff).path("tableNo").asString()))
                    : staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", way, "partyName", "李先生"));
            String batch = placed.path("batchNo").asString();
            String order = prepay ? placed.path("subOrderNo").asString() : billed(placed);
            if (prepay) {
                payCash(order, placed.path("amountMinor").asLong());
                acceptPaid(batch, order);
            }
            long paid = sql.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class,
                    order);
            var refund = stopAndReturn(batch, foodLines(batch).getLast()).path("refund");
            assertThat(refund.path("status").asString()).as(way + refund).isEqualTo("SUCCEEDED");
            long back = refund.path("amountMinor").asLong();
            assertThat(back).isPositive().isLessThan(paid);

            assertThat(readiness(order)).as(way).isEqualTo("READY");
            var invoice = issue(order);
            assertThat(invoice.path("totalMinor").asLong()).as(way).isEqualTo(paid - back);
            assertThat(invoiceSql().queryForObject("SELECT amount_minor FROM ivc_invoice_line WHERE invoice_no=?"
                    + " AND source_line_ref='REFUND'", Long.class, invoice.path("invoiceNo").asString()))
                    .as(way).isEqualTo(-back);
            host.deliver(event(order, "SUB_ORDER_REFUNDED"), "invoice-refund-adjust");
            assertThat(invoiceSql().queryForObject("SELECT COUNT(*) FROM ivc_allowance WHERE invoice_no=?", Long.class,
                    invoice.path("invoiceNo").asString())).as(way).isZero();
        }
    }

    @Test
    void takeawayPaidUpFrontIsInvoicedAutomatically() throws Exception {
        timing("ON_PAID");
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"));
        String order = placed.path("subOrderNo").asString();
        payCash(order, placed.path("amountMinor").asLong());
        host.deliver(event(order, "ORDER_PAID"), "invoice-auto-issue");
        assertThat(invoices(order)).hasSize(1);
    }

    /** 后付外带自动开票只开结帐单那一张，点菜单不再开 */
    @Test
    void postpaidTakeawayIsInvoicedByItsBillOnly() throws Exception {
        timing("ON_PAID");
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "POSTPAY",
                "partyName", "李先生"));
        String bill = billed(placed), order = placed.path("subOrderNo").asString();
        host.deliver(event(bill, "ORDER_PAID"), "invoice-auto-issue");
        assertThat(invoices(bill)).hasSize(1);
        assertThat(await("PAID", "SELECT pay_state FROM ord_store_order WHERE store_order_no=?", order))
                .isEqualTo("PAID");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_outbox WHERE event_type='ORDER_PAID'"
                + " AND aggregate_id=?", Long.class, placed.path("orderNo").asString())).isZero();
        assertThat(invoices(order)).isEmpty();
    }

    /** L1：付款前记下统编或载具，付清自动开的票就用它；先付单、后付外带的结帐单都一样 */
    @Test
    void buyerKeyedInBeforePaymentIsOnTheAutomaticInvoice() throws Exception {
        timing("ON_PAID");
        for (var way : List.of("PREPAY", "POSTPAY")) {
            for (var buyer : BUYERS.entrySet()) {
                var due = unpaidPickup(way);
                remember(due.order(), buyer.getValue());
                assertThat(buyerSet(due.order())).isTrue();
                payCash(due.order(), due.amount());
                autoIssue(due.order());
                assertThat(buyers(due.order())).as(way).containsExactly(buyer.getKey());
            }
        }
    }

    /** L1：手动开票的店，付清后不会自己开；开票请求要自己带买受人，不带就开成一般消费者，之前记下的不会用上 */
    @Test
    void manualIssueOnlyUsesTheBuyerInTheRequest() throws Exception {
        timing("MANUAL");
        for (var way : List.of("PREPAY", "POSTPAY")) {
            var due = unpaidPickup(way);
            remember(due.order(), TAX_ID);
            payCash(due.order(), due.amount());
            autoIssue(due.order());
            assertThat(buyers(due.order())).as(way).isEmpty();
            issue(due.order());
            assertThat(buyers(due.order())).as(way).containsExactly("-|-|-|Y");

            var other = unpaidPickup(way);
            payCash(other.order(), other.amount());
            host.post("/biz/invoices", Map.of("sourceType", "SUB_ORDER", "sourceNo", other.order(), "buyer", TAX_ID),
                    staff, host.key());
            assertThat(buyers(other.order())).as(way).containsExactly("22099131|-|-|Y");
        }
    }

    /** L1：订单模块的补资料接口只认结帐单、零售单，先付单找不到 */
    @Test
    void invoiceDataUpdateKnowsTheBillButNotThePrepaidOrder() throws Exception {
        timing("ON_PAID");
        var bill = unpaidPickup("POSTPAY");
        assertThat(fill(bill.order(), typed(TAX_ID)).path("code").asInt()).isZero();
        payCash(bill.order(), bill.amount());
        autoIssue(bill.order());
        assertThat(buyers(bill.order())).containsExactly("22099131|-|-|Y");

        var prepaid = unpaidPickup("PREPAY");
        assertThat(fill(prepaid.order(), typed(TAX_ID)).path("code").asInt())
                .isEqualTo(ErrorCode.NOT_FOUND.code());
        assertThat(buyerSet(prepaid.order())).isFalse();
    }

    private record Due(String order, long amount) { }

    /** 店员代下、还没收钱的外带单；后付的回结帐单 */
    private Due unpaidPickup(String way) throws Exception {
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", way, "partyName", "王小姐"));
        if ("PREPAY".equals(way))
            return new Due(placed.path("subOrderNo").asString(), placed.path("amountMinor").asLong());
        var settlement = settlement(placed);
        return new Due(settlement.path("storeOrderNo").asString(), settlement.path("dueMinor").asLong());
    }

    /** 后付外带结帐、收现金，回结帐单号 */
    private String billed(JsonNode placed) throws Exception {
        var settlement = settlement(placed);
        String bill = settlement.path("storeOrderNo").asString();
        payCash(bill, settlement.path("dueMinor").asLong());
        return bill;
    }

    private JsonNode settlement(JsonNode placed) throws Exception {
        String batch = placed.path("batchNo").asString();
        return host.post("/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                batchVersion(batch)), staff, host.key());
    }

    private JsonNode place(FoodComplexDishNativeScenario.Dish dish, Map<String, Object> place) throws Exception {
        var cart = host.post("/biz/x/food/cart/create", Map.of("storeNo", STORE, "orderSource", "POS",
                "fulfillment", "PICKUP"), staff, host.key()).path("cart");
        String cartNo = cart.path("cartNo").asString();
        host.post("/biz/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sourceLineRef", "COMPLEX",
                "version", cart.path("version").asLong(), "line", new HashMap<>(dish.line())), staff, host.key());
        host.pricingConfiguration();
        host.awaitCapabilityWindow();
        return submit(cartNo, place);
    }

    private List<String> facts(String order) {
        return sql.queryForList("SELECT CONCAT_WS('|',COALESCE(line_kind,'-'),COALESCE(tax_class,'-'),"
                + "COALESCE(invoice_data_source,'-'),amount,COALESCE(invoice_name,'')) FROM ord_item"
                + " WHERE store_order_no=? ORDER BY id", String.class, order);
    }

    /** 订单详情里收银员的姓名（X48），与逐笔收款的同一个 */
    private String cashier(String order) throws Exception {
        var full = host.ok("GET", "/biz/order/" + order + "/full", null, staff);
        var name = full.path("payments").path(0).path("confirmedByName").asString();
        assertThat(name).isEqualTo(full.path("receipts").path(0).path("operatorName").asString());
        return name;
    }

    /** 课税别 → 要开的金额 */
    private Map<String, Long> taxed(String order) {
        var port = context.getBeansOfType(InvoiceSourcePort.class).values().stream()
                .filter(p -> p.sourceTypes().contains("SUB_ORDER")).findFirst().orElseThrow();
        var out = new TreeMap<String, Long>();
        for (var line : port.load(new InvoicePort.Scope("MAIN", "M0001", STORE, "T"), "SUB_ORDER", order).lines())
            out.merge(line.taxType(), line.amountMinor(), Long::sum);
        return out;
    }
}
