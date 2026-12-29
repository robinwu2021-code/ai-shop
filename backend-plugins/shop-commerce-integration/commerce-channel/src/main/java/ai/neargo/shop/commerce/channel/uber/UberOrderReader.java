package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.shop.commerce.policy.ChannelOrderPolicy;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.time.TimeInputs;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Customer;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Document;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.EvidencePending;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Fulfillment;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Line;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Query;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Selection;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Snapshot;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.State;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Only unambiguous TWD invoices can enter the existing channel-order policy. */
record UberOrderReader(ObjectMapper json, UberOrderPaymentEvidence evidence) {
    Snapshot snapshot(Query q, JsonNode order, String revision) {
        Instant observed = Instant.now();
        // V2 has no sequence. Rank lifecycle transitions only. A changed invoice at the same stage conflicts.
        State state = switch (revision) {
            case "CREATED" -> State.WAITING_ACCEPTANCE;
            case "ACCEPTED" -> State.ACCEPTED;
            case "FINISHED" -> State.COMPLETED;
            case "CANCELED" -> State.CANCELLED;
            default -> throw new IllegalStateException("Unsupported Uber order state");
        };
        long sequence = switch (state) {
            case WAITING_ACCEPTANCE -> 1;
            case ACCEPTED -> 2;
            case COMPLETED, CANCELLED -> 3;
        };
        var cart = order.path("cart");
        var items = cart.path("items");
        require(items.isArray() && !items.isEmpty() && items.size() <= 1000);
        require(empty(cart.path("fulfillment_issues")) && empty(cart.path("special_instructions")));
        var payment = order.path("payment");
        var charges = payment.path("charges");
        require(!payment.hasNonNull("promotions") && !charges.hasNonNull("total_promo_applied")
                && !charges.hasNonNull("sub_total_promo_applied") && !charges.hasNonNull("tax_promo_applied")
                && !charges.hasNonNull("cash_amount_due"));
        long total = money(charges, "total");
        long subtotal = money(charges, "sub_total");
        long tax = money(charges, "tax");
        long fee = money(charges, "total_fee");
        long feeTax = money(charges, "total_fee_tax");
        if (evidence == null) throw new EvidencePending();
        var proof = evidence.resolve(q, PricingSnapshotHash.of(charges));
        if (proof == null) throw new EvidencePending();
        require(proof.totals() != null && proof.totals().merchantReceivableMinor() == total);
        long merchantCharges = proof.totals().merchantChargesMinor();
        require(merchantCharges == fee || merchantCharges == Math.addExact(fee, feeTax));
        long itemNet = Math.subtractExact(total, merchantCharges);
        require(itemNet == subtotal || itemNet == Math.addExact(subtotal, tax));
        var breakdown = taxes(payment.at("/accounting/tax_reporting/breakdown/items"));
        var lines = new ArrayList<Line>();
        var titles = new HashMap<String, String>();
        String hash = null;
        long lineSum = 0;
        long taxSum = 0;
        for (var item : items) {
            var identity = UberMenuIdentity.read(json, text(item, "external_data"));
            require(identity.skuRef().equals(text(item, "id")));
            require(hash == null || hash.equals(identity.catalogHash()));
            hash = identity.catalogHash();
            var ref = text(item, "instance_id");
            rememberTitle(item, "item:" + ref, titles);
            var price = item.path("price");
            long amount = money(price, "total_price");
            lineSum = Math.addExact(lineSum, amount);
            var detail = breakdown.remove(ref);
            // When tax is non-zero, never distribute an aggregate by an invented per-line ratio.
            require(detail != null || tax == 0 || items.size() == 1);
            long lineTax = detail == null ? tax : money(detail, "total_tax");
            long net = itemNet == subtotal ? amount : Math.addExact(amount, lineTax);
            long gross = Math.subtractExact(net, lineTax);
            if (detail != null) {
                require(money(detail, "gross_amount") == net && money(detail, "net_amount") == gross);
            }
            taxSum = Math.addExact(taxSum, lineTax);
            long count = quantity(item);
            require(Math.multiplyExact(money(price, "unit_price"), count) == amount);
            require(empty(item.path("special_requests")));
            var note = item.path("special_instructions");
            require(!item.hasNonNull("special_instructions") || note.isString());
            lines.add(new Line(ref, identity.offer(), identity.sku(), Long.toString(count), "EA", gross, 0,
                    lineTax, net, selections(item, identity, count, amount, titles), note.stringValue(null)));
        }
        require(lineSum == subtotal && taxSum == tax && breakdown.isEmpty());
        String name = order.at("/eater/first_name").stringValue(null);
        var customer = name == null ? null : new Customer(null, name, null, null);
        String placedAt = text(order, "placed_at");
        // A missing offset must never fall back to the merchant's local time zone.
        require(placedAt.matches(".*(?:[Zz]|[+-][0-9]{2}:[0-9]{2})"));
        var document = new Document(1, q.externalAccountRef(), q.externalStoreRef(), q.externalOrderRef(),
                revision, sequence, hash, "TWD", state, proof.state(), proof.paymentRef(), Fulfillment.INSTANT_DELIVERY,
                TimeInputs.instant(placedAt), null, customer, lines, proof.totals());
        String receipt = "uber:get:" + q.externalOrderRef() + ":" + PricingSnapshotHash.of(order);
        var snapshot = new Snapshot(document, observed, observed.plusSeconds(30), receipt,
                PricingSnapshotHash.of(document), titles);
        ChannelOrderPolicy.validate(q, snapshot, Clock.systemUTC());
        return snapshot;
    }

    private static Map<String, JsonNode> taxes(JsonNode items) {
        var result = new HashMap<String, JsonNode>();
        if (!empty(items)) {
            require(items.isArray());
            for (var item : items) {
                require(result.put(text(item, "instance_id"), item) == null);
            }
        }
        return result;
    }

    private static void rememberTitle(JsonNode item, String key, Map<String, String> titles) {
        String title = item.path("title").stringValue(null);
        if (title != null && !title.isBlank() && title.length() <= 256) titles.put(key, title);
    }

    private static List<Selection> selections(JsonNode item, UberMenuIdentity identity, long count,
            long total, Map<String, String> titles) {
        var result = new ArrayList<Selection>();
        var groups = item.path("selected_modifier_groups");
        require(empty(groups) || groups.isArray());
        var mainPrice = item.path("price");
        long base = money(mainPrice, "base_total_price");
        checkBasePrice(mainPrice, count, base);
        for (var group : groups) {
            var options = group.path("selected_items");
            require(options.isArray() && empty(group.path("removed_items")));
            for (var option : options) {
                require(empty(option.path("selected_modifier_groups")) && empty(option.path("special_requests"))
                        && empty(option.path("special_instructions")));
                var price = option.path("price");
                long picks = quantity(option);
                long perUnit = money(price, "total_price");
                require(Math.multiplyExact(money(price, "unit_price"), picks) == perUnit);
                checkBasePrice(price, picks, perUnit);
                require(!price.hasNonNull("base_total_price") || money(price, "base_total_price") == perUnit);
                long extra = Math.multiplyExact(perUnit, count);
                base = Math.addExact(base, extra);
                var choice = identity.option(text(group, "id"), text(option, "id"));
                // Uber doesn't always supply instance_id on selected items. Bind to the parent and group.
                String ref = option.hasNonNull("instance_id") ? text(option, "instance_id")
                        : PricingSnapshotHash.of(List.of(text(item, "instance_id"), choice));
                rememberTitle(option, "choice:" + ref, titles);
                result.add(new Selection(ref, "OPTION", choice, Long.toString(picks), extra));
            }
        }
        require(base == total);
        return result;
    }

    private static void checkBasePrice(JsonNode price, long quantity, long total) {
        // Loyalty adjustments cannot be assigned to a funding party from the cart alone.
        if (price.hasNonNull("base_non_loyalty_unit_price")) {
            require(Math.multiplyExact(money(price, "base_non_loyalty_unit_price"), quantity) == total);
        }
        if (price.hasNonNull("base_unit_price")) {
            require(Math.multiplyExact(money(price, "base_unit_price"), quantity) == total);
        }
    }

    private static long quantity(JsonNode item) {
        long value = integer(item.path("quantity"));
        require(value > 0 && value <= 999999);
        return value;
    }

    private static long money(JsonNode owner, String key) {
        var money = owner.path(key);
        require("TWD".equals(text(money, "currency_code")));
        return integer(money.path("amount"));
    }

    private static long integer(JsonNode node) {
        require(node.isIntegralNumber() && node.canConvertToLong() && node.longValue() >= 0);
        return node.longValue();
    }

    private static boolean empty(JsonNode node) {
        return node.isMissingNode() || node.isNull() || node.isArray() && node.isEmpty()
                || node.isString() && node.stringValue().isBlank();
    }

    static String text(JsonNode owner, String key) {
        var value = owner.path(key);
        require(value.isString() && !value.stringValue().isBlank());
        return value.stringValue();
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalStateException("Incomplete or inconsistent Uber order evidence");
        }
    }
}
