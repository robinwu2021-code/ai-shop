package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.OpenCollectionPort;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Map;

/** L1：先吃后付的整桌，结账前先填统编、载具，付清后开的票用不用得上。 */
class FoodPostpayInvoiceBuyerNativeIT extends FoodInvoiceNativeSupport {
    /** 取消结帐前要去支付服务作废没收完的款；这里没有支付服务，也没有这样的款 */
    @MockitoBean OpenCollectionPort collections;

    @Override String payPolicy() { return "POSTPAY"; }

    @Test
    void buyerKeyedInBeforePaymentIsOnTheAutomaticInvoice() throws Exception {
        timing("ON_PAID");
        for (var buyer : BUYERS.entrySet()) {
            String bill = checkout(servedTable());
            remember(bill, buyer.getValue());
            payAndIssue(bill);
            assertThat(buyers(bill)).containsExactly(buyer.getKey());
        }
    }

    /** 订单模块的接口记一次就冻结，填错改不了；发票模块的接口付款前可以改，以最后一次为准 */
    @Test
    void onlyTheInvoiceModuleLetsAMistakeBeCorrected() throws Exception {
        timing("ON_PAID");
        String bill = checkout(servedTable());
        assertThat(fill(bill, typed(TAX_ID)).path("code").asInt()).isZero();
        assertThat(fill(bill, typed(CARRIER)).path("code").asInt()).isEqualTo(ErrorCode.INVOICE_DATA_FROZEN.code());
        remember(bill, CARRIER);
        payAndIssue(bill);
        assertThat(buyers(bill)).containsExactly("-|3J0002|/ABC+123|N");
    }

    /** 资料记在结帐单号上：取消结帐再结是一张新单，要重新填 */
    @Test
    void aNewBillAfterCancellingStartsWithoutTheBuyer() throws Exception {
        when(collections.voidOpen(any(), any(), any())).thenReturn(true);
        String check = servedTable(), cancelled = checkout(check);
        remember(cancelled, TAX_ID);
        host.post("/biz/store-orders/" + cancelled + "/cancel", Map.of("reason", "native add"), staff, host.key());
        assertThat(await("OPEN", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check))
                .isEqualTo("OPEN");
        String bill = checkout(check);
        assertThat(bill).isNotEqualTo(cancelled);
        assertThat(buyerSet(bill)).isFalse();
    }

    /** 正式库没有 ord_invoice_data_fill：订单模块的接口一调就错，发票模块的接口不受影响 */
    @Test
    void onlyTheInvoiceModuleWorksWithoutTheFillTable() throws Exception {
        timing("ON_PAID");
        String bill = checkout(servedTable());
        sql.execute("RENAME TABLE ord_invoice_data_fill TO ord_invoice_data_fill_hidden");
        try {
            assertThat(fill(bill, typed(TAX_ID)).path("code").asInt()).isNotZero();
            assertThat(buyerSet(bill)).isFalse();
            remember(bill, TAX_ID);
            payAndIssue(bill);
            assertThat(buyers(bill)).containsExactly("22099131|-|-|Y");
        } finally {
            sql.execute("RENAME TABLE ord_invoice_data_fill_hidden TO ord_invoice_data_fill");
        }
    }

    /** 开台、点两份、送厨、上齐 */
    private String servedTable() throws Exception {
        var seated = seat();
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        for (String dish : foodLines(batch)) cook(dish, batch);
        serve(batch, foodLines(batch).toArray(String[]::new));
        return seated.check();
    }

    private String checkout(String check) throws Exception {
        return host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), staff, host.key())
                .path("storeOrderNo").asString();
    }

    private void payAndIssue(String bill) throws Exception {
        payCash(bill, sql.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", Long.class,
                bill));
        autoIssue(bill);
    }
}
