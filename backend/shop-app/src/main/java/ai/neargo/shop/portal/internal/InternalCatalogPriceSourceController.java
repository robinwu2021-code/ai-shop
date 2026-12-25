package ai.neargo.shop.portal.internal;

import ai.neargo.shop.common.TokenFirstInternalEndpoint;
import ai.neargo.shop.spi.product.CatalogPriceSourceFacts;
import ai.neargo.shop.spi.product.CatalogPriceSourceInternalApi;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.MarketScope;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.Request;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * A trusted service can request original scoped facts, never set another currency, tax rate or
 * price.
 */
@RestController
public class InternalCatalogPriceSourceController extends TokenFirstInternalEndpoint {
    private final CatalogPriceSourcePort source;

    public InternalCatalogPriceSourceController(
            CatalogPriceSourcePort source,
            @Value("${shop.services.internal-token:}") String token) {
        super(token);
        this.source = source;
    }

    @PostMapping(CatalogPriceSourceInternalApi.SCOPE_PATH)
    public ResponseEntity<?> scope(
            @RequestBody(required = false) MarketScope request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(
                token,
                given,
                () -> {
                    CatalogPriceSourceFacts.validateMarketScope(request);
                    return source.scope(request);
                });
    }

    @PostMapping(CatalogPriceSourceInternalApi.MARKET_PATH)
    public ResponseEntity<?> market(
            @RequestBody(required = false) MarketScope request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(
                token,
                given,
                () -> {
                    CatalogPriceSourceFacts.validateMarketScope(request);
                    return source.market(request);
                });
    }

    @PostMapping(CatalogPriceSourceInternalApi.CAPTURE_PATH)
    public ResponseEntity<?> capture(
            @RequestBody(required = false) Request request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(
                token,
                given,
                () -> {
                    CatalogPriceSourceFacts.validateRequest(request);
                    return source.capture(request);
                });
    }
}
