package ai.neargo.commerce.starter.http;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade;
import ai.neargo.commerce.api.fulfillment.*;
import ai.neargo.commerce.api.mall.*;
import ai.neargo.commerce.core.mall.MallOrderStatusMapper;

import tools.jackson.databind.node.ObjectNode;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/biz/stores/{storeNo}/mall")
public final class CommerceBuyerMallHttpController extends MallHttpSupport {
    private final MallFacade mall;
    private final MallQueryFacade queries;
    private final PaymentFacade payments;
    private final RefundFacade refunds;
    private final FoundationQueryFacade foundation;

    public CommerceBuyerMallHttpController(
            MallFacade mall,
            MallQueryFacade queries,
            PaymentFacade payments,
            RefundFacade refunds,
            MallHttpContextPort context,
            MallHttpEnvelopePort envelope) {
        this(mall, queries, payments, refunds, null, context, envelope);
    }

    /** {@code foundation}: optional; fills the plan-selection block of the K5 order view. */
    public CommerceBuyerMallHttpController(
            MallFacade mall,
            MallQueryFacade queries,
            PaymentFacade payments,
            RefundFacade refunds,
            FoundationQueryFacade foundation,
            MallHttpContextPort context,
            MallHttpEnvelopePort envelope) {
        super(context, envelope);
        this.mall = mall;
        this.queries = queries;
        this.payments = payments;
        this.refunds = refunds;
        this.foundation = foundation;
    }

    public record QuoteRequest(List<QuoteLine> lines, String currency) {}

    @PostMapping("/quotes")
    public Object quote(@PathVariable("storeNo") String store, @RequestBody String body) {
        return buyer(store, "commerce:mall:purchase", body, c -> {
            var d = json.read(body, QuoteRequest.class);
            var quote = mall.quote(c.actor(), new QuoteCommand(c.store(), d.lines(), d.currency()));
            // K5: whether money is due at all, and how long the plan in this quote lasts
            var view = (ObjectNode) json.view(quote);
            view.put("paymentRequired", quote.payable().minor() > 0);
            var days = periodDays(quote);
            if (days == null) view.putNull("periodDays");
            else view.put("periodDays", days);
            return envelope.success(view);
        });
    }

    /** Longest plan term in the quote (per-cycle days × cycles); null without a plan component. */
    static Integer periodDays(QuoteView quote) {
        return quote.components().stream()
                .filter(c -> c.kind() == ComponentKind.PLAN && c.cycleDays() > 0)
                .map(c -> Math.toIntExact((long) c.cycleDays() * Math.max(1, c.quantity())))
                .max(Integer::compare)
                .orElse(null);
    }

    public record UpgradeRequest(
            String targetPlanVersionNo,
            String operationNo,
            long expectedEntitlementVersion,
            String targetSkuVersionNo) {}

    @PostMapping("/upgrade-quotes")
    public Object upgrade(@PathVariable("storeNo") String store, @RequestBody String body) {
        return buyer(store, "commerce:mall:purchase", body, c -> {
            var d = json.read(body, UpgradeRequest.class);
            return ok(
                mall.quoteUpgrade(
                        c.actor(),
                        new UpgradeCommand(
                                c.store(),
                                d.targetPlanVersionNo(),
                                d.operationNo(),
                                d.expectedEntitlementVersion(),
                                d.targetSkuVersionNo())));
        });
    }

    /**
     * {@code requestNo}: the App's idempotency key (TW P0 K5); same meaning as {@code
     * idempotencyKey}, and a request naming it receives the K5 order view.
     */
    public record PlaceRequest(
            String quoteNo, String idempotencyKey, ShippingAddress shippingAddress, String requestNo) {
        public PlaceRequest(String quoteNo, String idempotencyKey, ShippingAddress shippingAddress) {
            this(quoteNo, idempotencyKey, shippingAddress, null);
        }
    }

    @PostMapping("/orders")
    public Object place(@PathVariable("storeNo") String store, @RequestBody String body) {
        return buyer(store, "commerce:mall:purchase", body, c -> {
            var d = json.read(body, PlaceRequest.class);
            if (d.requestNo() != null
                    && d.idempotencyKey() != null
                    && !d.requestNo().equals(d.idempotencyKey()))
                throw new MallException("INVALID_REQUEST");
            var order =
                    mall.placeOrder(
                            c.actor(),
                            new PlaceOrderCommand(
                                    d.quoteNo(),
                                    d.idempotencyKey() != null ? d.idempotencyKey() : d.requestNo(),
                                    Optional.ofNullable(d.shippingAddress()),
                                    c.store()));
            settleZero(c.actor(), order);
            return d.requestNo() == null ? ok(order) : ok(planOrder(c, order.orderNo()));
        });
    }

    /**
     * Nothing to collect: settle internally and fulfil right away (TW P0 S1b), the same order of
     * calls the entity-plan checkout uses. Any failure leaves the order where it stopped (unpaid or
     * paid-but-fulfilling); the recovery scheduler and the App's polling pick it up from there.
     */
    private void settleZero(ActorContext actor, OrderView order) {
        if (payments == null || order.payable() == null || order.payable().minor() != 0) return;
        try {
            payments.startPayment(
                    actor,
                    new StartPaymentCommand(order.store(), order.orderNo(), "INTERNAL", "ZERO", null));
            payments.refresh(new FulfillmentQuery(order.store().tenantNo(), order.orderNo()));
        } catch (RuntimeException deferred) {
            org.slf4j.LoggerFactory.getLogger(CommerceBuyerMallHttpController.class)
                    .warn("zero-value order {} left for recovery: {}", order.orderNo(), deferred.toString());
        }
    }

    /**
     * The App polls a 0-value order while it is unsettled or fulfilling. Production runs no recovery
     * worker yet (TW P0 O2), so each poll retries the internal settlement + fulfilment once, best
     * effort; paid orders are left to their payment callback. Returns whether a retry ran.
     */
    private boolean healZero(
            MallHttpContextPort.Buyer c, String orderNo, ai.neargo.commerce.api.mall.MallOrderDetailView.Summary summary) {
        if (payments == null || summary.order().payable() == null || summary.order().payable().minor() != 0) return false;
        String status;
        try { status = MallOrderStatusMapper.map(summary.paymentStatus(), summary.fulfillmentStatus()); }
        catch (MallException unknown) { return false; }
        if (!MallOrderStatusMapper.FULFILLING.equals(status) && !MallOrderStatusMapper.PENDING_PAYMENT.equals(status))
            return false;
        try {
            payments.refresh(new FulfillmentQuery(c.store().tenantNo(), orderNo));
        } catch (RuntimeException deferred) {
            org.slf4j.LoggerFactory.getLogger(CommerceBuyerMallHttpController.class)
                    .warn("zero-value order {} still pending on poll: {}", orderNo, deferred.toString());
        }
        return true;
    }

    /** K5 order view: one status over the payment/fulfillment axes, plus the store's plan state. */
    public record PlanOrderView(
            String orderNo,
            String status,
            String payment,
            String fulfillment,
            Money payable,
            PlanState subscription) {}

    public record PlanState(String status, boolean planConfirmed, String tier, Long periodEnd) {}

    private PlanOrderView planOrder(MallHttpContextPort.Buyer c, String orderNo) {
        var summary = queries.order(c.actor(), new OrderQuery(c.store(), orderNo)).summary();
        if (healZero(c, orderNo, summary))
            summary = queries.order(c.actor(), new OrderQuery(c.store(), orderNo)).summary();
        PlanState plan = null;
        if (foundation != null)
            try {
                var sub = foundation.subscription(c.actor(), c.store());
                plan = new PlanState(sub.status(), sub.planConfirmed(), sub.tier(), sub.periodEnd());
            } catch (RuntimeException unavailable) {
                // The order outcome stands on its own; the App re-reads the store context.
            }
        return new PlanOrderView(
                summary.order().orderNo(),
                MallOrderStatusMapper.map(summary.paymentStatus(), summary.fulfillmentStatus()),
                summary.paymentStatus(),
                summary.fulfillmentStatus(),
                summary.order().payable(),
                plan);
    }

    /** {@code orderNo}: the K5 polling form, returning that one order's K5 view. */
    @GetMapping("/orders")
    public Object orders(
            @PathVariable("storeNo") String store,
            @RequestParam(value = "afterOrderNo", required = false) String after,
            @RequestParam(value = "limit", defaultValue = "20") int limit,
            @RequestParam(value = "orderNo", required = false) String orderNo) {
        return buyer(store, "commerce:mall:read", null, c -> orderNo != null
                ? ok(planOrder(c, code(orderNo)))
                : ok(queries.orders(c.actor(), c.store(), after, limit)));
    }

    @GetMapping("/orders/{orderNo}")
    public Object order(
            @PathVariable("storeNo") String store, @PathVariable("orderNo") String order) {
        return buyer(store, "commerce:mall:read", null, c -> ok(queries.order(c.actor(), new OrderQuery(c.store(), code(order)))));
    }

    @GetMapping("/orders/{orderNo}/payments")
    public Object paymentStatus(
            @PathVariable("storeNo") String store, @PathVariable("orderNo") String order) {
        return buyer(store, "commerce:mall:read", null, c -> ok(
                queries.order(c.actor(), new OrderQuery(c.store(), code(order))).paymentAttempts()));
    }

    public record RefreshRequest() {}

    @PostMapping("/orders/{orderNo}/payments/refresh")
    public Object refresh(
            @PathVariable("storeNo") String store,
            @PathVariable("orderNo") String order,
            @RequestBody String body) {
        return buyer(store, "commerce:mall:read", body, c -> {
            json.read(body, RefreshRequest.class);
            var query = new OrderQuery(c.store(), code(order));
            queries.order(c.actor(), query);
            if (payments == null) throw new MallException("PAYMENT_UNAVAILABLE");
            payments.refresh(new FulfillmentQuery(c.store().tenantNo(), query.orderNo()));
            return ok(queries.order(c.actor(), query));
        });
    }

    public record CancelRequest(String operationNo, String reason) {}

    @PostMapping("/orders/{orderNo}/cancel")
    public Object cancel(
            @PathVariable("storeNo") String store,
            @PathVariable("orderNo") String order,
            @RequestBody String body) {
        return buyer(store, "commerce:mall:purchase", body, c -> {
            var d = json.read(body, CancelRequest.class);
            return ok(
                mall.cancelOrder(
                        c.actor(),
                        new CancelOrderCommand(
                                c.store(), code(order), d.operationNo(), d.reason())));
        });
    }

    public record PaymentRequest(String channel, String payMethod) {}

    @PostMapping("/orders/{orderNo}/payments")
    public Object pay(
            @PathVariable("storeNo") String store,
            @PathVariable("orderNo") String order,
            @RequestBody String body) {
        return buyer(store, "commerce:mall:purchase", body, c -> {
            var d = json.read(body, PaymentRequest.class);
            if (payments == null) throw new MallException("PAYMENT_UNAVAILABLE");
            return ok(
                    payments.startPayment(
                            c.actor(),
                            new StartPaymentCommand(
                                    c.store(),
                                    code(order),
                                    d.channel(),
                                    d.payMethod(),
                                    context.payerReference(d.channel(), d.payMethod()))));
        });
    }

    public record RefundPreviewRequest(
            String refundNo, List<String> sourcePeriodNos, HardwareRefund hardware) {}

    @PostMapping("/orders/{orderNo}/refund-previews")
    public Object refundPreview(
            @PathVariable("storeNo") String store,
            @PathVariable("orderNo") String order,
            @RequestBody String body) {
        return buyer(store, "commerce:mall:refund:request", body, c -> {
            var d = json.read(body, RefundPreviewRequest.class);
            if (refunds == null) throw new MallException("REFUND_UNAVAILABLE");
            return ok(
                    refunds.preview(
                            c.actor(),
                            new RefundPreviewCommand(
                                    c.store(),
                                    code(order),
                                    d.refundNo(),
                                    d.sourcePeriodNos() == null ? List.of() : d.sourcePeriodNos(),
                                    d.hardware())));
        });
    }

    public record RefundRequest(
            String refundNo,
            Money cashAmount,
            String reason,
            List<String> sourcePeriodNos,
            HardwareRefund hardware) {}

    @PostMapping("/orders/{orderNo}/refunds")
    public Object refund(
            @PathVariable("storeNo") String store,
            @PathVariable("orderNo") String order,
            @RequestBody String body) {
        return buyer(store, "commerce:mall:refund:request", body, c -> {
            var d = json.read(body, RefundRequest.class);
            if (refunds == null) throw new MallException("REFUND_UNAVAILABLE");
            return ok(
                    refunds.request(
                            c.actor(),
                            new RefundCommand(
                                    c.store(),
                                    code(order),
                                    d.refundNo(),
                                    d.cashAmount(),
                                    d.reason(),
                                    d.sourcePeriodNos(),
                                    d.hardware())));
        });
    }
}
