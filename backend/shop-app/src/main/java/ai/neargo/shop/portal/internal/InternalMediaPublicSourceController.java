package ai.neargo.shop.portal.internal;

import ai.neargo.shop.common.TokenFirstInternalEndpoint;
import ai.neargo.shop.spi.media.MediaPublicSourceFacts;
import ai.neargo.shop.spi.media.MediaPublicSourceInternalApi;
import ai.neargo.shop.spi.media.MediaPublicSourcePort;
import ai.neargo.shop.spi.media.MediaPublicSourcePort.Request;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * A trusted service can request original scoped facts, never set public URLs, image dimensions or
 * private media access.
 */
@RestController
public class InternalMediaPublicSourceController extends TokenFirstInternalEndpoint {
    private final MediaPublicSourcePort source;

    public InternalMediaPublicSourceController(
            MediaPublicSourcePort source, @Value("${shop.services.internal-token:}") String token) {
        super(token);
        this.source = source;
    }

    @PostMapping(MediaPublicSourceInternalApi.CAPTURE_PATH)
    public ResponseEntity<?> capture(
            @RequestBody(required = false) Request request,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(
                token,
                given,
                () -> {
                    MediaPublicSourceFacts.validateRequest(request);
                    return source.capture(request);
                });
    }
}
