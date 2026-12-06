package ai.neargo.commerce.starter.http;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade;
import ai.neargo.commerce.api.fulfillment.*;
import ai.neargo.commerce.api.mall.*;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.*;

/** TW P0 K5 on the buyer mall routes: requestNo, 0-yuan settlement, single status, quote flags. */
class BuyerMallPlanOrderHttpTest {
    final StoreRef store = new StoreRef("tenant", "S");
    final ActorContext actor = new ActorContext("tenant", SubjectKind.ACCOUNT, "USR:1", "live");
    final List<String> calls = new ArrayList<>();
    final List<Object> commands = new ArrayList<>();
    long payable = 0;
    String[] axes = {"PAID", "COMPLETED"};
    boolean refreshFails;

    @SuppressWarnings("unchecked")
    <T> T proxy(Class<T> type, java.util.function.Function<java.lang.reflect.Method, Object> answer) {
        return (T) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class[] {type},
                (p, m, a) -> {
                    calls.add(m.getName());
                    if (a != null) commands.addAll(Arrays.asList(a));
                    return answer.apply(m);
                });
    }

    MockMvc mvc() {
        var money = new Money("TWD", payable);
        var mall = proxy(MallFacade.class, m -> switch (m.getName()) {
            case "quote" -> new QuoteView("Q1", store, money, new Money("TWD", 0), money,
                    List.of(new QuoteComponent("plan", ComponentKind.PLAN, money, money, new Money("TWD", 0), money, 365, 1)),
                    1, 1, Instant.ofEpochMilli(1000));
            case "placeOrder" -> new OrderView("MO1", store, OrderStatus.AWAITING_PAYMENT, money, List.of(), Instant.ofEpochMilli(1000));
            default -> throw new AssertionError(m);
        });
        var queries = proxy(MallQueryFacade.class, m -> new MallOrderDetailView(
                new MallOrderDetailView.Summary(
                        new OrderView("MO1", store, OrderStatus.COMPLETED, money, List.of(), Instant.ofEpochMilli(1000)),
                        axes[0], axes[1], "NONE"),
                null, null, List.of(), List.of(), List.of()));
        var payments = proxy(PaymentFacade.class, m -> {
            if (m.getName().equals("refresh") && refreshFails) throw new IllegalStateException("activation lost");
            return null;
        });
        var foundation = proxy(FoundationQueryFacade.class, m -> new FoundationQueryFacade.Subscription(
                "S", CommerceModel.STORE_V1, 1L, null, null, List.of(), 1000, null, false, null,
                "ACTIVE", true, "BASE", 1_830_000_000_000L));
        var context = new MallHttpContextPort() {
            public ActorContext operator(String c) { throw new AssertionError(); }
            public Buyer buyer(String no, String cap) { return new Buyer(actor, store); }
            public String payerReference(String c, String m) { throw new AssertionError(); }
        };
        var envelope = new MallHttpEnvelopePort() {
            public Object success(Object data) { return Map.of("code", 0, "data", data); }
            public Failure failure(String code) { return new Failure(400, Map.of("code", 10400, "msg", code)); }
        };
        return MockMvcBuilders.standaloneSetup(new CommerceBuyerMallHttpController(
                mall, queries, payments, null, foundation, context, envelope)).build();
    }

    JsonNode data(MockMvc mvc, org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return JsonMapper.builder().build().readTree(response.getContentAsString()).get("data");
    }

    @Test
    void zeroPlanQuoteSaysNoPaymentAndCarriesTheTerm() throws Exception {
        var quote = data(mvc(), post("/biz/stores/S/mall/quotes").contentType("application/json")
                .content("{\"lines\":[{\"skuVersionNo\":\"PLAN_BASE_0_1Y_TW:V1\",\"quantity\":1}],\"currency\":\"TWD\"}"));
        assertFalse(quote.get("paymentRequired").asBoolean());
        assertEquals(365, quote.get("periodDays").asInt());
        assertEquals("0", quote.at("/payable/minor").asString());
        payable = 9900;
        assertTrue(data(mvc(), post("/biz/stores/S/mall/quotes").contentType("application/json")
                .content("{\"lines\":[{\"skuVersionNo\":\"PLAN_BASE_1Y_TW:V1\",\"quantity\":1}],\"currency\":\"TWD\"}"))
                .get("paymentRequired").asBoolean());
    }

    @Test
    void requestNoPlacesSettlesZeroInternallyAndAnswersTheK5View() throws Exception {
        var order = data(mvc(), post("/biz/stores/S/mall/orders").contentType("application/json")
                .content("{\"quoteNo\":\"Q1\",\"requestNo\":\"R-1\"}"));
        assertEquals("R-1", commands.stream().filter(PlaceOrderCommand.class::isInstance)
                .map(c -> ((PlaceOrderCommand) c).idempotencyKey()).findFirst().orElseThrow());
        var start = commands.stream().filter(StartPaymentCommand.class::isInstance)
                .map(StartPaymentCommand.class::cast).findFirst().orElseThrow();
        assertEquals(List.of("INTERNAL", "ZERO", "MO1"), List.of(start.channel(), start.payMethod(), start.orderNo()));
        assertTrue(calls.indexOf("startPayment") < calls.indexOf("refresh"));
        assertEquals("MO1", order.get("orderNo").asString());
        assertEquals("COMPLETED", order.get("status").asString());
        assertEquals("PAID", order.get("payment").asString());
        assertEquals("COMPLETED", order.get("fulfillment").asString());
        assertEquals("ACTIVE", order.at("/subscription/status").asString());
        assertTrue(order.at("/subscription/planConfirmed").asBoolean());
        assertEquals(1_830_000_000_000L, order.at("/subscription/periodEnd").asLong());
    }

    @Test
    void failedRefreshStillAnswersFulfillingForTheAppToPoll() throws Exception {
        refreshFails = true;
        axes = new String[] {"PAID", "PENDING"};
        var order = data(mvc(), post("/biz/stores/S/mall/orders").contentType("application/json")
                .content("{\"quoteNo\":\"Q1\",\"requestNo\":\"R-1\"}"));
        assertEquals("FULFILLING", order.get("status").asString());
        assertEquals("FULFILLING", data(mvc(), get("/biz/stores/S/mall/orders").param("orderNo", "MO1"))
                .get("status").asString());
    }

    @Test
    void pollingAStuckZeroOrderRetriesItsFulfilment() throws Exception {
        axes = new String[] {"PAID", "PENDING"};
        data(mvc(), get("/biz/stores/S/mall/orders").param("orderNo", "MO1"));
        assertEquals(1, calls.stream().filter("refresh"::equals).count(), calls.toString());

        calls.clear();
        axes = new String[] {"PAID", "COMPLETED"};
        data(mvc(), get("/biz/stores/S/mall/orders").param("orderNo", "MO1"));
        assertFalse(calls.contains("refresh"), "finished order: no retry");

        calls.clear();
        payable = 9900;
        axes = new String[] {"PAID", "PENDING"};
        data(mvc(), get("/biz/stores/S/mall/orders").param("orderNo", "MO1"));
        assertFalse(calls.contains("refresh"), "paid order waits for its payment callback");
    }

    @Test
    void paidPlansAndLegacyCallersKeepTheirShape() throws Exception {
        payable = 9900;
        var legacy = data(mvc(), post("/biz/stores/S/mall/orders").contentType("application/json")
                .content("{\"quoteNo\":\"Q1\",\"idempotencyKey\":\"K-1\"}"));
        assertFalse(calls.contains("startPayment"), "money is due: no internal settlement");
        assertEquals("AWAITING_PAYMENT", legacy.get("status").asString());
        assertTrue(legacy.has("components"), "OrderView unchanged without requestNo");
        assertEquals(400, mvc().perform(post("/biz/stores/S/mall/orders").contentType("application/json")
                .content("{\"quoteNo\":\"Q1\",\"requestNo\":\"R-1\",\"idempotencyKey\":\"other\"}"))
                .andReturn().getResponse().getStatus());
    }
}
