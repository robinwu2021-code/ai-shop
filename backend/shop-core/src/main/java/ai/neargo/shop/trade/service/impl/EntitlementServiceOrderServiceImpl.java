package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;


import static ai.neargo.shop.trade.entitlement.EntitlementServiceSnapshotPolicy.hash;
import static ai.neargo.shop.trade.entitlement.EntitlementServiceSnapshotPolicy.operationNo;
import static ai.neargo.shop.trade.entitlement.EntitlementServiceSnapshotPolicy.snapshot;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.entitlement.DecisionRef;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.entitlement.EntitlementOrderEvents.UseDecided;
import ai.neargo.shop.spi.entitlement.EntitlementOrderEvents.UsePrepared;
import ai.neargo.shop.spi.entitlement.EntitlementUseFactsPort.UseFact;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.HoldView;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.State;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.UseCommand;
import ai.neargo.shop.spi.entitlement.EntitlementUseSourcePort.UseSourceFact;
import ai.neargo.shop.spi.entitlement.SourceRef;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.user.UserScopeFactsPort;
import ai.neargo.shop.trade.dto.ServiceOrderSnapshot;
import ai.neargo.shop.trade.dto.ServiceUseSubmit;
import ai.neargo.shop.trade.entitlement.entity.OrdEntAuthorization;
import ai.neargo.shop.trade.entitlement.entity.OrdEntServiceOrder;
import ai.neargo.shop.trade.mapper.EntitlementServiceOrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.EntitlementAuthorizationMapper;
import ai.neargo.shop.trade.service.EntitlementServiceOrderService;
import ai.neargo.shop.trade.service.EntitlementSourceDecisionService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** A performed service and its consent are core facts. Resource preparation and consumption stay in pay. */
@Service
public class EntitlementServiceOrderServiceImpl implements EntitlementServiceOrderService {

    private final EntitlementServiceOrderMapper orders;
    private final EntitlementAuthorizationMapper authorizations;
    private final MerchantScopeFactsPort merchants;
    private final StoreDirectoryPort stores;
    private final UserScopeFactsPort users;
    private final EntitlementSourceDecisionService decisions;
    private final OutboxEventBus events;
    private final ObjectMapper json;
    public EntitlementServiceOrderServiceImpl(EntitlementServiceOrderMapper orders,
            EntitlementAuthorizationMapper authorizations, MerchantScopeFactsPort merchants, StoreDirectoryPort stores,
            UserScopeFactsPort users, EntitlementSourceDecisionService decisions, OutboxEventBus events,
            ObjectMapper json) {
        this.orders = orders; this.authorizations = authorizations; this.merchants = merchants; this.stores = stores;
        this.users = users; this.decisions = decisions; this.events = events; this.json = json;
    }
    @Override public ServiceOrderSnapshot requireMerchant(EntitlementContext ctx, String entity,
                                                           String store, String no) {
        var row = require(ctx.tenantNo(), no); merchant(row, ctx, entity, store); return snapshot(row, json);
    }
    @Override public ServiceOrderSnapshot requireMerchant(EntitlementContext ctx, String entity, String no) {
        var row = require(ctx.tenantNo(), no); merchant(row, ctx, entity, row.getStoreNo()); return snapshot(row, json);
    }
    @Override public List<ServiceOrderSnapshot> pending(String tenant, String user, int size) {
        if (size < 1 || size > 50) badRequest();
        var rows = orders.selectList(Wrappers.<OrdEntServiceOrder>lambdaQuery()
                .eq(OrdEntServiceOrder::getTenantNo, tenant).eq(OrdEntServiceOrder::getUserNo, user)
                .and(q -> q.in(OrdEntServiceOrder::getStatus, "PENDING", OrdEntServiceOrder.COMMIT_DECIDED, OrdEntServiceOrder.CANCEL_DECIDED)
                        .or(x -> x.in(OrdEntServiceOrder::getStatus, "PREVIEWED", "AUTHORIZED")
                                .gt(OrdEntServiceOrder::getPreviewExpiresAt, now())
                                .gt(OrdEntServiceOrder::getDeadline, now())))
                .orderByDesc(OrdEntServiceOrder::getCreatedAt, OrdEntServiceOrder::getServiceOrderNo)
                .last("LIMIT " + size));
        return rows.stream().map(row -> snapshot(row, json)).toList();
    }
    @Override public ServiceOrderSnapshot mine(String tenant, String user, String no) {
        var row = require(tenant, no);
        if (!row.getUserNo().equals(user)) notFound();
        return snapshot(row, json);
    }
    @Override public ServiceOrderSnapshot findOperation(String tenant, String entity, String operation) {
        var row = orders.findOperation(tenant, operation);
        return row == null || !entity.equals(row.getEntityNo()) ? null : snapshot(row, json);
    }
    @Override public UseSourceFact source(EntitlementContext ctx, SourceRef source) {
        var row = require(ctx.tenantNo(), source.sourceNo()); var view = snapshot(row, json);
        if (!source.equals(view.fact().source())) conflict();
        var store = stores.cards(List.of(row.getStoreNo())).get(row.getStoreNo());
        if (users.findActive(ctx.tenantNo(), row.getUserNo()).isEmpty()
                || !merchants.entityActive(ctx.tenantNo(), row.getEntityNo()) || store == null || !store.active()
                || !row.getEntityNo().equals(store.entityNo())) notFound();
        return view.fact();
    }
    @Override @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public ServiceOrderSnapshot stage(EntitlementContext ctx, String entity, String store, ServiceUseSubmit c) {
        var row = lock(ctx.tenantNo(), c.serviceOrderNo()); merchant(row, ctx, entity, store);
        var view = snapshot(row, json); var binding = view.preview();
        if (binding == null || !binding.ref().equals(c.previewRef())
                || binding.assetRevision() != c.expectedAssetRevision()) conflict();
        if (view.command() != null) {
            if (c.authorizationRef() != null && !c.authorizationRef().equals(view.command().authorizationRef())) {
                conflict();
            }
            return view;
        }
        if (!"AUTHORIZED".equals(row.getStatus())
                || !now().isBefore(row.getDeadline())) conflict();
        var auth = DataScopeContext.executeWithoutScope(() -> authorizations.selectOne(
                Wrappers.<OrdEntAuthorization>lambdaQuery()
                .eq(OrdEntAuthorization::getTenantNo, ctx.tenantNo())
                .eq(OrdEntAuthorization::getOrderNo, row.getServiceOrderNo())
                .eq(OrdEntAuthorization::getQuoteRef, c.previewRef()).last("FOR UPDATE")));
        if (auth == null || !"AUTHORIZED".equals(auth.getStatus()) || auth.getAuthorizationNo() == null
                || (c.authorizationRef() != null && !c.authorizationRef().equals(auth.getAuthorizationNo()))
                || !row.getUserNo().equals(auth.getUserNo()) || !entity.equals(auth.getEntityNo())
                || !store.equals(auth.getStoreNo())
                || !view.fact().orderSnapshotHash().equals(auth.getOrderSnapshotHash())
                || !binding.digest().equals(auth.getSelectionDigest())
                || !view.fact().source().equals(json.readValue(auth.getSourceSnapshot(), SourceRef.class))
                || !view.fact().currency().equals(auth.getCurrency()) || auth.getAmountMinor() != 0
                || !now().isBefore(auth.getExpiresAt())) conflict();
        if (amount(view.fact()) != 0) conflict();
        var use = new UseCommand(row.getOperationNo(), view.fact().source(), row.getUserNo(), entity, store,
                view.fact().currency(), binding.kind(), binding.instanceNo(), null, binding.serviceDay(),
                units(view.fact()), null,
                view.fact().items(), auth.getAuthorizationNo(), null,
                c.expectedAssetRevision(), c.previewRef(), null);
        var original = new EntitlementContext(ctx.tenantNo(), ctx.actorNo(), row.getOperationNo(),
                hash(json.writeValueAsString(use)));
        row.setContextSnapshot(json.writeValueAsString(original)); row.setCommandSnapshot(json.writeValueAsString(use));
        row.setStatus("PENDING"); update(row, ctx.actorNo());
        events.publish(new UsePrepared(ctx.tenantNo(), entity, row.getOperationNo()));
        return snapshot(row, json);
    }
    @Override @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public ServiceOrderSnapshot accept(EntitlementContext ctx, String entity, UseFact fact) {
        var known = orders.findOperation(ctx.tenantNo(), fact.operation().operationNo());
        if (known == null || !entity.equals(known.getEntityNo())) notFound();
        var row = lock(ctx.tenantNo(), known.getServiceOrderNo()); var view = snapshot(row, json);
        if (view.command() == null || !view.command().equals(fact.command())
                || !view.fact().orderSnapshotHash().equals(fact.orderSnapshotHash())
                || !Set.of(State.HELD, State.COMMITTED).contains(fact.operation().status())) conflict();
        if (fact.rule() == null || !"MERCHANT".equals(fact.rule().funder())
                || !Set.of("SERVICE_UNITS", "GIFT").contains(fact.rule().benefitMode())
                || !view.command().assetKind().name().equals(fact.rule().kind())) conflict();
        if (Set.of(OrdEntServiceOrder.COMMIT_DECIDED, "COMMITTED").contains(row.getStatus())) return view;
        if (!"PENDING".equals(row.getStatus())) conflict();
        decide(row, view, true, null); return snapshot(row, json);
    }
    @Override @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public ServiceOrderSnapshot cancel(EntitlementContext ctx, String entity, String store, String no, String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 100) badRequest();
        var row = lock(ctx.tenantNo(), no); merchant(row, ctx, entity, store); var view = snapshot(row, json);
        if (Set.of(OrdEntServiceOrder.CANCEL_DECIDED, "RELEASED").contains(row.getStatus())) return view;
        if (!Set.of("CREATED", "PREVIEWED", "AUTHORIZED", "PENDING").contains(row.getStatus())) conflict();
        decide(row, view, false, reason); return snapshot(row, json);
    }
    @Override @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public void acknowledge(EntitlementContext ctx, String entity, HoldView result) {
        var known = orders.findOperation(ctx.tenantNo(), result.operationNo());
        if (known == null || !entity.equals(known.getEntityNo())) notFound();
        var row = lock(ctx.tenantNo(), known.getServiceOrderNo());
        String expected = result.status() == State.COMMITTED ? OrdEntServiceOrder.COMMIT_DECIDED
                : result.status() == State.RELEASED ? OrdEntServiceOrder.CANCEL_DECIDED : null;
        if (expected == null || row.getStatus().equals(result.status().name())) return;
        if (!expected.equals(row.getStatus())) conflict();
        row.setStatus(result.status().name()); update(row, ctx.actorNo());
    }

    private void decide(OrdEntServiceOrder row, ServiceOrderSnapshot view, boolean commit, String reason) {
        var decision = decisions.record(row.getTenantNo(), view.fact().source(), "USE",
                commit ? DecisionRef.DecisionType.USE_COMMIT : DecisionRef.DecisionType.USE_CANCEL,
                view.command() == null ? null : view.command().authorizationRef(), null, row.getUserNo(),
                row.getEntityNo(), row.getStoreNo(), view.fact().currency(), amount(view.fact()), row.getSourceHash(),
                Instant.now());
        row.setDecisionSnapshot(json.writeValueAsString(decision));
        row.setStatus(commit ? OrdEntServiceOrder.COMMIT_DECIDED : OrdEntServiceOrder.CANCEL_DECIDED); row.setCancellationReason(reason);
        update(row, row.getOperatorNo());
        events.publish(new UseDecided(row.getTenantNo(), row.getEntityNo(), row.getOperationNo()));
    }
    private void merchant(OrdEntServiceOrder row, EntitlementContext ctx, String entity, String store) {
        if (!entity.equals(row.getEntityNo()) || !store.equals(row.getStoreNo())
                || !ctx.actorNo().equals(row.getOperatorNo())) notFound();
    }
    private OrdEntServiceOrder require(String tenant, String no) {
        var row = orders.find(tenant, no); if (row == null) notFound(); return row;
    }
    private OrdEntServiceOrder lock(String tenant, String no) {
        var row = orders.lock(tenant, no); if (row == null) notFound(); return row;
    }
    private void update(OrdEntServiceOrder row, String actor) {
        row.setUpdatedBy(actor); row.setUpdatedAt(now()); if (orders.updateById(row) != 1) conflict();
    }
    public static long amount(UseSourceFact fact) {
        long sum = 0; for (var item : fact.items()) sum = Math.addExact(sum, item.amountMinor()); return sum;
    }
    public static int units(UseSourceFact fact) {
        int sum = 0; for (var item : fact.items()) sum = Math.addExact(sum, item.quantity()); return sum;
    }
    private static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
    private static void badRequest() { throw BizException.of(ErrorCode.BAD_REQUEST); }
    private static void conflict() { throw BizException.of(ErrorCode.CONFLICT); }
    private static void notFound() { throw BizException.of(ErrorCode.NOT_FOUND); }
}
