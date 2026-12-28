package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.Identity;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.ObjectType;
import ai.neargo.shop.spi.commerce.ChannelResourceIdentityGateway.Parent;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.regex.Pattern;

/** Uber flattens each SKU into an item. Preserve the original publication and parents for order resolution. */
record UberMenuIdentity(String catalogHash, String offerRef, String skuRef, String menuRef, String categoryRef) {
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-]{1,128}");

    UberMenuIdentity {
        if (catalogHash == null || !HASH.matcher(catalogHash).matches()) {
            throw new IllegalArgumentException("Invalid Uber menu version");
        }
        for (var id : new String[] {offerRef, skuRef, menuRef, categoryRef}) {
            if (id == null || !ID.matcher(id).matches()) {
                throw new IllegalArgumentException("Invalid Uber menu identity");
            }
        }
    }

    static UberMenuIdentity read(ObjectMapper json, String externalData) {
        if (externalData == null || externalData.isBlank() || externalData.length() > 1024) {
            throw new IllegalArgumentException("Missing or oversized Uber item metadata");
        }
        try {
            var value = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(externalData);
            return new UberMenuIdentity(value.path("catalogHash").stringValue(), value.path("offerRef").stringValue(),
                    value.path("skuRef").stringValue(), value.path("menuRef").stringValue(),
                    value.path("categoryRef").stringValue());
        } catch (JacksonException malformed) {
            throw new IllegalArgumentException("Invalid Uber item metadata", malformed);
        }
    }

    Identity offer() {
        return new Identity(offerRef,
                List.of(new Parent(ObjectType.MENU, menuRef), new Parent(ObjectType.CATEGORY, categoryRef)));
    }

    Identity sku() {
        return new Identity(skuRef, List.of(new Parent(ObjectType.OFFER, offerRef)));
    }

    Identity option(String groupRef, String choiceRef) {
        return new Identity(choiceRef,
                List.of(new Parent(ObjectType.OFFER, offerRef), new Parent(ObjectType.OPTION_GROUP, groupRef)));
    }
}
