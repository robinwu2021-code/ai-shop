package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.ActorContext;
import ai.neargo.commerce.api.mall.StorefrontView;
import ai.neargo.commerce.api.mall.StorefrontFacade;
import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.common.SubjectKind;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.mall.reporting.PurchaseOrderQueryPort;
import ai.neargo.commerce.api.port.MallStoreWriter;
import ai.neargo.commerce.api.port.MallStoreWriter.Provider;
import ai.neargo.commerce.starter.http.MallHttpDispatchPort;
import ai.neargo.shop.commercebridge.port.MallCashHandoff;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.json.JsonMapper;

final class MallProviderRouter implements MallHttpDispatchPort, MallCashHandoff {
    private final MallRoutingProperties settings;
    private final MallStoreWriter writers;
    private final ShopMallAuthority authority;
    private final ShopCommerceStoreAdapter stores;
    private final PlatstoreMallClient remote;
    private final PurchaseOrderQueryPort orders;
    private final EntityPlanMallRoute entity;
    private final JsonMapper json = JsonMapper.builder().build();

    MallProviderRouter(MallRoutingProperties settings, MallStoreWriter writers, ShopMallAuthority authority,
                       ShopCommerceStoreAdapter stores, PlatstoreMallClient remote, PurchaseOrderQueryPort orders, EntityPlanMallRoute entity) {
        this.settings = settings;
        this.writers = writers;
        this.authority = authority;
        this.stores = stores;
        this.remote = remote;
        this.orders = orders;
        this.entity = entity;
    }

    @Override public Object dispatch(Call call, Supplier<Object> embedded) {
        var actor = call.actor();
        var store = call.store();
        boolean operator = actor.subjectKind() == SubjectKind.OPERATOR;
        if (operator && !authority.authorize(actor, store, call.capability()).allowed())
            throw new MallException("FORBIDDEN");
        var req = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
        var owner = writers.resolve(store, settings.initial(store.storeNo()));
        if (owner.provider() == Provider.EMBEDDED) {
            return "GET".equals(req.getMethod()) ? embedded.get()
                    : writers.execute(store, Provider.EMBEDDED, owner.epoch(), embedded);
        }
        var caller = caller(call, owner.epoch());
        var path = req.getRequestURI().substring(req.getContextPath().length());
        if (req.getQueryString() != null) path += "?" + req.getQueryString();
        var body = call.body() instanceof byte[] bytes ? bytes : call.body() instanceof String string
                ? string.getBytes(StandardCharsets.UTF_8) : new byte[0];
        var reply = remote.send(caller, req.getMethod(), path, req.getContentType(), body);
        if (!reply.json().has("code")) throw new MallException("CHECK_UNAVAILABLE");
        return ResponseEntity.status(reply.status()).body(reply.json());
    }

    StorefrontView catalog(
            ActorContext actor, StoreRef store,
            StorefrontFacade embedded) {
        var owner = writers.resolve(store, settings.initial(store.storeNo()));
        if (owner.provider() == Provider.EMBEDDED) return embedded.catalog(actor,store);
        var identity = caller(new Call(actor,store,"commerce:mall:browse",null,false,null),owner.epoch());
        var response = remote.send(identity,"GET","/biz/stores/" + UriUtils.encodePathSegment(store.storeNo(),StandardCharsets.UTF_8)
                + "/mall/products",null,new byte[0]);
        if (response.status() != 200 || response.json().path("code").asInt(-1) != 0) throw new MallException("CHECK_UNAVAILABLE");
        return json.treeToValue(response.json().required("data"), StorefrontView.class);
    }

    private PlatstoreMallClient.Caller caller(Call call,long epoch) {
        var actor = call.actor();
        var store = call.store();
        boolean operator = actor.subjectKind() == SubjectKind.OPERATOR;
        var points = new ArrayList<>(List.of(call.capability()));
        // The storefront independently reports browse and purchase permissions.
        // Nested domain checks may require a second permission (e.g. reading the order for shipment).
        if (actor.subjectKind() == SubjectKind.ACCOUNT) {
            for (String extra : List.of("commerce:mall:browse","commerce:mall:purchase","commerce:mall:read")) {
                if (!points.contains(extra) && authority.authorize(actor,store,extra).allowed()) points.add(extra);
            }
        } else if (!points.contains("commerce:mall:order:read")
                && authority.authorize(actor,store,"commerce:mall:order:read").allowed()) {
            points.add("commerce:mall:order:read");
        }
        var actions = new ArrayList<>(List.of("MALL_WRITER_EPOCH_" + epoch,
                action("MALL_SESSION:", actor.accountSessionFingerprint()),
                action("MALL_SUBJECT_KIND:", actor.rawIdentity().kind()),
                action("MALL_SUBJECT_NO:", actor.rawIdentity().rawNo())));
        if (call.approvalChecked()) actions.add("MALL_APPROVAL_CHECKED");
        if (call.approvalNo() != null) actions.add(action("MALL_APPROVAL:", call.approvalNo()));
        return new PlatstoreMallClient.Caller(actor.principalNo(), operator ? "OPERATOR" : "MERCHANT",
                (operator ? stores.financialOwner(store).orElseThrow(() -> new MallException("NOT_FOUND"))
                        : stores.current(store).merchantNo()), store.storeNo(), points, actions);
    }

    static String action(String prefix, String value) {
        if (value == null || value.isBlank() || value.contains(",")) throw new MallException("FORBIDDEN");
        return prefix + value;
    }

    @Override public boolean deliver(String tenant, String order, String payment, String refund, BooleanSupplier embedded) {
        var matches = orders.findByOrderNos(tenant, List.of(order));
        EntityPlanMallRoute.Scope scope;
        if (matches.isEmpty()) {
            if (refund==null) return false;
            var purchase=entity.find(tenant,order);
            if (purchase.isEmpty()) return embedded.getAsBoolean(); // Cash-only entity purchases predate mall orders.
            scope=purchase.get();
        } else {
            if (matches.size()!=1) return false;
            var row=matches.getFirst();
            scope=new EntityPlanMallRoute.Scope(row.entityNo(),row.storeNo());
        }
        var store = new StoreRef(tenant,scope.store());
        var owner = writers.resolve(store, settings.initial(store.storeNo()));
        if (owner.provider() == Provider.EMBEDDED)
            return writers.execute(store, Provider.EMBEDDED, owner.epoch(), embedded::getAsBoolean);
        String operation = refund == null ? "payment-result" : "refund-result";
        var caller = new PlatstoreMallClient.Caller("ai-shop", "SERVICE", scope.entity(), store.storeNo(),
                List.of("platstore:recovery:" + operation), List.of("MALL_WRITER_EPOCH_" + owner.epoch()));
        String path = "/internal/platform-mall/v1/stores/" + UriUtils.encodePathSegment(store.storeNo(), StandardCharsets.UTF_8)
                + "/orders/" + UriUtils.encodePathSegment(order, StandardCharsets.UTF_8) + "/" + operation;
        var body = refund == null ? Map.of("paymentNo",payment) : Map.of("paymentNo",payment,"refundNo",refund);
        var reply = remote.send(caller, "POST", path, "application/json", json.writeValueAsBytes(body));
        return reply.status() == 200 && reply.json().path("acknowledged").isBoolean()
                && reply.json().path("acknowledged").asBoolean();
    }
}
