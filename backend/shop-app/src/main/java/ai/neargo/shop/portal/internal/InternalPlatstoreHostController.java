package ai.neargo.shop.portal.internal;

import ai.neargo.commerce.api.catalog.BusinessEndDraft;
import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.offline.OfflinePurchaseFacade.ProfileCommand;
import ai.neargo.commerce.api.port.*;
import ai.neargo.commerce.core.fulfillment.FulfillmentRepository;
import ai.neargo.commerce.core.spi.CommerceUnitOfWork;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.Task;
import ai.neargo.svc.guard.SignedContextHolder;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Objects;

import javax.sql.DataSource;

/**
 * Explicit service-to-service operations; the signed method, path and payload are verified before
 * dispatch.
 */
@RestController
@Profile({"api", "ops"})
@ConditionalOnProperty(name = "shop.commerce.mall.host-signing-key")
final class InternalPlatstoreHostController {
    private final StoreDirectoryPort stores;
    private final OfflineCollectionPort collection;
    private final BusinessEndReadinessPort deployments;
    private final CommerceUnitOfWork uow;
    private final FulfillmentRepository orders;
    private final PlatformPaymentPort payments;
    private final HardwareInventoryPort inventory;
    private final PrivateEvidencePort evidence;
    private final PaidStoreActivationPort paidStore;
    private final JdbcPlatformEndGrantStore grants;
    private final JsonMapper json = JsonMapper.builder().build();

    InternalPlatstoreHostController(
            StoreDirectoryPort stores,
            OfflineCollectionPort collection,
            PlatformPaymentPort payments,
            HardwareInventoryPort inventory,
            PrivateEvidencePort evidence,
            PaidStoreActivationPort paidStore,
            @Qualifier("platformDataSource") DataSource platform,
            CommerceIdGenerator ids,
            BusinessEndReadinessPort deployments,
            CommerceUnitOfWork uow,
            FulfillmentRepository orders) {
        this.deployments = deployments;
        this.uow = uow;
        this.orders = orders;
        this.stores = stores;
        this.collection = collection;
        this.payments = payments;
        this.inventory = inventory;
        this.evidence = evidence;
        this.paidStore = paidStore;
        this.grants = new JdbcPlatformEndGrantStore(platform, ids);
    }

    record ImageBytes(String contentType, byte[] bytes) {}

    @PostMapping("/internal/platstore/host/{port}/{method}")
    ResponseEntity<?> invoke(
            @PathVariable String port, @PathVariable String method, @RequestBody JsonNode args) {
        var caller =
                SignedContextHolder.current().orElseThrow(InternalPlatstoreHostController::denied);
        if (!"SERVICE".equals(caller.realm())
                || !"platstore".equals(caller.operator())
                || !caller.hasPoint("platstore:host:" + port + ":" + method)) throw denied();
        String operation = port + "/" + method;
        if (!args.isArray() || args.size() != arity(operation))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var first = args.path(0);
        // All resources belong to the host tenant. Orders carry it directly or on the original
        // payment.
        if (first.has("tenantNo") && !"MAIN".equals(first.path("tenantNo").asString()))
            throw denied();
        if (first.has("entityNo")
                && caller.merchantNo() != null
                && !caller.merchantNo().equals(first.path("entityNo").asString())) throw denied();
        JsonNode owner =
                first.has("original") && !first.has("tenantNo") ? first.path("original") : first;
        var orderNo = owner.path("orderNo").asString(null);
        if (owner.has("store") && owner.path("store").isObject()) owner = owner.path("store");
        String tenant = owner.isString() ? owner.asString() : owner.path("tenantNo").asString("");
        if (!"MAIN".equals(tenant)) throw denied();
        if (owner.has("storeNo")
                && caller.storeNo() != null
                && !caller.storeNo().equals(owner.path("storeNo").asString())) throw denied();
        String scopedStore =
                owner.has("storeNo") ? owner.path("storeNo").asString() : caller.storeNo();
        if (operation.equals("collection/receipts")) orderNo = text(args, 1);
        if (operation.equals("paid-store/activate")) {
            if (caller.merchantNo() != null && !caller.merchantNo().equals(text(args, 1)))
                throw denied();
            orderNo = text(args, 2);
        }
        if (scopedStore != null && orderNo != null) {
            String order = orderNo;
            var expected = new StoreRef(tenant, scopedStore);
            boolean bound =
                    uow.required(
                            () ->
                                    orders.locate(tenant, order)
                                            .filter(location -> expected.equals(location.store()))
                                            .isPresent());
            if (!bound) throw denied();
        }
        Object result =
                switch (operation) {
                    case "deployment/verified" ->
                            deployments.verified(
                                    tenant, read(args.path(1), BusinessEndDraft.class));
                    case "store/find" -> stores.find(read(first, StoreRef.class)).orElse(null);
                    case "collection/terms" ->
                            collection.terms(tenant, text(args, 1), text(args, 2)).orElse(null);
                    case "collection/profile" ->
                            collection.profile(tenant, text(args, 1), text(args, 2)).orElse(null);
                    case "collection/configure" ->
                            collection.configure(
                                    tenant,
                                    text(args, 1),
                                    read(args.path(2), ProfileCommand.class));
                    case "collection/collectors" ->
                            collection.collectors(read(first, StoreRef.class));
                    case "collection/receipts" -> collection.receipts(tenant, text(args, 1));
                    case "collection/confirm" ->
                            collection.confirm(
                                    read(first, OfflineCollectionPort.ManualPayment.class));
                    case "collection/reconcile" -> {
                        collection.reconcile(
                                read(first, OfflineCollectionPort.Reconciliation.class));
                        yield null;
                    }
                    case "collection/payout" -> {
                        collection.payout(read(first, OfflineCollectionPort.RefundPayout.class));
                        yield null;
                    }
                    case "payment/create" ->
                            payments.create(read(first, PaymentIntentCommand.class));
                    case "payment/query" -> payments.query(read(first, PaymentQuery.class));
                    case "payment/close" -> payments.close(read(first, PaymentQuery.class));
                    case "payment/refund" ->
                            payments.refund(read(first, PaymentRefundCommand.class));
                    case "payment/queryRefund" ->
                            payments.queryRefund(read(first, PaymentRefundQuery.class));
                    case "inventory/reserve" ->
                            inventory.reserve(read(first, InventoryCommand.class));
                    case "inventory/query" -> inventory.query(read(first, InventoryQuery.class));
                    case "inventory/release" ->
                            inventory.release(read(first, InventoryQuery.class));
                    case "inventory/ship" -> inventory.ship(read(first, InventoryCommand.class));
                    case "paid-store/activate" -> {
                        paidStore.activate(
                                read(first, StoreRef.class),
                                text(args, 1),
                                text(args, 2),
                                args.get(3).asLong(),
                                args.get(4).asLong());
                        yield null;
                    }
                    case "grant/grantStates" -> grants.grantStates(read(first, StoreRef.class));
                    case "grant/activated" ->
                            grants.activated(read(first, StoreRef.class), text(args, 1));
                    case "grant/legacyServiceSegments" ->
                            grants.legacyServiceSegments(read(first, StoreRef.class));
                    case "grant/applyAll" -> {
                        var store = read(first, StoreRef.class);
                        var tasks = read(args.path(1), Task[].class);
                        for (var task : tasks) {
                            var change = task.change();
                            if (!store.storeNo().equals(change.store())
                                    || change.segments().stream()
                                            .anyMatch(
                                                    s ->
                                                            !Objects.equals(
                                                                    s.entitlementCode(),
                                                                    change.code()))) throw denied();
                        }
                        grants.applyAll(store, List.of(tasks));
                        yield null;
                    }
                    case "evidence/stored" ->
                            evidence.stored(
                                    read(first, PrivateEvidencePort.Scope.class), text(args, 1));
                    case "evidence/signedRead" ->
                            evidence.signedRead(
                                    read(first, PrivateEvidencePort.Scope.class), text(args, 1));
                    case "evidence/store" -> {
                        var image = read(args.path(2), ImageBytes.class);
                        if (image.bytes() == null
                                || image.bytes().length == 0
                                || image.bytes().length > 10 * 1024 * 1024)
                            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                        evidence.store(
                                read(first, PrivateEvidencePort.Scope.class),
                                text(args, 1),
                                new PrivateEvidencePort.Upload(
                                        () -> new ByteArrayInputStream(image.bytes()),
                                        image.bytes().length,
                                        image.contentType()));
                        yield null;
                    }
                    default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                };
        return result == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(result);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> invalid(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).build();
    }

    // Internal transport consumers must receive a failure status for a failed side effect.
    @ExceptionHandler(Exception.class)
    ResponseEntity<?> failed(Exception failure) {
        org.slf4j.LoggerFactory.getLogger(getClass())
                .warn("Platstore host operation failed: {}", failure.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    private static int arity(String operation) {
        return switch (operation) {
            case "store/find",
                            "collection/collectors",
                            "collection/confirm",
                            "collection/reconcile",
                            "collection/payout",
                            "payment/create",
                            "payment/query",
                            "payment/close",
                            "payment/refund",
                            "payment/queryRefund",
                            "inventory/reserve",
                            "inventory/query",
                            "inventory/release",
                            "inventory/ship",
                            "grant/grantStates",
                            "grant/legacyServiceSegments" ->
                    1;
            case "deployment/verified",
                            "collection/receipts",
                            "grant/activated",
                            "grant/applyAll",
                            "evidence/stored",
                            "evidence/signedRead" ->
                    2;
            case "collection/terms",
                            "collection/profile",
                            "collection/configure",
                            "evidence/store" ->
                    3;
            case "paid-store/activate" -> 5;
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        };
    }

    private <T> T read(JsonNode node, Class<T> type) {
        return json.treeToValue(node, type);
    }

    private static String text(JsonNode args, int index) {
        return args.required(index).asString();
    }

    private static ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
