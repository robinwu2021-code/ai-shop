package ai.neargo.shop.commerce.channel.uber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.commerce.policy.CatalogDocumentPolicy;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.spi.commerce.CatalogAvailability;
import ai.neargo.shop.spi.commerce.CatalogAvailability.SourceWindow;
import ai.neargo.shop.spi.commerce.CatalogAvailability.UtcWindow;
import ai.neargo.shop.spi.commerce.CatalogTaxBasis;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.Inventory;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.Measurement;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.Offer;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.Option;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.OptionGroup;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.QuantityRange;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.SelectionRules;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.UnitPrice;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.Variant;
import ai.neargo.shop.spi.commerce.ChannelCatalogGateway.ItemResult;
import ai.neargo.shop.spi.commerce.ChannelCatalogGateway.Outcome;
import ai.neargo.shop.spi.commerce.ChannelCatalogGateway.Publication;
import ai.neargo.shop.spi.commerce.ChannelCatalogSourcePort.Document;
import ai.neargo.shop.spi.commerce.ChannelCatalogSourcePort.Section;
import ai.neargo.shop.spi.commerce.ChannelCatalogSourcePort.SectionSource;
import ai.neargo.shop.spi.commerce.ChannelCatalogSourcePort.ValidatedSource;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.Identity;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.ObjectType;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.Parent;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.Query;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.Status;
import ai.neargo.shop.spi.commerce.ChannelSourceValidationPort;
import ai.neargo.shop.spi.commerce.ChannelSourceValidationPort.Owner;
import ai.neargo.shop.spi.commerce.ChannelSourceValidationPort.Validation;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.Market;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.TaxFact;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

class UberCatalogTest {
    private static final String HASH = "a".repeat(64);
    private final JsonMapper json = JsonMapper.builder().build();

    private static final String STORE = "00000000-1111-2222-3333-444444444444";
    private final List<String> calls = new ArrayList<>();
    private JsonNode remote;
    private int response = 204;
    private JsonNode reply = json.nullNode();
    private final UberCatalog adapter = new UberCatalog("profile", (method, path, scope, body) -> {
        calls.add(method + " " + path + " " + scope);
        if (body != null) {
            remote = json.readTree(json.writeValueAsString(body));
        }
        if (response == 0) {
            throw new IllegalStateException("Network timeout");
        }
        return method.equals("GET") ? new UberApi.Response(200, remote)
                : new UberApi.Response(response, reply);
    }, json);

    private final Instant start = Instant.now().truncatedTo(ChronoUnit.DAYS);
    private String store = STORE;
    private Owner owner = Owner.FOOD;
    private String currency = "TWD";
    private long amount = 12500L;
    private String maximum = "1";
    private boolean empty;
    private String measure = "EA";
    private boolean windows = true;
    private int seconds;

    @Test
    void recoversOriginalOfferSkuAndOptionParentsFromExternalData() {
        var metadata = """
                {"catalogHash":"%s","offerRef":"sale","skuRef":"large","menuRef":"tea","categoryRef":"hot"}
                """.formatted(HASH);
        var identity = UberMenuIdentity.read(json, metadata);
        var offer = new Parent(ObjectType.OFFER, "sale");
        assertThat(identity.offer()).isEqualTo(new Identity("sale",
                List.of(new Parent(ObjectType.MENU, "tea"), new Parent(ObjectType.CATEGORY, "hot"))));
        assertThat(identity.sku()).isEqualTo(new Identity("large", List.of(offer)));
        assertThat(identity.option("sugar", "half")).isEqualTo(new Identity("half",
                List.of(offer, new Parent(ObjectType.OPTION_GROUP, "sugar"))));
        for (var invalid : List.of("{", "{}", metadata.replace(HASH, "wrong"), metadata.replace("\"tea\"", "2"))) {
            assertThatThrownBy(() -> UberMenuIdentity.read(json, invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void publishesScopedPricesChoicesAndFiniteHoursWithAllHistoricalResourceReceipts() {
        var request = publication();
        CatalogDocumentPolicy.freeze(request.document(), request.document().sources(), json, "E", "S");
        var result = adapter.publish(request);
        assertThat(result.outcome()).isEqualTo(Outcome.SUCCEEDED);
        assertThat(result.allWritesTerminal()).isTrue();
        assertThat(calls).containsExactly("PUT /v2/eats/stores/" + STORE + "/menus eats.store");
        assertThat(result.items()).extracting(ItemResult::objectType)
                .containsExactly("MENU", "CATEGORY", "OFFER", "SKU", "OPTION_GROUP", "OPTION");
        assertThat(result.items()).extracting(ItemResult::sourceRef)
                .containsExactly("M", "CAT", "original", "large", "sugar", "half");
        var refs = result.items().stream().map(ItemResult::externalRef).toList();
        var item = remote.path("items").valueStream().filter(n -> n.has("external_data")).findFirst().orElseThrow();
        assertThat(item.path("id").stringValue()).isEqualTo(refs.get(3));
        assertThat(item.at("/price_info/price").intValue()).isEqualTo(12500);
        assertThat(item.at("/tax_info/vat_rate_percentage").doubleValue()).isEqualTo(5);
        var id = UberMenuIdentity.read(json, item.path("external_data").stringValue());
        assertThat(id).isEqualTo(new UberMenuIdentity(HASH, refs.get(2), refs.get(3), refs.get(0), refs.get(1)));
        assertThat(remote.at("/menus/0/category_ids/0").stringValue()).isEqualTo(refs.get(1));
        assertThat(remote.at("/categories/0/entities/0/id").stringValue()).isEqualTo(refs.get(3));
        assertThat(item.at("/modifier_group_ids/ids/0").stringValue()).isEqualTo(refs.get(4));
        assertThat(remote.at("/modifier_groups/0/modifier_options/0/id").stringValue()).isEqualTo(refs.get(5));
        assertThat(remote.at("/modifier_groups/0/quantity_info/quantity/max_permitted").intValue()).isEqualTo(1);
        assertThat(remote.at("/menus/0/service_availability/0/time_periods/0/start_time").stringValue())
                .isEqualTo("09:00");
        var hours = item.at("/visibility_info/hours/0");
        assertThat(hours.path("end_date").stringValue())
                .isEqualTo(start.plus(1, ChronoUnit.DAYS).toString().substring(0, 10));
        assertThat(hours.at("/hours_of_week/0/time_periods/0/end_time").stringValue()).isEqualTo("18:00");
    }

    @Test
    void refusesDestructiveOrLossyReplacementsBeforeDispatch() {
        empty = true;
        reject();
        empty = false;
        maximum = "1.5";
        reject();
        maximum = "1";
        store = "../other";
        reject();
        store = STORE;
        owner = Owner.RETAIL;
        reject();
        owner = Owner.FOOD;
        currency = "USD";
        reject();
        currency = "TWD";
        amount = -1L;
        reject();
        amount = 12500L;
        seconds = 1;
        reject();
        seconds = 0;
        windows = false;
        reject();
        windows = true;
        measure = "kg";
        reject();
        assertThat(calls).isEmpty();
    }

    private void reject() {
        var result = adapter.publish(publication());
        assertThat(result.outcome()).isEqualTo(Outcome.FAILED);
        assertThat(result.allWritesTerminal()).isTrue();
    }

    @Test
    void unknownWriteRequiresExactRemoteMenuReadAndNeverReplaysPut() {
        response = 0;
        var original = publication();
        var unknown = adapter.publish(original);
        assertThat(unknown.outcome()).isEqualTo(Outcome.UNKNOWN);
        assertThat(unknown.allWritesTerminal()).isFalse();
        response = 200;
        assertThat(adapter.query(original, unknown.taskRef()).outcome()).isEqualTo(Outcome.SUCCEEDED);
        ((ObjectNode) remote.at("/items/0/price_info")).put("price", 999);
        assertThat(adapter.query(original, unknown.taskRef()).outcome()).isEqualTo(Outcome.UNKNOWN);
        assertThat(calls).extracting(call -> call.substring(0, 3)).containsExactly("PUT", "GET", "GET");
        response = 400;
        reject();
        response = 503;
        assertThat(adapter.publish(original).outcome()).isEqualTo(Outcome.UNKNOWN);
    }

    @Test
    void unexpectedWriteResponseCannotConfirmAReplacement() {
        response = 200;
        reply = json.readTree("{\"error\":\"bad menu\"}");
        assertThat(adapter.publish(publication()).outcome()).isEqualTo(Outcome.UNKNOWN);
    }

    @Test
    void verifiesOptionOnlyThroughItsRemoteParentChain() {
        var result = adapter.publish(publication());
        assertThat(result.outcome()).isEqualTo(Outcome.SUCCEEDED);
        var refs = result.items().stream().map(ItemResult::externalRef).toList();
        var id = new UberMenuIdentity(HASH, refs.get(2), refs.get(3), refs.get(0), refs.get(1));
        assertThat(proof(id.option(refs.get(4), refs.get(5)))).isEqualTo(Status.VERIFIED);
        assertThat(proof(id.option("other", refs.get(5)))).isEqualTo(Status.NOT_FOUND);
        ((ObjectNode) remote.at("/categories/0/entities/0")).put("id", "another");
        assertThat(proof(id.option(refs.get(4), refs.get(5)))).isNotEqualTo(Status.VERIFIED);
    }

    @Test
    void rejectsAnotherAccountBeforeLookingUpMenu() {
        var query = new Query("op", "E", "S", "C", "profile", "other", STORE, "grant", "vault",
                ObjectType.MENU, new Identity("id", List.of()));
        assertThat(adapter.query(query).status()).isEqualTo(Status.UNSUPPORTED);
        assertThat(calls).isEmpty();
    }

    private Status proof(Identity identity) {
        return adapter.query(new Query("op", "E", "S", "C", "profile", STORE, STORE,
                "grant", "vault", ObjectType.OPTION, identity)).status();
    }

    private Publication publication() {
        var inventory = new Inventory("UNKNOWN", null, null);
        var price = new UnitPrice(amount, currency, "price", "revision", "T", "p");
        var choice = new Option("half", "半糖", "MODIFIER", "MOD", "C",
                new UnitPrice(500L, currency, "price", "revision", "T", "p"), inventory,
                new QuantityRange("0", maximum, "0"));
        var group = new OptionGroup("sugar", "糖度", new QuantityRange("0", "1", null), List.of(choice),
                new SelectionRules(List.of(), List.of()));
        var variant = new Variant("large", "大杯", price, inventory, List.of(group), List.of());
        var offer = new Offer("sale", "M", "R", "G", "茶", "section", List.of(variant),
                List.of(), "original", null, new Measurement(measure, "COUNT", 0, null));
        var section = new Section("section", "熱飲", 1, new SectionSource("M", "R", "CAT"));
        var details = new ChannelCatalogDetails(List.of(section), empty ? List.of() : List.of(offer), List.of());
        var definition = new TaxSettingDefinition(true, 500, PriceTaxMode.INCLUSIVE);
        var tax = new CatalogTaxBasis("T", "E", "S", new Market("TW", currency, 2),
                new TaxFact("MERCHANT_CUSTOM", "E", 1L, 1L, 500, "INCLUSIVE",
                        definition.snapshotHash("MERCHANT_CUSTOM:E", 1)));
        var window = new UtcWindow(start.plusSeconds(3600 + seconds), start.plusSeconds(36000));
        var availability = new CatalogAvailability(start, start.plus(7, ChronoUnit.DAYS),
                List.of(new SourceWindow("M", "R", windows ? List.of(window) : List.of())));
        var expires = Instant.now().plusSeconds(20);
        var source = new ValidatedSource(owner, "M", "R", 1,
                new Validation(ChannelSourceValidationPort.Status.VALID, "M", "R", HASH, expires, "source"));
        var document = new Document(owner, currency, List.of(source), List.of(), List.of(), List.of(),
                expires, "doc", 3, details, availability, List.of(tax));
        return new Publication("op", 3, "E", "S", "C", store, "STORE", "grant", "vault", HASH, document);
    }
}
