package ai.neargo.commerce.starter.http;

import org.springframework.web.bind.annotation.*;

/** What the store can buy. */
@RestController
@RequestMapping("/biz/stores/{storeNo}/mall")
public final class CommerceStorefrontHttpController extends MallHttpSupport {
    public CommerceStorefrontHttpController(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall) {
        super(context, envelope, mall);
    }

    @GetMapping("/products")
    public Object products(@PathVariable("storeNo") String store) {
        return buyer(store, "commerce:mall:browse", null);
    }
}
