package ai.neargo.shop.portal.internal;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.TokenFirstInternalEndpoint;
import ai.neargo.shop.spi.product.SpecValueCatalogInternalApi;
import ai.neargo.shop.spi.product.SpecValueCatalogQueryPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Original spec authority serves trusted services; token validation precedes body and identity validation. */
@RestController
public class InternalSpecValueCatalogEndpoint extends TokenFirstInternalEndpoint {
    private final SpecValueCatalogQueryPort catalog;
    private final Validator validator;

    public InternalSpecValueCatalogEndpoint(SpecValueCatalogQueryPort catalog,
            @Value("${shop.services.internal-token:}") String token, Validator validator) {
        super(token);
        this.catalog = catalog;
        this.validator = validator;
    }

    @PostMapping(SpecValueCatalogInternalApi.BATCH_PATH)
    public ResponseEntity<?> lookupBatch(@RequestBody(required=false) SpecValueCatalogInternalApi.BatchLookup request,
            @RequestHeader(value=InternalHttp.TOKEN_HEADER, required=false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            if (request == null || !validator.validate(request).isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
            SpecValueCatalogQueryPort.validateLookup(request.entityNo(), request.valueNos());
            return catalog.getValues(request.entityNo(), request.valueNos());
        });
    }
}
