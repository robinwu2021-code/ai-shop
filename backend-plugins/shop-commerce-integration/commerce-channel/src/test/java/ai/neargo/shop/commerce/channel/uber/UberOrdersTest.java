package ai.neargo.shop.commerce.channel.uber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.commerce.policy.ChannelOrderPolicy;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.commerce.ChannelOrderCancellationGateway;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Action;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.EvidencePending;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Decision;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.DecisionStatus;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Fulfillment;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.PaymentState;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Query;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.State;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Totals;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

class UberOrdersTest {
    private static final String STORE = "00000000-0000-4000-8000-000000000001";
    private static final String ORDER = "00000000-0000-4000-8000-000000000002";
    private static final Query QUERY = new Query("E", "S", "C", "TW", STORE, STORE, ORDER, null, "A", "vault:1");
    private static final String GET = "GET /v2/eats/order/" + ORDER;
    private static final String POST = "POST /v1/eats/orders/" + ORDER + "/";
    private static final Totals TOTALS = new Totals(1000, 0, 300, 500, 22000, 22800);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ObjectNode order = (ObjectNode) JSON.readTree("""
            {"id":"%s","store":{"id":"%s"},"type":"DELIVERY_BY_UBER","brand":"UBER_EATS",
             "order_manager_client_id":"app","current_state":"CREATED","placed_at":"2026-10-11T11:55:00+08:00","eater":{"first_name":"Robin"},
             "cart":{"items":[{"id":"s1","instance_id":"line1","quantity":2,"special_instructions":"少冰",
               "price":{"unit_price":{"amount":10500,"currency_code":"TWD"},
                        "base_total_price":{"amount":20000,"currency_code":"TWD"},
                        "total_price":{"amount":21000,"currency_code":"TWD"}},
               "selected_modifier_groups":[{"id":"milk","selected_items":[{"id":"soy","quantity":1,
                 "price":{"unit_price":{"amount":500,"currency_code":"TWD"},
                          "total_price":{"amount":500,"currency_code":"TWD"}}}]}]}]},
             "payment":{"charges":{"total":{"amount":22000,"currency_code":"TWD"},
               "sub_total":{"amount":21000,"currency_code":"TWD"},"tax":{"amount":1000,"currency_code":"TWD"},
               "total_fee":{"amount":1000,"currency_code":"TWD"},"total_fee_tax":{"amount":0,"currency_code":"TWD"}}}}
            """.formatted(ORDER, STORE));
    private final ObjectNode item = (ObjectNode) order.at("/cart/items/0");
    private final List<String> calls = new ArrayList<>();
    private int writeStatus = 204;
    private JsonNode sent;
    private static final String POS = "/v1/eats/stores/" + STORE + "/pos_data";
    private String manager = "app";
    private boolean failRead;
    private final UberApi api = new UberApi() {
        @Override
        public String managerClientId() {
            return "app";
        }

        @Override
        public Response request(String method, String path, String scope, Object body) {
            calls.add(method + " " + path);
            if (path.equals(POS)) {
                assertThat(scope).isEqualTo("eats.store");
                return new Response(200, JSON.createObjectNode().put("store_id", STORE)
                        .put("order_manager_client_id", manager).put("integration_enabled", true));
            }
            assertThat(scope).isEqualTo("eats.order");
            if ("GET".equals(method)) {
                if (failRead) {
                    failRead = false;
                    return new Response(503, null);
                }
                return new Response(200, order);
            }
            sent = JSON.valueToTree(body);
            if (writeStatus == 0) throw new IllegalStateException("Timed out");
            return new Response(writeStatus, null);
        }
    };
    private final UberOrders orders = new UberOrders("TW", api, JSON, (scope, hash) -> {
        assertThat(scope.externalOrderRef()).isEqualTo(ORDER);
        assertThat(hash).isEqualTo(PricingSnapshotHash.of(order.at("/payment/charges")));
        return new UberOrderPaymentEvidence.Proof(PaymentState.PLATFORM_PAID, "pay1", TOTALS);
    });

    UberOrdersTest() {
        item.put("external_data", """
                {"catalogHash":"%s","offerRef":"o1","skuRef":"s1","menuRef":"m1","categoryRef":"c1"}
                """.formatted("a".repeat(64)));
    }

    @Test
    void keepsOriginalItemAndModifierTitlesOutsideTheFinancialHash() {
        var original = orders.readOrder(QUERY);
        item.put("title", "红茶");
        ((ObjectNode) item.at("/selected_modifier_groups/0/selected_items/0")).put("title", "豆奶");
        var named = orders.readOrder(QUERY);
        assertThat(named.documentHash()).isEqualTo(original.documentHash());
        assertThat(named.titles().get("item:line1")).isEqualTo("红茶");
        var option = named.document().lines().getFirst().selections().getFirst();
        assertThat(named.titles().get("choice:" + option.lineRef())).isEqualTo("豆奶");
    }

    @Test
    void orderTimeRequiresAnOffsetAndPreservesTheInstant() {
        var instant = orders.readOrder(QUERY).document().orderedAt();
        assertThat(instant).hasToString("2026-10-11T03:55:00Z");
        order.put("placed_at", "2026-10-11T03:55:00Z");
        assertThat(orders.readOrder(QUERY).document().orderedAt()).isEqualTo(instant);
        order.put("placed_at", "2026-10-11T11:55:00");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void preservesOriginalAmountsSelectionsAndNotes() {
        var snapshot = orders.readOrder(QUERY);
        ChannelOrderPolicy.validate(QUERY, snapshot, Clock.systemUTC());
        assertThat(calls).containsExactly(GET);
        var document = snapshot.document();
        assertThat(document.state()).isEqualTo(State.WAITING_ACCEPTANCE);
        assertThat(document.fulfillment()).isEqualTo(Fulfillment.INSTANT_DELIVERY);
        assertThat(document.paymentState()).isEqualTo(PaymentState.PLATFORM_PAID);
        assertThat(document.originalPaymentRef()).isEqualTo("pay1");
        assertThat(document.catalogHash()).isEqualTo("a".repeat(64));
        assertThat(document.totals()).isEqualTo(TOTALS);
        var line = document.lines().getFirst();
        assertThat(line.offerIdentity().externalRef()).isEqualTo("o1");
        assertThat(line.skuIdentity().externalRef()).isEqualTo("s1");
        assertThat(line.quantity()).isEqualTo("2");
        assertThat(line.unit()).isEqualTo("EA");
        assertThat(line.grossExTaxMinor()).isEqualTo(20000);
        assertThat(line.taxMinor()).isEqualTo(1000);
        assertThat(line.netMinor()).isEqualTo(21000);
        assertThat(line.note()).isEqualTo("少冰");
        var extra = line.selections().getFirst();
        assertThat(extra.quantity()).isEqualTo("1");
        assertThat(extra.amountMinor()).isEqualTo(1000);
        assertThat(extra.externalIdentity().externalRef()).isEqualTo("soy");
    }

    @Test
    void preservesOriginalModifierInstanceWhenProvided() {
        var option = (ObjectNode) item.at("/selected_modifier_groups/0/selected_items/0");
        option.put("instance_id", "extra-line1");
        var line = orders.readOrder(QUERY).document().lines().getFirst();
        assertThat(line.selections().getFirst().lineRef()).isEqualTo("extra-line1");
        ((ObjectNode) option.path("price")).putObject("base_total_price")
                .put("amount", 100).put("currency_code", "TWD");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsUnknownStateEvenWhenEverythingElseMatches() {
        order.put("current_state", "UNKNOWN");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void neverInfersCustomerPaymentsFromMerchantCharges() {
        assertThatThrownBy(() -> new UberOrders("TW", api, JSON).readOrder(QUERY))
                .isInstanceOf(IllegalStateException.class);
        var waiting = new UberOrders("TW", api, JSON, (q, hash) -> null);
        assertThatThrownBy(() -> waiting.readOrder(QUERY)).isInstanceOf(EvidencePending.class);
        var unverified = new UberOrders("TW", api, JSON,
                (q, hash) -> new UberOrderPaymentEvidence.Proof(PaymentState.PLATFORM_PAID, null, TOTALS));
        assertThatThrownBy(() -> unverified.readOrder(QUERY)).isInstanceOf(RuntimeException.class);
        ((ObjectNode) order.at("/payment/charges/total")).put("amount", 22800);
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesIncompleteOrContradictoryOriginalFacts() {
        var price = (ObjectNode) item.at("/price/total_price");
        price.put("amount", 21000.5);
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
        price.put("amount", 21000).put("currency_code", "USD");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
        price.put("currency_code", "TWD");
        item.put("id", "other");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
        item.put("id", "s1").remove("external_data");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesUnsupportedPromotionsAndUnrelayedInstructions() {
        var price = (ObjectNode) item.path("price");
        price.putObject("base_non_loyalty_unit_price").put("amount", 12000).put("currency_code", "TWD");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
        price.remove("base_non_loyalty_unit_price");
        item.putObject("special_requests").putObject("allergy").put("allergy_instructions", "no nuts");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
        item.remove("special_requests");
        ((ObjectNode) order.path("cart")).put("special_instructions", "no nuts");
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void preventsWritingAfterOrderManagerChanges() {
        var accept = decision(Action.ACCEPT);
        order.put("order_manager_client_id", "other");
        assertThat(orders.decide(accept).status()).isEqualTo(DecisionStatus.UNKNOWN);
        assertThat(calls).containsExactly(GET);
    }

    @Test
    void validatesStoreAndProfileBeforeUsingApplicationToken() {
        var wrongAccount = new Query("E", "S", "C", "TW", ORDER, STORE, ORDER, null, "A", "vault:1");
        var wrongProfile = new Query("E", "S", "C", "OTHER", STORE, STORE, ORDER, null, "A", "vault:1");
        var unsafeKey = new Query("E", "S", "C", "TW", STORE, STORE, "../orders", null, "A", "vault:1");
        for (var scope : List.of(wrongAccount, wrongProfile, unsafeKey)) {
            assertThatThrownBy(() -> orders.readOrder(scope)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(calls).isEmpty();
    }

    @Test
    void usesExactTaxByInstanceAndRejectsMixedCatalogs() {
        item.put("quantity", 1);
        ((ObjectNode) item.at("/price/total_price")).put("amount", 10500);
        ((ObjectNode) item.at("/price/base_total_price")).put("amount", 10000);
        var second = item.deepCopy().put("instance_id", "line2");
        ((ArrayNode) order.at("/cart/items")).add(second);
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
        var entries = ((ObjectNode) order.path("payment")).putObject("accounting")
                .putObject("tax_reporting").putObject("breakdown").putArray("items");
        entries.add(JSON.readTree("""
                {"instance_id":"line2","gross_amount":{"currency_code":"TWD","amount":10500},
                "net_amount":{"currency_code":"TWD","amount":9900},"total_tax":{"currency_code":"TWD","amount":600}}
                """));
        entries.add(JSON.readTree("""
                {"instance_id":"line1","gross_amount":{"currency_code":"TWD","amount":10500},
                "net_amount":{"currency_code":"TWD","amount":10100},"total_tax":{"currency_code":"TWD","amount":400}}
                """));
        var lines = orders.readOrder(QUERY).document().lines();
        assertThat(lines.getFirst().taxMinor()).isEqualTo(400);
        assertThat(lines.getLast().taxMinor()).isEqualTo(600);
        second.put("external_data", item.path("external_data").stringValue().replace("a".repeat(64), "b".repeat(64)));
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
    }

    private Decision decision(Action action) {
        var snapshot = orders.readOrder(QUERY);
        calls.clear();
        String revision = snapshot.document().revisionRef();
        var q = new Query("E", "S", "C", "TW", STORE, STORE, ORDER, revision, "A", "vault:1");
        return new Decision("OP", q, snapshot.documentHash(), revision, action, "OUT_OF_STOCK", "sold out");
    }

    @Test
    void blocksStoreMixupsAndChangedOrdersBeforePosting() {
        var accept = decision(Action.ACCEPT);
        ((ObjectNode) order.path("store")).put("id", ORDER);
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
        assertThat(orders.decide(accept).status()).isNotEqualTo(DecisionStatus.CONFIRMED);
        ((ObjectNode) order.path("store")).put("id", STORE);
        item.put("special_instructions", "加冰");
        assertThat(orders.decide(accept).status()).isNotEqualTo(DecisionStatus.CONFIRMED);
        assertThat(calls).containsOnly(GET);
    }

    @Test
    void missingManagerRequiresPositiveStoreReadbackBeforePosting() {
        order.remove("order_manager_client_id");
        var accept = decision(Action.ACCEPT);
        manager = "another";
        assertThat(orders.decide(accept).status()).isEqualTo(DecisionStatus.UNKNOWN);
        assertThat(calls).containsExactly(GET, "GET " + POS);
        manager = "app";
        calls.clear();
        assertThat(orders.decide(accept).status()).isEqualTo(DecisionStatus.CONFIRMED);
        assertThat(calls).containsExactly(GET, "GET " + POS, POST + "accept_pos_order");
    }

    @Test
    void transientPreflightFailureRetriesOnlyTheRead() {
        var accept = decision(Action.ACCEPT);
        failRead = true;
        assertThat(orders.decide(accept).status()).isEqualTo(DecisionStatus.CONFIRMED);
        assertThat(calls).containsExactly(GET, GET, POST + "accept_pos_order");
    }

    @Test
    void acceptsWithOperationReferenceAndDeniesWithMappedReason() {
        assertThat(orders.supportsDecision(Fulfillment.INSTANT_DELIVERY, Action.ACCEPT)).isTrue();
        assertThat(orders.supportsDecision(Fulfillment.PICKUP, Action.ACCEPT)).isFalse();
        assertThat(orders.decide(decision(Action.ACCEPT)).status()).isEqualTo(DecisionStatus.CONFIRMED);
        assertThat(calls).containsExactly(GET, POST + "accept_pos_order");
        assertThat(sent.path("external_reference_id").stringValue()).isEqualTo("OP");
        assertThat(sent.has("fields_relayed")).isFalse();
        assertThat(orders.decide(decision(Action.REJECT)).status()).isEqualTo(DecisionStatus.CONFIRMED);
        assertThat(calls).containsExactly(GET, POST + "deny_pos_order");
        assertThat(sent.at("/reason/code").stringValue()).isEqualTo("ITEM_AVAILABILITY");
        assertThat(sent.at("/reason/explanation").stringValue()).isEqualTo("sold out");
        writeStatus = 400;
        assertThat(orders.decide(decision(Action.ACCEPT)).status()).isEqualTo(DecisionStatus.REJECTED);
    }

    @Test
    void unknownAcceptReadsOriginalOperationWithoutResending() {
        var accept = decision(Action.ACCEPT);
        writeStatus = 0;
        assertThat(orders.decide(accept).status()).isEqualTo(DecisionStatus.UNKNOWN);
        order.put("current_state", "ACCEPTED").put("external_reference_id", "another-client");
        assertThat(orders.queryDecision(accept).status()).isEqualTo(DecisionStatus.UNKNOWN);
        order.put("external_reference_id", "OP");
        assertThat(orders.queryDecision(accept).status()).isEqualTo(DecisionStatus.CONFIRMED);
        item.put("special_instructions", "new note");
        assertThat(orders.queryDecision(accept).status()).isEqualTo(DecisionStatus.UNKNOWN);
        assertThat(calls).containsExactly(GET, POST + "accept_pos_order", GET, GET, GET);
    }

    @Test
    void cancellationDoesNotProveDenialOrAuthorizeAnotherWrite() {
        var deny = decision(Action.REJECT);
        writeStatus = 503;
        assertThat(orders.decide(deny).status()).isEqualTo(DecisionStatus.UNKNOWN);
        order.put("current_state", "CANCELED");
        assertThat(orders.queryDecision(deny).status()).isEqualTo(DecisionStatus.UNKNOWN);
        var cancelled = orders.readOrder(QUERY).document();
        assertThat(cancelled.state()).isEqualTo(State.CANCELLED);
        assertThat(cancelled.revisionSequence()).isGreaterThan(1L);
        assertThat(calls).containsExactly(GET, POST + "deny_pos_order", GET, GET);
    }

    @Test
    void verifiesPlatformDenialWithoutRecordingCancellation() {
        var deny = decision(Action.REJECT);
        order.put("current_state", "DENIED");
        assertThat(orders.queryDecision(deny).status()).isEqualTo(DecisionStatus.CONFIRMED);
        assertThatThrownBy(() -> orders.readOrder(QUERY)).isInstanceOf(IllegalStateException.class);
        assertThat(calls).containsExactly(GET, GET);
    }

    @Test
    void approvedOwnerCancelsThroughTheRegisteredChannel() {
        var gateway = new UberEatsGateway(true, "TEST", null, api, JSON,
                (scope, hash) -> new UberOrderPaymentEvidence.Proof(PaymentState.PLATFORM_PAID, "pay1", TOTALS));
        ChannelOrderCancellationGateway cancellation = gateway;
        var q = new Query("E", "S", "C", gateway.profileNo(), STORE, STORE, ORDER, null, "A", "vault:1");
        order.put("current_state", "ACCEPTED").put("external_reference_id", "ACCEPT");
        writeStatus = 0;
        assertThat(cancellation.cancel(q, "ACCEPT", "OUT_OF_ITEMS")).isEqualTo(DecisionStatus.UNKNOWN);
        assertThat(calls).containsExactly(GET, POST + "cancel");
    }

    @Test
    void cancelsOnlyOurAlreadyAcceptedOrder() {
        writeStatus = 200;
        order.put("current_state", "ACCEPTED").put("external_reference_id", "OP");
        assertThat(orders.cancel(QUERY, "wrong", "OUT_OF_ITEMS")).isNotEqualTo(DecisionStatus.CONFIRMED);
        assertThat(orders.cancel(QUERY, "OP", "OUT_OF_ITEMS")).isEqualTo(DecisionStatus.CONFIRMED);
        assertThat(calls).containsExactly(GET, GET, POST + "cancel");
        assertThat(sent.path("reason").stringValue()).isEqualTo("OUT_OF_ITEMS");
    }
}
