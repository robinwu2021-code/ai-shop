package ai.neargo.shop.commerce.api.internal;

import ai.neargo.shop.commerce.dto.ChannelCatalogAuthorityContracts.Query;
import ai.neargo.shop.commerce.dto.ChannelCatalogAuthorityContracts.IdentityQuery;
import ai.neargo.shop.commerce.policy.ChannelCatalogAuthorityPolicy;
import ai.neargo.shop.commerce.service.ChannelCatalogAuthorityService;
import ai.neargo.shop.common.TokenFirstInternalEndpoint;
import ai.neargo.shop.spi.commerce.ChannelCatalogAuthorityInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * A trusted service can read original channel authority facts without credentials or write side
 * effects.
 */
@RestController
public class InternalChannelCatalogAuthorityController extends TokenFirstInternalEndpoint {
    private final ChannelCatalogAuthorityService source;

    public InternalChannelCatalogAuthorityController(
            ChannelCatalogAuthorityService source,
            @Value("${shop.services.internal-token:}") String token) {
        super(token);
        this.source = source;
    }

    @PostMapping(ChannelCatalogAuthorityInternalApi.RESOLVE_PATH)
    public ResponseEntity<?> resolve(
            @RequestBody(required = false) IdentityQuery request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            ChannelCatalogAuthorityPolicy.validateIdentityQuery(request);
            return source.resolve(request);
        });
    }

    @PostMapping(ChannelCatalogAuthorityInternalApi.CAPTURE_PATH)
    public ResponseEntity<?> capture(
            @RequestBody(required = false) Query request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(
                token,
                given,
                () -> {
                    ChannelCatalogAuthorityPolicy.validateQuery(request);
                    return source.capture(request);
                });
    }
}
