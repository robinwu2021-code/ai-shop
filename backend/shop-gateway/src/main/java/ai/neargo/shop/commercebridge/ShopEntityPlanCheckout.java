package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.common.AsyncStatus;
import ai.neargo.commerce.api.common.Money;
import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.fulfillment.FulfillmentResult;
import ai.neargo.commerce.api.mall.*;
import ai.neargo.commerce.api.offline.OfflinePurchaseFacade;
import ai.neargo.commerce.api.port.PaymentIntentCommand;
import ai.neargo.commerce.api.port.PaymentOutcome;
import ai.neargo.commerce.starter.http.MallHttpContextPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.plan.EntityPlanCheckout;
import ai.neargo.shop.merchant.plan.EntityPlanOfflineRecords;
import ai.neargo.shop.merchant.plan.EntityPlanPurchaseService.*;

import java.util.*;

final class ShopEntityPlanCheckout implements EntityPlanCheckout {
    private record StoredReceipt(String operatorNo, long acceptedAt, OfflinePurchaseFacade.ReviewCommand review) {}

    private final MallHttpContextPort authority;
    private final EntityPlanMall mall;
    private final ShopEntityPlanOfflineRecords records;

    ShopEntityPlanCheckout(MallHttpContextPort authority, EntityPlanMall mall) {
        this.authority = authority;
        this.mall = mall;
        this.records = new ShopEntityPlanOfflineRecords(mall);
    }

    public EntityPlanOfflineRecords offlineRecords() { return records; }

    public CatalogBinding resolve(String skuVersionNo, String tier, Money price, int days, long at) {
        var offer = mall.query("offer", Map.of("skuVersionNo", skuVersionNo, "tier", tier, "currency", price.currency(),
                "priceMinor", price.minor(), "days", days, "at", at), CatalogBinding.class);
        if (offer == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return offer;
    }

    private ActorContext actor(boolean assisted, String store) {
        return assisted ? authority.operator("commerce:mall:assisted:purchase")
                : authority.buyer(store, "commerce:mall:purchase").actor();
    }

    public Quote quote(Actor creator, Actor buyer, Offer offer) {
        var current = actor(creator.operator(), buyer.storeNo());
        if (!creator.userNo().equals(current.rawIdentity().rawNo())) throw new MallException("FORBIDDEN");
        var command = new QuoteCommand(new StoreRef("MAIN", buyer.storeNo()),
                List.of(new QuoteLine(offer.catalog().skuVersionNo(), 1)), offer.price().currency());
        var quoted = mall.run(buyer.entityNo(), buyer.storeNo(), current, "quote", Map.of("quote", command), QuoteView.class);
        if (!offer.price().equals(quoted.payable()) || quoted.credit().minor() != 0)
            throw new MallException("ENTITY_PLAN_PRICE_MISMATCH");
        var order = mall.query("order", Map.of("quoteNo", quoted.quoteNo()), EntityPlanMall.Order.class);
        if (order == null || !buyer.entityNo().equals(order.entityNo()) || !buyer.storeNo().equals(order.storeNo())
                || !"QUOTE".equals(order.stage())) throw new MallException("CHECK_UNAVAILABLE");
        return new Quote(quoted.quoteNo(), order.orderNo(), true);
    }

    public PaymentIntentCommand issue(Quote quote, String storeNo, boolean assisted, boolean interactive) {
        var order = mall.order(quote.orderNo());
        if (!quote.quoteNo().equals(order.quoteNo()) || !storeNo.equals(order.storeNo()))
            throw new IllegalStateException("ENTITY_PLAN_ORDER_CONFLICT");
        if (!"ORDERED".equals(order.stage())) {
            if (!interactive) throw new IllegalStateException("ENTITY_PLAN_PLACEMENT_PENDING");
            var place = new PlaceOrderCommand(quote.quoteNo(), "entity-plan-" + quote.orderNo(), Optional.empty(),
                    new StoreRef("MAIN", storeNo));
            var placed = mall.run(order.entityNo(), storeNo, actor(assisted, storeNo), "place",
                    Map.of("orderNo", quote.orderNo(), "place", place), ai.neargo.commerce.api.mall.OrderView.class);
            if (!quote.orderNo().equals(placed.orderNo())) throw new IllegalStateException("ENTITY_PLAN_ORDER_CONFLICT");
        }
        if (order.paymentIssued()) return order.payment();
        var result = mall.run(order, "prepare", Map.of(), PaymentOutcome.class);
        if (result.status() != AsyncStatus.PENDING) throw new IllegalStateException("PAYMENT_ISSUANCE_UNKNOWN");
        var payment = mall.order(quote.orderNo()).payment();
        if (payment == null) throw new IllegalStateException("PAYMENT_ISSUANCE_UNKNOWN");
        return payment;
    }

    public boolean discardUnplaced(Quote quote, boolean expiredOnly) {
        return mall.run(mall.order(quote.orderNo()), "discard",
                Map.of("quoteNo", quote.quoteNo(), "expiredOnly", expiredOnly), Boolean.class);
    }

    public Optional<Receipt> confirmedReceipt(String no, String paymentNo) {
        return Optional.ofNullable(mall.query("receipt", Map.of("orderNo", no, "paymentNo", paymentNo), StoredReceipt.class))
                .map(r -> new Receipt(r.operatorNo(), r.acceptedAt(), new Confirm(r.review().actionNo(), null,
                        r.review().actualAmount(), r.review().actualPaidAt(), r.review().bankReference(),
                        r.review().evidenceKey(), r.review().reason())));
    }

    public void refreshPayment(String no) {
        mall.run(mall.order(no), "refresh", Map.of(), FulfillmentResult.class);
    }

    public List<RefundedPlan> refundedPlans(String after, String orderNo, int limit) {
        var body = new HashMap<String, Object>();
        body.put("after", after);
        body.put("orderNo", orderNo);
        body.put("limit", limit);
        return List.of(mall.query("refunded", body, RefundedPlan[].class));
    }

    public boolean reversalDelivered(RefundedPlan refund) {
        return mall.query("reversal-delivered", Map.of("storeNo", refund.storeNo(), "refundNo", refund.refundNo()), Boolean.class);
    }

    public void acknowledgeReversal(RefundedPlan refund, String result) {
        mall.run(mall.order(refund.orderNo()), "ack-reversal", Map.of("refundNo", refund.refundNo(), "outcome", result), Boolean.class);
    }

    public boolean fulfill(String no) {
        return mall.run(mall.order(no), "fulfill", Map.of(), Boolean.class);
    }
}
