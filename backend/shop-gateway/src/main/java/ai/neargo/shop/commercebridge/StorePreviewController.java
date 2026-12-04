package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.access.AccessDenied;
import ai.neargo.commerce.api.access.AccessStatus;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.shop.auth.AccountSessionVerifier;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.common.ApiResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

@RestController
@Profile("api")
@ConditionalOnProperty(name="shop.commerce.preview.enabled", havingValue="true")
final class StorePreviewController {
    private static final String BROWSE = "commerce:mall:browse";
    private final String store;
    private final ShopMallAuthority authority;
    private final ShopCommerceStoreAdapter stores;
    private final PlatstoreMallClient remote;

    @Autowired
    StorePreviewController(@Value("${shop.commerce.preview.store}") String store,
            @Value("${shop.commerce.preview.base-url}") String baseUrl,
            @Value("${shop.commerce.preview.signing-key}") String signingKey,
            AccountSessionVerifier buyers, BizIdentityResolver resolver, ShopCommerceStoreAdapter stores) {
        this(store, new ShopMallAuthority(buyers, buyers, resolver, stores, Clock.systemUTC()),
                stores, new PlatstoreMallClient(service -> Optional.of(baseUrl), signingKey));
        if (signingKey.isBlank() || baseUrl.isBlank()) throw new IllegalArgumentException("Preview service configuration is required");
    }

    StorePreviewController(String store, ShopMallAuthority authority, ShopCommerceStoreAdapter stores, PlatstoreMallClient remote) {
        if (!store.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("Invalid preview store number");
        this.store = store;
        this.authority = authority;
        this.stores = stores;
        this.remote = remote;
    }

    @GetMapping("/biz/stores/${shop.commerce.preview.store}/mall/products")
    public ResponseEntity<?> products() {
        var buyer = authority.buyer(store, BROWSE);
        var actor = buyer.actor();
        var caller = new PlatstoreMallClient.Caller(actor.principalNo(), "MERCHANT",
                stores.current(buyer.store()).merchantNo(), store, List.of(BROWSE),
                List.of(action("MALL_SESSION:", actor.accountSessionFingerprint()),
                        action("MALL_SUBJECT_KIND:", actor.rawIdentity().kind()),
                        action("MALL_SUBJECT_NO:", actor.rawIdentity().rawNo())));
        var path = "/biz/stores/" + store + "/mall/products";
        try {
            var reply = remote.send(caller, "GET", path, null, new byte[0]);
            var result = reply.json();
            // The downstream security filter may reject before the storefront writes its envelope.
            if (!result.has("code") && reply.status() >= 400 && reply.status() < 600) {
                var status = org.springframework.http.HttpStatus.resolve(reply.status());
                var message = status == null ? "CHECK_UNAVAILABLE" : status.name();
                return ResponseEntity.status(reply.status()).body(ApiResult.error(10000 + reply.status(), message));
            }
            if (!result.path("code").isIntegralNumber() || !result.path("code").canConvertToInt()
                    || !result.path("msg").isString() || !result.has("data"))
                throw new MallException("CHECK_UNAVAILABLE");
            if (result.path("code").asInt(-1) == 0) {
                var data = result.path("data");
                if (reply.status() != 200 || !store.equals(data.path("store").path("storeNo").asText())
                        || !"MAIN".equals(data.path("store").path("tenantNo").asText())
                        || !"PUBLISHED_SKU_SNAPSHOT".equals(data.path("previewMode").asText())
                        || !data.path("canProcure").isBoolean() || data.path("canProcure").asBoolean())
                    throw new MallException("CHECK_UNAVAILABLE");
            }
            return ResponseEntity.status(reply.status()).body(
                    new ApiResult<>(result.get("code").intValue(), result.get("msg").asText(), result.get("data")));
        } catch (MallException unavailable) {
            var failure = new ShopMallEnvelope().failure(unavailable.code());
            return ResponseEntity.status(failure.status()).body(failure.body());
        }
    }

    private static String action(String prefix, String value) {
        if (value == null || value.isBlank() || value.contains(",")) throw new AccessDenied(AccessStatus.FORBIDDEN);
        return prefix + value;
    }
}
