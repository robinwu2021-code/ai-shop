package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.AssetKind;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.UseCommand;
import ai.neargo.shop.spi.entitlement.SourceRef;
import ai.neargo.shop.trade.dto.AuthorizationCommand;
import ai.neargo.shop.trade.dto.OrderCouponSelection;
import ai.neargo.shop.trade.entitlement.EntitlementServiceSnapshotPolicy;
import ai.neargo.shop.trade.entitlement.entity.OrdEntAuthorization;
import ai.neargo.shop.trade.mapper.TradeMappers.EntitlementAuthorizationMapper;
import ai.neargo.shop.trade.service.EntitlementAuthorizationService;
import ai.neargo.shop.trade.service.EntitlementOrderQuoteService;
import ai.neargo.shop.trade.service.EntitlementOrderUseService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Core owns the original checkout selection and atomically binds consent to its durable usage command. */
@Service
public class EntitlementOrderQuoteServiceImpl implements EntitlementOrderQuoteService {
    private final EntitlementAuthorizationMapper intents;
    private final EntitlementAuthorizationService authorizations;
    private final EntitlementOrderUseService uses;
    private final ObjectMapper json;
    public EntitlementOrderQuoteServiceImpl(EntitlementAuthorizationMapper intents, EntitlementAuthorizationService authorizations,
            EntitlementOrderUseService uses, ObjectMapper json) {
        this.intents = intents;
        this.authorizations = authorizations; this.uses = uses; this.json = json;
    }
    @Override public OrderCouponSelection selection(String tenant, String user, String order, String quote) {
        return DataScopeContext.executeWithoutScope(() -> {
            var row = row(tenant, user, order, quote);
            if (row == null || row.getOrderUseSnapshot() == null) return null;
            var selected = json.readValue(row.getOrderUseSnapshot(), OrderCouponSelection.class);
            if (!order.equals(selected.orderNo()) || !user.equals(selected.source().userNo())
                    || !tenant.equals(selected.source().tenantNo()) || !quote.equals(selected.quote().quoteRef())
                    || !selected.source().source().equals(readSource(row))
                    || !selected.source().orderSnapshotHash().equals(row.getOrderSnapshotHash())) conflict();
            return selected;
        });
    }
    @Override @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER)
    public Prepared authorizeAndStage(EntitlementContext ctx, String order, AuthorizationCommand c) {
        var authorization = authorizations.confirm(ctx.tenantNo(), ctx.actorNo(), order, c);
        var selection = selection(ctx.tenantNo(), ctx.actorNo(), order, c.quoteRef());
        if (selection == null) conflict();
        var source = selection.source(); var quote = selection.quote();
        String operation = "CU" + EntitlementServiceSnapshotPolicy.hash(quote.quoteRef()).substring(0, 60);
        var command = new UseCommand(operation, source.source(), source.userNo(), source.entityNo(), source.storeNo(),
                source.currency(), AssetKind.ORDER_COUPON, selection.instanceNo(), null, null, 1, quote.discountMinor(),
                source.items(), authorization.authorizationRef(), null, 0, null, quote.quoteRef());
        var original = new EntitlementContext(ctx.tenantNo(), ctx.actorNo(), operation,
                EntitlementServiceSnapshotPolicy.hash(json.writeValueAsString(command)));
        return new Prepared(authorization, uses.stage(original, command));
    }
    private SourceRef readSource(OrdEntAuthorization row) {
        return json.readValue(row.getSourceSnapshot(), SourceRef.class);
    }
    private OrdEntAuthorization row(String tenant, String user, String order, String quote) {
        return intents.selectOne(Wrappers.<OrdEntAuthorization>lambdaQuery().eq(OrdEntAuthorization::getTenantNo, tenant)
                .eq(OrdEntAuthorization::getUserNo, user).eq(OrdEntAuthorization::getOrderNo, order)
                .eq(OrdEntAuthorization::getQuoteRef, quote));
    }
    private static void conflict() { throw BizException.of(ErrorCode.CONFLICT); }
}
