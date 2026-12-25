package ai.neargo.shop.portal.internal;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.TokenFirstInternalEndpoint;
import ai.neargo.shop.spi.user.StoreCardInternalApi;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;
import jakarta.validation.Validator;
import ai.neargo.shop.spi.user.StoreCardFacts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Original store-card authority serves trusted services; token validation precedes body and identity validation. */
@RestController
public class InternalStoreCardEndpoint extends TokenFirstInternalEndpoint {
    private final StoreCardQueryPort catalog;
    private final Validator validator;

    public InternalStoreCardEndpoint(StoreCardQueryPort catalog,
            @Value("${shop.services.internal-token:}") String token, Validator validator) {
        super(token);
        this.catalog = catalog;
        this.validator = validator;
    }

    @PostMapping(StoreCardInternalApi.BATCH_PATH)
    public ResponseEntity<?> lookupBatch(@RequestBody(required=false) StoreCardInternalApi.BatchLookup request,
            @RequestHeader(value=InternalHttp.TOKEN_HEADER, required=false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> {
            if (request == null || !validator.validate(request).isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
            StoreCardQueryPort.validateLookup(request.storeNos());
            var cards = catalog.cards(request.storeNos());
            StoreCardFacts.response(cards, request.storeNos());
            return request.storeNos().stream().filter(cards::containsKey)
                    .map(cards::get).map(StoreCardInternalApi.CardReceipt::from).toList();
        });
    }
}
