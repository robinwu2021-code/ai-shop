package ai.neargo.commerce.starter.http;

import org.springframework.web.bind.annotation.*;

/** Merchant side of offline payment: quote, instructions, evidence and claims. */
@RestController
public final class CommerceOfflineBuyerHttpController extends MallHttpSupport {
    public CommerceOfflineBuyerHttpController(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall) {
        super(context, envelope, mall);
    }

    @GetMapping("/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/cash-refunds")
    public Object cashRefunds(@PathVariable("storeNo") String store) {
        return buyer(store, "commerce:mall:read", null);
    }

    @PostMapping("/biz/stores/{storeNo}/mall/offline/quotes")
    public Object quote(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @PostMapping("/biz/stores/{storeNo}/mall/offline/upgrade-quotes")
    public Object upgrade(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @PostMapping("/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions")
    public Object issue(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @GetMapping("/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions")
    public Object instructions(@PathVariable("storeNo") String store) {
        return buyer(store, "commerce:mall:read", null);
    }

    @PostMapping("/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence")
    public Object reserve(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @PostMapping("/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/content")
    public Object uploadBuyer(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @GetMapping("/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/url")
    public Object readBuyer(@PathVariable("storeNo") String store) {
        return buyer(store, "commerce:mall:read", null);
    }

    @PostMapping("/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims")
    public Object claim(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @GetMapping("/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims")
    public Object claims(@PathVariable("storeNo") String store) {
        return buyer(store, "commerce:mall:read", null);
    }
}
