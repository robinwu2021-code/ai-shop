package ai.neargo.commerce.starter.http;

import org.springframework.web.bind.annotation.*;

/** Operator view and grants of a store subscription. */
@RestController
@RequestMapping("/ops/stores/{storeNo}/subscription")
public final class CommerceSourceHttpController extends MallHttpSupport {
    public CommerceSourceHttpController(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall) {
        super(context, envelope, mall);
    }

    @GetMapping
    public Object read(@PathVariable("storeNo") String store) {
        return operator(store, "commerce:subscription:read", null);
    }

    @PostMapping("/grants")
    public Object grant(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:subscription:grant", body);
    }

    @PostMapping("/sources/{sourceNo}/revoke")
    public Object revoke(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:subscription:revoke", body);
    }
}
