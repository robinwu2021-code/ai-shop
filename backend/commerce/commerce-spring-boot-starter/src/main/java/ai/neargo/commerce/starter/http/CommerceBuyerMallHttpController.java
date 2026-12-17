package ai.neargo.commerce.starter.http;

import org.springframework.web.bind.annotation.*;

/** Merchant purchases and orders. Checked here, executed by platstore under the same path. */
@RestController
@RequestMapping("/biz/stores/{storeNo}/mall")
public final class CommerceBuyerMallHttpController extends MallHttpSupport {
    public CommerceBuyerMallHttpController(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall) {
        super(context, envelope, mall);
    }

    @PostMapping("/quotes")
    public Object quote(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @PostMapping("/upgrade-quotes")
    public Object upgrade(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @PostMapping("/orders")
    public Object place(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @GetMapping("/orders")
    public Object orders(@PathVariable("storeNo") String store) {
        return buyer(store, "commerce:mall:read", null);
    }

    @GetMapping("/orders/{orderNo}")
    public Object order(@PathVariable("storeNo") String store) {
        return buyer(store, "commerce:mall:read", null);
    }

    @GetMapping("/orders/{orderNo}/payments")
    public Object paymentStatus(@PathVariable("storeNo") String store) {
        return buyer(store, "commerce:mall:read", null);
    }

    @PostMapping("/orders/{orderNo}/payments/refresh")
    public Object refresh(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:read", body);
    }

    @PostMapping("/orders/{orderNo}/cancel")
    public Object cancel(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @PostMapping("/orders/{orderNo}/payments")
    public Object pay(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:purchase", body);
    }

    @PostMapping("/orders/{orderNo}/refund-previews")
    public Object refundPreview(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:refund:request", body);
    }

    @PostMapping("/orders/{orderNo}/refunds")
    public Object refund(@PathVariable("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return buyer(store, "commerce:mall:refund:request", body);
    }
}
