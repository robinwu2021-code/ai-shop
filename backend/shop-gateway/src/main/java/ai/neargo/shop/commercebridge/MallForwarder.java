package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.common.StoreStatus;
import ai.neargo.commerce.api.common.SubjectKind;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.mall.StorefrontView;
import ai.neargo.commerce.starter.http.MallHttpDispatchPort;

import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Sends an authorized mall request to platstore under the same path, with the caller's verified identity. */
final class MallForwarder implements MallHttpDispatchPort {
    private static final String TENANT = "_TENANT";

    private final ShopMallAuthority authority;
    private final ShopCommerceStoreAdapter stores;
    private final PlatstoreMallClient client;
    private final PlatstoreStores malls;
    private final JsonMapper json = JsonMapper.builder().build();

    MallForwarder(ShopMallAuthority authority, ShopCommerceStoreAdapter stores, PlatstoreMallClient client,
            PlatstoreStores malls) {
        this.authority = authority;
        this.stores = stores;
        this.client = client;
        this.malls = malls;
    }

    @Override public ResponseEntity<Object> dispatch(Call call) {
        if (call.store() != null && call.actor().subjectKind() == SubjectKind.OPERATOR
                && !authority.authorize(call.actor(), call.store(), call.capability()).allowed())
            throw new MallException("FORBIDDEN");
        var request = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
        var path = request.getRequestURI().substring(request.getContextPath().length());
        if (request.getQueryString() != null) path += "?" + request.getQueryString();
        var reply = client.send(caller(call), request.getMethod(), path, request.getContentType(),
                call.body() == null ? new byte[0] : call.body());
        if (!reply.json().has("code")) throw new MallException("CHECK_UNAVAILABLE");
        return ResponseEntity.status(reply.status()).body(reply.json());
    }

    StorefrontView storefront(ActorContext actor, StoreRef store) {
        var reply = client.send(caller(new Call(actor, store, "commerce:mall:browse", null, false, null)), "GET",
                "/biz/stores/" + PlatstoreCalls.segment(store.storeNo()) + "/mall/products", null, new byte[0],
                Duration.ofSeconds(8));
        if (reply.status() != 200 || reply.json().path("code").asInt(-1) != 0) throw new MallException("CHECK_UNAVAILABLE");
        return json.treeToValue(reply.json().required("data"), StorefrontView.class);
    }

    private PlatstoreMallClient.Caller caller(Call call) {
        var actor = call.actor();
        var store = call.store();
        boolean operator = actor.subjectKind() == SubjectKind.OPERATOR;
        var points = new ArrayList<>(List.of(call.capability()));
        // The storefront reports browse and purchase permissions separately, and a shipment or refund also reads its order.
        if (store != null && !TENANT.equals(store.storeNo()))
            for (String extra : operator ? List.of("commerce:mall:order:read")
                    : List.of("commerce:mall:browse", "commerce:mall:purchase", "commerce:mall:read"))
                if (!points.contains(extra) && authority.authorize(actor, store, extra).allowed()) points.add(extra);
        var actions = identity(actor);
        if (call.approvalChecked()) actions.add("MALL_APPROVAL_CHECKED");
        if (call.approvalNo() != null) actions.add(action("MALL_APPROVAL:", call.approvalNo()));
        String entity = null;
        if (store != null && !TENANT.equals(store.storeNo())) {
            if (operator) {
                entity = stores.financialOwner(store).orElseThrow(() -> new MallException("NOT_FOUND"));
            } else {
                var current = stores.current(store);
                // The mall is the only page a store that is not open yet can reach, so a call lost at creation is made up here.
                if (current.status() == StoreStatus.SETUP) malls.created(store.storeNo());
                entity = current.merchantNo();
            }
        }
        return new PlatstoreMallClient.Caller(actor.principalNo(), operator ? "OPERATOR" : "MERCHANT", entity,
                store == null ? null : store.storeNo(), points, actions);
    }

    static ArrayList<String> identity(ActorContext actor) {
        return new ArrayList<>(List.of(action("MALL_SESSION:", actor.accountSessionFingerprint()),
                action("MALL_SUBJECT_KIND:", actor.rawIdentity().kind()),
                action("MALL_SUBJECT_NO:", actor.rawIdentity().rawNo())));
    }

    private static String action(String prefix, String value) {
        if (value == null || value.isBlank() || value.contains(",")) throw new MallException("FORBIDDEN");
        return prefix + value;
    }
}
