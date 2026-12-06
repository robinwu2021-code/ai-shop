package ai.neargo.commerce.starter.http;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.fulfillment.*;
import ai.neargo.commerce.api.mall.*;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.*;

/** TW P0 O2: ops「重试履约」re-runs recovery for one order, after the order read authorises it. */
class OpsMallRecoverHttpTest {
    private final ActorContext actor = new ActorContext("MAIN", SubjectKind.OPERATOR, "ops", "live");
    private final List<String> calls = new ArrayList<>();

    @SuppressWarnings("unchecked")
    private <T> T proxy(Class<T> type, String name) {
        return (T) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class[] {type}, (p, m, a) -> {
            if (m.isDefault()) return java.lang.reflect.InvocationHandler.invokeDefault(p, m, a);
            calls.add(name + "." + m.getName() + ":" + (a == null ? "" : Arrays.toString(a)));
            return null;
        });
    }

    private final MallHttpContextPort context = new MallHttpContextPort() {
        public ActorContext operator(String cap) { assertEquals("commerce:mall:order:read", cap); return actor; }
        public Buyer buyer(String s, String c) { throw new AssertionError(); }
        public String payerReference(String c, String m) { throw new AssertionError(); }
    };

    private final MallHttpEnvelopePort envelope = new MallHttpEnvelopePort() {
        public Object success(Object data) { var m = new HashMap<String, Object>(); m.put("code", 0); m.put("data", data); return m; }
        public Failure failure(String code) { return new Failure(400, Map.of("msg", code)); }
    };

    @Test
    void recoverRefreshesTheOneOrderAfterReadingIt() throws Exception {
        var controller = new CommerceOpsMallHttpController(proxy(MallQueryFacade.class, "q"), null, context, envelope)
                .payments(proxy(PaymentFacade.class, "pay"));
        var res = MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post("/ops/biz-mall/orders/order.1/recover?storeNo=S")).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        assertEquals(3, calls.size(), calls.toString());
        assertTrue(calls.get(0).startsWith("q.order:"));
        assertTrue(calls.get(1).startsWith("pay.recover:"), calls.get(1));
        assertTrue(calls.get(1).contains(new FulfillmentQuery("MAIN", "order.1").toString()));
        assertTrue(calls.get(2).startsWith("q.order:"));
    }

    @Test
    void recoverWithoutPaymentsIsRefused() throws Exception {
        var controller = new CommerceOpsMallHttpController(proxy(MallQueryFacade.class, "q"), null, context, envelope);
        var res = MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post("/ops/biz-mall/orders/order.1/recover?storeNo=S")).andReturn().getResponse();
        assertNotEquals(200, res.getStatus());
        assertTrue(res.getContentAsString().contains("PAYMENT_UNAVAILABLE"), res.getContentAsString());
    }
}
