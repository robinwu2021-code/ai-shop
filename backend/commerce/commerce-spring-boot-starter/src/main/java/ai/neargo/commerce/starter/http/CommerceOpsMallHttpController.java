package ai.neargo.commerce.starter.http;

import ai.neargo.commerce.api.common.Money;

import org.springframework.web.bind.annotation.*;

/** Operator view of store orders, shipments and refunds. */
@RestController
@RequestMapping("/ops/biz-mall/orders")
public final class CommerceOpsMallHttpController extends MallHttpSupport {
    public CommerceOpsMallHttpController(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall, OpsApprovalGatePort approvals) {
        super(context, envelope, mall, approvals);
    }

    @GetMapping
    public Object orders(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:order:read", null);
    }

    @GetMapping("/{orderNo}")
    public Object order(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:order:read", null);
    }

    @PostMapping("/{orderNo}/recover")
    public Object recover(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:order:read", body);
    }

    @PostMapping("/{orderNo}/shipments")
    public Object ship(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:shipment:write", body);
    }

    @PostMapping("/{orderNo}/refunds/{refundNo}/review-quotes")
    public Object review(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:refund:review", body);
    }

    public record ApproveRequest(
            String approvalDigest,
            String reviewQuoteNo,
            Money cashAmount,
            Money restoreCredit,
            String reviewEvidence) {}

    /** The proposal under approval is this exact record, so a change of its fields invalidates pending approvals. */
    @PostMapping("/{orderNo}/refunds/{refundNo}/approve")
    public Object approve(@PathVariable("orderNo") String order, @PathVariable("refundNo") String refund,
            @RequestParam("storeNo") String store, @RequestBody String body) {
        var proposal = json.read(body, ApproveRequest.class);
        var actor = context.operator("commerce:refund:review");
        return approved(OpsApprovalGatePort.MALL_REFUND_APPROVE, actor, store, "commerce:refund:review",
                order, code(refund), proposal, body);
    }

    @PostMapping("/{orderNo}/refunds/{refundNo}/reject")
    public Object reject(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:refund:review", body);
    }
}
