package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.BizLink;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkRow;
import ai.neargo.shop.pay.biz.PayBizFacade.BizReceipts;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PortResult;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

/** 服务员取消还没收钱的后付结帐（TDD-餐饮服务员取消结帐）。收款码由真零售出、真零售作废，假的只有支付服务的接口 */
@TestPropertySource(properties = "shop.food.takeaway-postpay-enabled=true")
class FoodStaffCancelCheckoutNativeIT extends FoodPayFlowNativeSupport {
    private static final String CANCEL = "/biz/x/food/settlement/cancel";

    @MockitoBean PayBizInternalApi pay;
    /** 支付服务那边的收款单：单号 → 门店订单、状态 */
    private final Map<String, String[]> links = new LinkedHashMap<>();
    /** 渠道一直没说清楚这笔付没付 */
    private boolean unclear;

    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void collectWithCodes() {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        when(pay.collect(anyString(), any())).thenAnswer(call -> {
            PayBizInternalApi.CollectReq request = call.getArgument(1);
            String no = "PL" + host.key().replace("-", "").substring(0, 16);
            links.put(no, new String[] {request.bizNo(), "PENDING", null});
            return PortResult.ok(new CollectView(no, "T" + no,
                    Instant.now().plus(Duration.ofMinutes(15)).toEpochMilli(), "https://pay.example/" + no, request.amountMinor(), "TWD", null, "native"));
        });
        when(pay.receipts(anyString(), anyString(), anyString())).thenAnswer(call -> PortResult.ok(new BizReceipts(
                links.entrySet().stream().filter(l -> l.getValue()[0].equals(call.getArgument(2)))
                        .map(l -> new BizLink(l.getKey(), l.getValue()[1], "TWD", 1, 0, 0, null, null)).toList(),
                List.of())));
        when(pay.voidLink(eq(STORE), anyString(), any())).thenAnswer(call -> {
            String no = call.getArgument(1);
            PayBizInternalApi.VoidLinkReq request = call.getArgument(2);
            if (!unclear) {
                links.get(no)[1] = "VOIDED";
                links.get(no)[2] = request.operatorNo();
            }
            return PortResult.ok(new LinkRow(no, 1, "TWD", null, links.get(no)[1], null, null, null, null, null, null));
        });
    }

    /** 出过码：服务员取消，码作废、桌台回到用餐中；加菜再结，旧单不能再出码，钱只收在新单上 */
    @Test
    void aWaiterCancelsAfterShowingACodeAndTheOldCodeIsDead() throws Exception {
        var waiter = waiter();
        String check = seat().check();
        toKitchen(order(check));
        var first = checkout(check, waiter);
        String code = code(first, waiter);

        assertThat(host.request("POST", "/biz/store-orders/" + first.path("storeOrderNo").asString() + "/cancel",
                Map.of("reason", "加菜"), waiter.token(), host.key()).path("code").asInt())
                .as("零售的取消不放开给服务员").isEqualTo(ErrorCode.BIZ_ROLE_FORBIDDEN.code());
        assertThat(cancel(first, waiter).path("data").path("status").asString()).isEqualTo("CANCELLED");
        assertThat(links.get(code)[1]).as("顾客手上的旧码付不了").isEqualTo("VOIDED");
        assertThat(links.get(code)[2]).as("支付服务记的是谁").isEqualTo(waiter.no());
        assertThat(checkStatus(check)).isEqualTo("OPEN");
        assertThat(sql.queryForObject("SELECT cancel_reason FROM ord_store_order WHERE store_order_no=?", String.class,
                first.path("storeOrderNo").asString())).isEqualTo("加菜");
        assertThat(cancel(first, waiter).path("data").path("status").asString()).as("重送").isEqualTo("CANCELLED");
        assertThat(collect(first, waiter).path("code").asInt()).as("取消的单不能再出码")
                .isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID.code());

        toKitchen(order(check));
        var second = checkout(check, waiter);
        assertThat(second.path("dueMinor").asLong()).isEqualTo(2 * first.path("dueMinor").asLong());
        collect(second.path("storeOrderNo").asString(), second.path("dueMinor").asLong());
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check))
                .isEqualTo("CLOSED");
    }

    /** 付款结果还不明的、收过一笔的都取消不了，桌台、收款都不动 */
    @Test
    void unclearOrCollectedCheckoutsStay() throws Exception {
        var waiter = waiter();
        String check = seat().check();
        toKitchen(order(check));
        var bill = checkout(check, waiter);
        code(bill, waiter);
        unclear = true;
        assertThat(cancel(bill, waiter).path("code").asInt())
                .isEqualTo(ErrorCode.STORE_ORDER_COLLECTION_PENDING.code());
        assertThat(checkStatus(check)).isEqualTo("SETTLING");

        unclear = false;
        String order = bill.path("storeOrderNo").asString();
        collect(order, 1000);
        assertThat(cancel(bill, waiter).path("code").asInt()).isEqualTo(ErrorCode.STORE_ORDER_STATE_INVALID.code());
        assertThat(storeOrderStatus(order)).isEqualTo("WAIT_PAY");
        assertThat(checkStatus(check)).isEqualTo("SETTLING");
        collectedOnce(order, 1000);
    }

    /** 后付外带：取消后厨房照做，能再结 */
    @Test
    void aTakeawayCheckoutIsCancelledWithoutStoppingTheKitchen() throws Exception {
        var waiter = waiter();
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"))
                .path("batchNo").asString();
        toKitchen(batch);
        long dishes = dishesInKitchen(batch);
        var first = takeaway(batch, waiter);
        code(first, waiter);
        assertThat(cancel(first, waiter).path("data").path("status").asString()).isEqualTo("CANCELLED");
        assertThat(dishesInKitchen(batch)).isEqualTo(dishes).isPositive();
        var second = takeaway(batch, waiter);
        assertThat(second.path("storeOrderNo").asString()).isNotEqualTo(first.path("storeOrderNo").asString());
        collect(second.path("storeOrderNo").asString(), second.path("dueMinor").asLong());
        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?",
                second.path("settlementNo").asString())).isEqualTo("SETTLED");
    }

    /** 权限同 FNB_WAITER 模板里与点单、收款有关的几项 */
    private Colleague waiter() throws Exception {
        return colleague(role("biz:order:view", "biz:verify", "biz:receive", "mch:pay:collect"), STORE);
    }

    private String order(String check) throws Exception {
        return staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo())).path("batchNo").asString();
    }

    private JsonNode checkout(String check, Colleague who) throws Exception {
        return host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), who.token(), host.key());
    }

    private JsonNode takeaway(String batch, Colleague who) throws Exception {
        return host.post("/biz/x/food/batch/settlement/create", Map.of("batchNo", batch,
                "version", batchVersion(batch)), who.token(), host.key());
    }

    private JsonNode collect(JsonNode bill, Colleague who) throws Exception {
        return host.request("POST", "/biz/store-orders/collections", Map.of("storeOrderNo",
                bill.path("storeOrderNo").asString(), "presentAs", "QR", "requestKey", host.key()),
                who.token(), host.key());
    }

    private String code(JsonNode bill, Colleague who) throws Exception {
        var shown = collect(bill, who);
        assertThat(shown.path("code").asInt()).as(shown.toString()).isZero();
        String no = shown.path("data").path("payOrderNo").asString();
        assertThat(links.get(no)[1]).isEqualTo("PENDING");
        return no;
    }

    private JsonNode cancel(JsonNode bill, Colleague who) throws Exception {
        return host.request("POST", CANCEL, Map.of("settlementNo", bill.path("settlementNo").asString(), "version",
                bill.path("version").asLong(), "reason", "加菜"), who.token(), host.key());
    }

    private String checkStatus(String check) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", String.class, check);
    }
}
