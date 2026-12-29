package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.shop.commerce.policy.CatalogResourceIndex;
import ai.neargo.shop.commerce.policy.CatalogResourceIndex.Resource;
import ai.neargo.shop.commerce.policy.ChannelIdentity;
import ai.neargo.shop.spi.commerce.CatalogAvailability.SourceWindow;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.Offer;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.QuantityRange;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.UnitPrice;
import ai.neargo.shop.spi.commerce.ChannelCatalogDetails.Variant;
import ai.neargo.shop.spi.commerce.ChannelCatalogGateway.Publication;
import ai.neargo.shop.spi.commerce.ChannelCatalogSourcePort.Section;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.ObjectType;
import ai.neargo.shop.spi.commerce.ChannelSourceValidationPort.Owner;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** One frozen v3 snapshot maps to a complete V2 store replacement, never a partial list of eligible dishes. */
final class UberMenu {
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    private final ObjectMapper json;
    private final Publication publication;
    private final Map<String, ObjectNode> taxes = new HashMap<>();
    private final ObjectNode payload;
    private final ArrayNode items;
    private final ArrayNode groups;
    private final List<Resource> resources;

    UberMenu(Publication publication, ObjectMapper json) {
        this.publication = publication;
        this.json = json;
        var doc = publication.document();
        require("STORE".equals(publication.remoteScopeKey()) && doc.owner() == Owner.FOOD
                && "TWD".equals(doc.currency()) && Integer.valueOf(3).equals(doc.schemaVersion())
                && doc.details() != null && !doc.details().offers().isEmpty() && doc.availability() != null
                && doc.details().schedules().isEmpty() && doc.taxBases() != null
                && (doc.replacement() == null || doc.replacement().withdrawals().isEmpty()));
        resources = CatalogResourceIndex.resources(doc);
        require(resources.size() <= 10000);
        for (var basis : doc.taxBases()) {
            var market = basis.market();
            var tax = basis.tax();
            require(publication.entityNo().equals(basis.entityNo()) && publication.storeNo().equals(basis.storeNo())
                    && "TW".equals(market.market()) && "TWD".equals(market.currency()) && market.currencyScale() == 2
                    && tax.rateBp() >= 0 && tax.rateBp() <= 10000);
            String field = switch (tax.priceTaxMode()) {
                case "INCLUSIVE" -> "vat_rate_percentage";
                case "EXCLUSIVE" -> "tax_rate";
                default -> throw new IllegalArgumentException("Unsupported tax mode");
            };
            taxes.put(basis.taxBasisRef(), json.createObjectNode().put(field, tax.rateBp() / 100.0));
        }

        payload = json.createObjectNode();
        var menus = payload.putArray("menus");
        var categories = payload.putArray("categories");
        items = payload.putArray("items");
        groups = payload.putArray("modifier_groups");
        var sections = doc.details().sections().stream().sorted(Comparator.comparingInt(Section::sortNo))
                .collect(Collectors.groupingBy(s -> s.source().sourceRef()));
        var offers = doc.details().offers().stream().collect(Collectors.groupingBy(Offer::sectionKey));
        var windows = doc.availability().sources().stream()
                .collect(Collectors.toMap(SourceWindow::sourceRef, s -> s));
        for (var source : doc.sources()) {
            var window = windows.get(source.sourceRef());
            var menuSections = sections.get(source.sourceRef());
            require(window != null && source.selectionRevision().equals(window.selectionRevision())
                    && menuSections != null);
            var menuId = id(ObjectType.MENU, source.sourceRef());
            var menu = named(menus, menuId, menuSections.getFirst().name());
            var visibility = hours(menu, window);
            var categoryIds = menu.putArray("category_ids");
            for (var section : menuSections) {
                var categoryId = id(ObjectType.CATEGORY, section.key());
                categoryIds.add(categoryId);
                var entities = named(categories, categoryId, section.name()).putArray("entities");
                require(offers.containsKey(section.key()));
                for (var offer : offers.get(section.key())) {
                    require(source.sourceRef().equals(offer.sourceRef()));
                    for (var variant : offer.variants()) {
                        var metadata = new UberMenuIdentity(publication.contentHash(),
                                id(ObjectType.OFFER, offer.offerRef()),
                                child(ObjectType.SKU, offer.offerRef(), variant.skuRef()), menuId, categoryId);
                        reference(entities, metadata.skuRef());
                        addItem(offer, variant, metadata, visibility);
                    }
                }
            }
        }
        require(!menus.isEmpty() && !items.isEmpty());
    }

    ObjectNode payload() {
        return payload;
    }

    List<Resource> resources() {
        return resources;
    }

    static String id(ObjectType type, String key) {
        return type.name() + "_" + ChannelIdentity.hash(key);
    }

    private static String child(ObjectType type, String... keys) {
        return id(type, CatalogResourceIndex.child(type, keys));
    }

    private void addItem(Offer offer, Variant variant, UberMenuIdentity metadata, ObjectNode visibility) {
        var measure = offer.measurement();
        require(measure != null && "COUNT".equals(measure.mode()) && "EA".equals(measure.unitCode())
                && measure.precision() == 0 && variant.bundleGroups().isEmpty());
        String name = offer.name().equals(variant.name()) ? offer.name() : offer.name() + " · " + variant.name();
        var item = priced(metadata.skuRef(), name, variant.price());
        var external = (ObjectNode) json.valueToTree(metadata);
        external.put("operation", ChannelIdentity.hash(publication.operationNo() + ":" + publication.generation()));
        item.put("external_data", json.writeValueAsString(external));
        item.set("visibility_info", visibility);
        if (!offer.images().isEmpty()) {
            item.put("image_url", offer.images().getFirst().url());
        }
        if (offer.presentation() != null && !offer.presentation().allergenNotes().isEmpty()) {
            item.putObject("description").putObject("translations")
                    .put("zh_tw", String.join("、", offer.presentation().allergenNotes()));
        }
        if (variant.optionGroups().isEmpty()) {
            return;
        }
        var groupIds = item.putObject("modifier_group_ids").putArray("ids");
        for (var group : variant.optionGroups()) {
            require(group.rules().mutexSets().isEmpty() && group.rules().requires().isEmpty());
            var groupId = child(ObjectType.OPTION_GROUP, offer.offerRef(), variant.skuRef(), group.groupRef());
            groupIds.add(groupId);
            var modifier = named(groups, groupId, group.name());
            quantity(modifier, group.quantity());
            var options = modifier.putArray("modifier_options");
            for (var choice : group.choices()) {
                var choiceId = child(ObjectType.OPTION, offer.offerRef(), variant.skuRef(), group.groupRef(),
                        choice.choiceRef());
                reference(options, choiceId);
                require(choice.price().taxBasisRef().equals(variant.price().taxBasisRef()));
                quantity(priced(choiceId, choice.name(), choice.price()), choice.quantity());
            }
        }
    }

    private ObjectNode priced(String ref, String title, UnitPrice price) {
        require("TWD".equals(price.currency()) && price.amountMinor() >= 0 && price.amountMinor() <= Integer.MAX_VALUE
                && taxes.containsKey(price.taxBasisRef()));
        var item = named(items, ref, title);
        item.putObject("price_info").put("price", price.amountMinor().intValue());
        item.set("tax_info", taxes.get(price.taxBasisRef()));
        return item;
    }

    private static void quantity(ObjectNode node, QuantityRange range) {
        var q = node.putObject("quantity_info").putObject("quantity");
        q.put("min_permitted", new BigDecimal(range.minimum()).intValueExact());
        q.put("max_permitted", new BigDecimal(range.maximum()).intValueExact());
        if (range.defaultQuantity() != null) {
            q.put("default_quantity", new BigDecimal(range.defaultQuantity()).intValueExact());
        }
    }

    /** Weekly service hours alone would reopen items after the owner's finite availability horizon. */
    private ObjectNode hours(ObjectNode menu, SourceWindow window) {
        var availability = publication.document().availability();
        require(!window.effectiveWindows().isEmpty());
        var dates = new TreeMap<LocalDate, ArrayNode>();
        for (var interval : window.effectiveWindows()) {
            var from = interval.fromInclusive().atZone(TAIPEI);
            var to = interval.toExclusive().atZone(TAIPEI);
            require(from.isBefore(to) && from.toLocalDate().equals(to.toLocalDate())
                    && from.equals(from.truncatedTo(ChronoUnit.MINUTES))
                    && to.equals(to.truncatedTo(ChronoUnit.MINUTES))
                    && !interval.fromInclusive().isBefore(availability.horizonStart())
                    && !interval.toExclusive().isAfter(availability.horizonEnd()));
            dates.computeIfAbsent(from.toLocalDate(), unused -> json.createArrayNode()).addObject()
                    .put("start_time", from.toLocalTime().toString()).put("end_time", to.toLocalTime().toString());
        }
        var weekly = new EnumMap<DayOfWeek, ArrayNode>(DayOfWeek.class);
        var visibility = json.createObjectNode();
        var hours = visibility.putArray("hours");
        dates.forEach((date, times) -> {
            var day = date.getDayOfWeek();
            weekly.computeIfAbsent(day, unused -> json.createArrayNode()).addAll(times);
            var entry = hours.addObject().put("start_date", date.toString())
                    .put("end_date", date.plusDays(1).toString());
            addDay(entry.putArray("hours_of_week"), day, times);
        });
        var service = menu.putArray("service_availability");
        weekly.forEach((day, times) -> addDay(service, day, times));
        return visibility;
    }

    private static void addDay(ArrayNode hours, DayOfWeek day, ArrayNode periods) {
        hours.addObject().put("day_of_week", day.name().toLowerCase(Locale.ROOT)).set("time_periods", periods);
    }

    private static ObjectNode named(ArrayNode collection, String id, String title) {
        var entry = collection.addObject().put("id", id);
        entry.putObject("title").putObject("translations").put("zh_tw", title);
        return entry;
    }

    private static void reference(ArrayNode list, String id) {
        list.addObject().put("type", "ITEM").put("id", id);
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw new IllegalArgumentException("Unsupported Uber menu");
        }
    }
}
