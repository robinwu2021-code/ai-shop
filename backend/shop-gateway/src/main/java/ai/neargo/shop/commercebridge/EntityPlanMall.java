package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.common.SubjectKind;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.port.PaymentIntentCommand;

import tools.jackson.databind.JsonNode;

import java.util.*;

/** The mall half of the host-owned entity purchase, held by platstore. */
final class EntityPlanMall {
    /** {@code paymentIssued}: the payment attempt is already registered with the payment service. */
    record Order(String orderNo, String quoteNo, String entityNo, String storeNo, String stage,
            PaymentIntentCommand payment, boolean paymentIssued) {}

    private final PlatstoreCalls calls;
    private final ShopMallAuthority authority;

    EntityPlanMall(PlatstoreCalls calls, ShopMallAuthority authority) {
        this.calls = calls;
        this.authority = authority;
    }

    JsonNode query(String name, Object body) {
        return calls.query("entity-plan/" + name, body);
    }

    <T> T query(String name, Object body, Class<T> type) {
        return calls.read(query(name, body), type);
    }

    <T> T read(JsonNode value, Class<T> type) {
        return calls.read(value, type);
    }

    /** Null when the order never reached the mall. */
    Order find(String orderNo) {
        return query("order", Map.of("orderNo", orderNo), Order.class);
    }

    Order order(String orderNo) {
        var order = find(orderNo);
        if (order == null) throw new MallException("NOT_FOUND");
        return order;
    }

    <T> T run(Order order, String operation, Map<String, Object> command, Class<T> type) {
        var body = new HashMap<>(command);
        body.put("orderNo", order.orderNo());
        return run(order.entityNo(), order.storeNo(), null, operation, body, type);
    }

    /** With {@code actor} the mall acts for that person, otherwise for the host itself. */
    <T> T run(String entityNo, String storeNo, ActorContext actor, String operation, Map<String, Object> command,
            Class<T> type) {
        var points = new ArrayList<>(List.of("platstore:entity-plan:" + operation));
        var actions = new ArrayList<String>();
        String realm = "SERVICE", principal = "ai-shop";
        if (actor != null) {
            boolean operator = actor.subjectKind() == SubjectKind.OPERATOR;
            var capability = operator ? "commerce:mall:assisted:purchase" : "commerce:mall:purchase";
            if (!authority.authorize(actor, new StoreRef("MAIN", storeNo), capability).allowed())
                throw new MallException("FORBIDDEN");
            points.add(capability);
            actions = MallForwarder.identity(actor);
            principal = actor.principalNo();
            realm = operator ? "OPERATOR" : "MERCHANT";
        }
        var result = calls.read(calls.send(
                new PlatstoreMallClient.Caller(principal, realm, entityNo, storeNo, points, actions),
                "/internal/platform-mall/v1/stores/" + PlatstoreCalls.segment(storeNo) + "/entity-plan/" + operation,
                command, PlatstoreMallClient.COMMAND), type);
        if (result == null) throw new MallException("CHECK_UNAVAILABLE");
        return result;
    }
}
