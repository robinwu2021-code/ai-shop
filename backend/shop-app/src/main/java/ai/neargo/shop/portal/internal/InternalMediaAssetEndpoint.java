package ai.neargo.shop.portal.internal;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.TokenFirstInternalEndpoint;
import ai.neargo.shop.spi.media.MediaAssetInternalApi;
import ai.neargo.shop.spi.media.MediaAssetQueryPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Original media authority serves trusted services; token validation precedes body and identity validation. */
@RestController
public class InternalMediaAssetEndpoint extends TokenFirstInternalEndpoint {
    private final MediaAssetQueryPort catalog;
    private final Validator validator;

    public InternalMediaAssetEndpoint(MediaAssetQueryPort catalog,
            @Value("${shop.services.internal-token:}") String token, Validator validator) {
        super(token);
        this.catalog = catalog;
        this.validator = validator;
    }

    @PostMapping(MediaAssetInternalApi.BATCH_PATH)
    public ResponseEntity<?> lookupBatch(@RequestBody(required=false) MediaAssetInternalApi.BatchLookup request,
            @RequestHeader(value=InternalHttp.TOKEN_HEADER, required=false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            if (request == null || !validator.validate(request).isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
            MediaAssetQueryPort.validateLookup(request.entityNo(), request.storeNo(), request.assetKeys());
            return catalog.getAssets(request.entityNo(), request.storeNo(), request.assetKeys());
        });
    }
}
