package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.shop.commerce.policy.ChannelIdentity;
import ai.neargo.shop.spi.commerce.ChannelCatalogGateway;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Uber replaces the whole store synchronously. Unknown writes can only be confirmed by reading the frozen menu. */
final class UberCatalog implements ChannelCatalogGateway, ChannelResourceIdentityGateway {
    private static final String SCOPE = "eats.store";
    private final String profile;
    private final UberApi api;
    private final ObjectMapper json;

    UberCatalog(String profile, UberApi api, ObjectMapper json) {
        this.profile = profile;
        this.api = api;
        this.json = json;
    }

    @Override
    public String profileNo() {
        return profile;
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.CATALOG);
    }

    @Override
    public boolean supportsDocumentSchema(int schemaVersion) {
        return schemaVersion == 3;
    }

    @Override
    public boolean supportsQuery() {
        return true;
    }

    @Override
    public Result publish(Publication publication) {
        return execute(publication, false);
    }

    @Override
    public Result query(Publication publication, String taskRef) {
        // V2 has no job ID. A GET must match this operation, generation and content in full.
        return execute(publication, true);
    }

    private static String endpoint(String store) {
        return "/v2/eats/stores/" + UberApi.requireUuid(store) + "/menus";
    }

    private Result execute(Publication publication, boolean query) {
        String path;
        UberMenu menu;
        try {
            path = endpoint(publication.externalStoreRef());
            menu = new UberMenu(publication, json);
        } catch (IllegalArgumentException | ArithmeticException unsupported) {
            return result(publication, null, query ? Outcome.UNKNOWN : Outcome.FAILED, "UNSUPPORTED");
        }
        if (!query && !publication.document().availability().horizonEnd().isAfter(Instant.now())) {
            return result(publication, null, Outcome.FAILED, "EXPIRED");
        }

        UberApi.Response response;
        try {
            response = api.request(query ? "GET" : "PUT", path, SCOPE, query ? null : menu.payload());
        } catch (RuntimeException unavailable) {
            return result(publication, null, Outcome.UNKNOWN, "TRANSPORT");
        }
        int status = response.status();
        if (query) {
            boolean confirmed = status == 200 && menu.payload().equals(response.body());
            return result(publication, menu, confirmed ? Outcome.SUCCEEDED : Outcome.UNKNOWN, "GET:" + status);
        }
        Outcome outcome = switch (status) {
            case 200, 204 -> response.body() == null || response.body().isNull()
                    || response.body().isObject() && response.body().isEmpty() ? Outcome.SUCCEEDED : Outcome.UNKNOWN;
            case 400, 401, 403, 404, 413, 422 -> Outcome.FAILED;
            default -> Outcome.UNKNOWN;
        };
        return result(publication, menu, outcome, "PUT:" + status);
    }

    private static Result result(Publication p, UberMenu menu, Outcome outcome, String reason) {
        var evidence = "UBER:MENU:" + reason + ":" + p.operationNo() + ":" + p.generation() + ":" + p.contentHash();
        List<ItemResult> items = outcome == Outcome.SUCCEEDED ? menu.resources().stream()
                .map(r -> new ItemResult(r.key().type().name(), r.key().value(),
                        UberMenu.id(r.key().type(), r.key().value()), r.sourceRef(), outcome.name(), null, evidence))
                .toList() : List.of();
        return new Result(p.operationNo(), p.generation(), p.contentHash(), outcome, outcome != Outcome.UNKNOWN,
                null, evidence, items);
    }

    @Override
    public Proof query(Query query) {
        if (!profile.equals(query.profileNo()) || query.externalStoreRef() == null
                || !query.externalStoreRef().equals(query.externalAccountRef())) {
            return proof(query, Status.UNSUPPORTED, "SCOPE");
        }
        String path = endpoint(query.externalStoreRef());
        UberApi.Response response;
        try {
            response = api.request("GET", path, SCOPE, null);
        } catch (RuntimeException unavailable) {
            return proof(query, Status.UNKNOWN, "TRANSPORT");
        }
        if (response.status() != 200 || response.body() == null) {
            return proof(query, Status.UNKNOWN, "GET:" + response.status());
        }
        try {
            Status status = lookup(query, response.body());
            return proof(query, status, ChannelIdentity.hash(response.body().toString()));
        } catch (IllegalArgumentException malformed) {
            return proof(query, Status.UNKNOWN, "INVALID");
        }
    }

    private static Proof proof(Query query, Status status, String detail) {
        return new Proof(status, query.entityNo(), query.storeNo(), query.connectionNo(), query.objectType(),
                query.identity(), "UBER:MENU:" + detail, Instant.now().plusSeconds(30));
    }

    /** Only a reachable item may establish identity. An orphaned option or metadata alone is insufficient. */
    private Status lookup(Query query, JsonNode menu) {
        var categories = index(menu.path("categories"));
        var items = index(menu.path("items"));
        var groups = index(menu.path("modifier_groups"));
        for (var entry : index(menu.path("menus")).entrySet()) {
            var menuId = entry.getKey();
            if (matches(query, ObjectType.MENU, new Identity(menuId, List.of()))) {
                return Status.VERIFIED;
            }
            for (var ref : entry.getValue().path("category_ids")) {
                var categoryId = ref.stringValue();
                var category = categories.get(categoryId);
                if (category == null) {
                    return Status.UNKNOWN;
                }
                var identity = new Identity(categoryId, List.of(new Parent(ObjectType.MENU, menuId)));
                if (matches(query, ObjectType.CATEGORY, identity)) {
                    return Status.VERIFIED;
                }
                for (var entity : category.path("entities")) {
                    String itemId = entity.path("id").stringValue();
                    var item = items.get(itemId);
                    if (item == null || !"ITEM".equals(entity.path("type").stringValue())) {
                        return Status.UNKNOWN;
                    }
                    var id = UberMenuIdentity.read(json, item.path("external_data").stringValue());
                    if (!menuId.equals(id.menuRef()) || !categoryId.equals(id.categoryRef())
                            || !itemId.equals(id.skuRef())) {
                        return Status.UNKNOWN;
                    }
                    if (matches(query, ObjectType.OFFER, id.offer()) || matches(query, ObjectType.SKU, id.sku())
                            || hasOption(query, id, item, groups, items)) {
                        return Status.VERIFIED;
                    }
                }
            }
        }
        return Status.NOT_FOUND;
    }

    private static boolean hasOption(Query query, UberMenuIdentity id, JsonNode item, Map<String, JsonNode> groups,
            Map<String, JsonNode> items) {
        for (var ref : item.at("/modifier_group_ids/ids")) {
            var groupId = ref.stringValue();
            var group = groups.get(groupId);
            if (group == null) {
                continue;
            }
            var parents = List.of(new Parent(ObjectType.OFFER, id.offerRef()), new Parent(ObjectType.SKU, id.skuRef()));
            if (matches(query, ObjectType.OPTION_GROUP, new Identity(groupId, parents))) {
                return true;
            }
            for (var option : group.path("modifier_options")) {
                var choiceId = option.path("id").stringValue();
                if ("ITEM".equals(option.path("type").stringValue()) && items.containsKey(choiceId)
                        && matches(query, ObjectType.OPTION, id.option(groupId, choiceId))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matches(Query query, ObjectType type, Identity identity) {
        return query.objectType() == type && identity.equals(query.identity());
    }

    private static Map<String, JsonNode> index(JsonNode array) {
        if (!array.isArray()) {
            throw new IllegalArgumentException("Missing Uber menu collection");
        }
        var result = new HashMap<String, JsonNode>();
        for (var node : array) {
            var id = node.path("id").stringValue();
            if (id == null || id.isBlank() || result.put(id, node) != null) {
                throw new IllegalArgumentException("Invalid Uber menu identifier");
            }
        }
        return result;
    }
}
