package ai.neargo.commerce.starter.http;

import ai.neargo.commerce.api.common.Money;

import org.springframework.web.bind.annotation.*;

import java.time.Instant;

/** Operator side of offline payment: profile, review, assisted orders, evidence and payouts. */
@RestController
public final class CommerceOfflineOpsHttpController extends MallHttpSupport {
    public CommerceOfflineOpsHttpController(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall, OpsApprovalGatePort approvals) {
        super(context, envelope, mall, approvals);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/recover")
    public Object recoverOriginal(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:order:read", body);
    }

    @GetMapping("/ops/biz-mall/offline/orders/{orderNo}/cash-receipts")
    public Object cashReceipts(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:order:read", null);
    }

    @GetMapping("/ops/biz-mall/offline/orders/{orderNo}/cash-refunds")
    public Object cashRefunds(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:order:read", null);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/cash-refunds")
    public Object requestCashRefund(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:refund:confirm", body);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/cash-refunds/{refundNo}/payout")
    public Object payoutCashRefund(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:refund:confirm", body);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/cash-refunds/{refundNo}/recover")
    public Object recoverCashRefund(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:refund:confirm", body);
    }

    @GetMapping("/ops/biz-mall/offline/profile")
    public Object profile() {
        return operator(TENANT, "commerce:collection:profile:read", null);
    }

    @PutMapping("/ops/biz-mall/offline/profile")
    public Object configure(@RequestBody(required = false) byte[] body) {
        return operator(TENANT, "commerce:collection:profile:write", body);
    }

    @GetMapping("/ops/biz-mall/offline/claims")
    public Object pending() {
        return operator(TENANT, "commerce:mall:offline:review", null);
    }

    @PostMapping("/ops/biz-mall/offline/quotes")
    public Object assistedQuote(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:assisted:purchase", body);
    }

    @PostMapping("/ops/biz-mall/offline/orders")
    public Object assistedPlace(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:assisted:purchase", body);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/instructions")
    public Object assistedIssue(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:assisted:purchase", body);
    }

    @GetMapping("/ops/biz-mall/offline/orders/{orderNo}/instructions")
    public Object opsInstructions(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:order:read", null);
    }

    @GetMapping("/ops/biz-mall/offline/orders/{orderNo}/claims")
    public Object opsClaims(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:order:read", null);
    }

    @GetMapping("/ops/biz-mall/offline/orders/{orderNo}/actions/{actionNo}")
    public Object action(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:order:read", null);
    }

    @GetMapping("/ops/biz-mall/offline/orders/{orderNo}/receipt-documentation")
    public Object documentation(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:order:read", null);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/receipt-documentation")
    public Object supplement(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:confirm", body);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/evidence")
    public Object opsReserve(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:evidence", body);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/evidence/content")
    public Object opsUpload(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:evidence", body);
    }

    @GetMapping("/ops/biz-mall/offline/orders/{orderNo}/evidence/url")
    public Object opsRead(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:offline:evidence", null);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/claims/{claimNo}/decline")
    public Object decline(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:review", body);
    }

    @GetMapping("/ops/biz-mall/offline/collectors")
    public Object collectors(@RequestParam("storeNo") String store) {
        return operator(store, "commerce:mall:offline:confirm", null);
    }

    public record ConfirmRequest(
            String actionNo,
            String claimNo,
            Money actualAmount,
            Instant actualPaidAt,
            String actualReceiver,
            String bankReference,
            String evidenceKey,
            boolean historical,
            String reason, String collectorNo, String collectionReference,Boolean testPayment) {}

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/confirmations")
    public Object confirm(@PathVariable("orderNo") String order, @RequestParam("storeNo") String store,
            @RequestBody String body) {
        var proposal = json.read(body, ConfirmRequest.class);
        var actor = context.operator("commerce:mall:offline:confirm");
        return approved(OpsApprovalGatePort.MALL_OFFLINE_CONFIRM, actor, store, "commerce:mall:offline:confirm",
                order, proposal.actionNo(), proposal, body);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/voids")
    public Object voidOrder(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:void", body);
    }

    @PostMapping("/ops/biz-mall/offline/orders/{orderNo}/refunds/{refundNo}/payouts")
    public Object payout(@RequestParam("storeNo") String store, @RequestBody(required = false) byte[] body) {
        return operator(store, "commerce:mall:offline:refund:confirm", body);
    }
}
