package ai.neargo.shop.commerce.channel.uber;

import static ai.neargo.shop.commerce.channel.uber.UberOrderReader.text;

import ai.neargo.shop.commerce.policy.CommerceValidation;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.commerce.ChannelOrderCancellationGateway;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.BooleanNode;

import java.util.Map;
import java.util.Set;

/** An application token can reach multiple stores, so bind every operation to an original V2 read. */
final class UberOrders implements ChannelOrderCancellationGateway {
    private static final String SCOPE = "eats.order";
    private static final Set<String> CANCEL_REASONS = Set.of("OUT_OF_ITEMS", "KITCHEN_CLOSED",
            "CUSTOMER_CALLED_TO_CANCEL", "RESTAURANT_TOO_BUSY", "CANNOT_COMPLETE_CUSTOMER_NOTE", "OTHER");
    private final String profile;
    private final UberApi api;
    private final UberOrderReader reader;

    UberOrders(String profile, UberApi api, ObjectMapper json) {
        this(profile, api, json, null);
    }

    UberOrders(String profile, UberApi api, ObjectMapper json, UberOrderPaymentEvidence evidence) {
        this.profile = profile;
        this.api = api;
        this.reader = new UberOrderReader(json, evidence);
    }

    @Override
    public String profileNo() {
        return profile;
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.ORDER);
    }

    @Override
    public boolean supportsDecision(Fulfillment fulfillment, Action action) {
        return fulfillment == Fulfillment.INSTANT_DELIVERY && action != null;
    }

    private JsonNode fetch(Query q) {
        return fetch(q, false);
    }

    private JsonNode fetch(Query q, boolean beforeWrite) {
        CommerceValidation.text(q.authorizationNo(), 64);
        CommerceValidation.text(q.credentialRef(), 128);
        var store = UberApi.requireUuid(q.externalStoreRef());
        var order = UberApi.requireUuid(q.externalOrderRef());
        if (!profile.equals(q.profileNo()) || !store.equals(q.externalAccountRef())) {
            throw new IllegalArgumentException("Uber order scope mismatch");
        }
        var response = read("/v2/eats/order/" + order, SCOPE, beforeWrite);
        var data = response.body();
        if (response.status() != 200 || data == null || !order.equals(text(data, "id"))
                || !store.equals(text(data.path("store"), "id")) || !"UBER_EATS".equals(text(data, "brand"))
                || !"DELIVERY_BY_UBER".equals(text(data, "type"))) {
            throw new IllegalStateException("Missing or mismatched Uber order");
        }
        if (data.hasNonNull("order_manager_client_id")
                && !text(data, "order_manager_client_id").equals(api.managerClientId())) {
            throw new IllegalStateException("Uber order manager mismatch");
        }
        if (beforeWrite && !data.hasNonNull("order_manager_client_id")) {
            var pos = read("/v1/eats/stores/" + store + "/pos_data", "eats.store", true);
            var info = pos.body();
            if (pos.status() != 200 || info == null || !store.equals(text(info, "store_id"))
                    || !BooleanNode.TRUE.equals(info.path("integration_enabled"))
                    || !text(info, "order_manager_client_id").equals(api.managerClientId())
                    || info.hasNonNull("is_order_manager_pending")
                            && !BooleanNode.FALSE.equals(info.path("is_order_manager_pending"))) {
                throw new IllegalStateException("Missing Uber order manager proof");
            }
        }
        return data;
    }

    /** One extra GET is safe before the first POST. All uncertain POSTs remain query-only. */
    private UberApi.Response read(String path, String scope, boolean beforeWrite) {
        try {
            var result = api.request("GET", path, scope, null);
            if (!beforeWrite || result.status() < 500) return result;
        } catch (UberApi.TransportFailure unavailable) {
            if (!beforeWrite) throw unavailable;
        }
        return api.request("GET", path, scope, null);
    }

    @Override
    public Snapshot readOrder(Query query) {
        var order = fetch(query);
        return reader.snapshot(query, order, text(order, "current_state"));
    }

    private boolean matchesOriginal(Decision decision, JsonNode order) {
        // Rebuild only the frozen CREATED hash. A later platform state is never persisted as CREATED.
        return "CREATED".equals(decision.revisionRef())
                && decision.documentHash().equals(reader.snapshot(decision.scope(), order, "CREATED").documentHash());
    }

    @Override
    public DecisionResult decide(Decision decision) {
        CommerceValidation.text(decision.operationNo(), 64);
        var q = decision.scope();
        var action = decision.action();
        var body = switch (action) {
            case ACCEPT -> Map.of("reason", "Accepted by POS", "external_reference_id", decision.operationNo());
            case REJECT -> denial(decision);
        };
        String endpoint = action == Action.ACCEPT ? "accept_pos_order" : "deny_pos_order";
        try {
            var order = fetch(q, true);
            if (!"CREATED".equals(text(order, "current_state")) || !matchesOriginal(decision, order)) {
                return result(decision, DecisionStatus.UNKNOWN, null);
            }
            var response = post(q, endpoint, body);
            var status = status(response.status(), 204);
            return result(decision, status, endpoint + ":" + response.status());
        } catch (RuntimeException uncertain) {
            // The write may have reached Uber. Recovery must not post a second time.
            return result(decision, DecisionStatus.UNKNOWN, null);
        }
    }

    private static Map<String, Object> denial(Decision decision) {
        CommerceValidation.text(decision.reason(), 256);
        String code = switch (decision.reasonCode()) {
            case "OUT_OF_STOCK", "UNAVAILABLE" -> "ITEM_AVAILABILITY";
            case "STORE_CLOSED" -> "STORE_CLOSED";
            case "PREPARATION_CAPACITY" -> "CAPACITY";
            case "INVALID_ORDER", "OTHER" -> "OTHER";
            default -> throw new IllegalArgumentException("Unsupported Uber denial reason");
        };
        return Map.of("reason", Map.of("code", code, "explanation", decision.reason()));
    }

    @Override
    public DecisionResult queryDecision(Decision decision) {
        CommerceValidation.text(decision.operationNo(), 64);
        try {
            var order = fetch(decision.scope());
            var state = text(order, "current_state");
            boolean observed = switch (decision.action()) {
                case ACCEPT -> ("ACCEPTED".equals(state) || "FINISHED".equals(state))
                        && decision.operationNo().equals(order.path("external_reference_id").stringValue());
                case REJECT -> "DENIED".equals(state);
            };
            if (observed && matchesOriginal(decision, order)) {
                return result(decision, DecisionStatus.CONFIRMED, "get:" + PricingSnapshotHash.of(order));
            }
        } catch (RuntimeException unavailable) {
            // Neither failed reads nor unrelated cancellations settle a disputed operation.
            return result(decision, DecisionStatus.UNKNOWN, null);
        }
        return result(decision, DecisionStatus.UNKNOWN, null);
    }

    private static DecisionResult result(Decision decision, DecisionStatus status, String evidence) {
        String order = decision.scope().externalOrderRef();
        String receipt = evidence == null ? null : "uber:" + order + ":" + decision.operationNo() + ":" + evidence;
        return new DecisionResult(decision.operationNo(), order, decision.revisionRef(), decision.action(),
                status, receipt);
    }

    /** Live cancellation is separate from a POS denial. It does not authorize a local refund. */
    @Override
    public DecisionStatus cancel(Query scope, String acceptanceOperationNo, String reasonCode) {
        CommerceValidation.text(acceptanceOperationNo, 64);
        if (!CANCEL_REASONS.contains(reasonCode)) {
            throw new IllegalArgumentException("Unsupported Uber cancellation reason");
        }
        try {
            var order = fetch(scope, true);
            if (!"ACCEPTED".equals(text(order, "current_state"))
                    || !acceptanceOperationNo.equals(order.path("external_reference_id").stringValue())) {
                return DecisionStatus.UNKNOWN;
            }
            return status(post(scope, "cancel", Map.of("reason", reasonCode)).status(), 200);
        } catch (RuntimeException uncertain) {
            // Caller must reconcile by reading the original order, never by blindly resending.
            return DecisionStatus.UNKNOWN;
        }
    }

    private UberApi.Response post(Query query, String endpoint, Object body) {
        return api.request("POST", "/v1/eats/orders/" + query.externalOrderRef() + "/" + endpoint, SCOPE, body);
    }

    private static DecisionStatus status(int actual, int expected) {
        if (actual == expected) {
            return DecisionStatus.CONFIRMED;
        }
        return switch (actual) {
            case 400, 401, 403, 404, 422 -> DecisionStatus.REJECTED;
            default -> DecisionStatus.UNKNOWN;
        };
    }
}
