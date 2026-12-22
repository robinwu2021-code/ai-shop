package ai.neargo.shop.paybridge.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.paybridge.EntitlementServiceUseCoordinator;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.entitlement.EntitlementUseFactsPort;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.AssetKind;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.CancelUse;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.HoldView;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.State;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.UseDecision;
import ai.neargo.shop.trade.dto.ServiceOrderSnapshot;
import ai.neargo.shop.trade.dto.ServiceUseSubmit;
import ai.neargo.shop.trade.service.EntitlementServiceOrderService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** No core resource lock crosses a pay call. The same operation, original service day and decision survive retries. */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class EntitlementServiceUseCoordinatorImpl implements EntitlementServiceUseCoordinator {
    private final EntitlementServiceOrderService orders;
    private final EntitlementUsePort pay;
    private final EntitlementUseFactsPort facts;
    public EntitlementServiceUseCoordinatorImpl(EntitlementServiceOrderService orders,
                                               EntitlementUsePort pay, EntitlementUseFactsPort facts) {
        this.orders = orders; this.pay = pay; this.facts = facts;
    }
    @Override public HoldView submit(EntitlementContext ctx, String entity, String store, ServiceUseSubmit c) {
        var current = orders.requireMerchant(ctx, entity, store, c.serviceOrderNo());
        if (current.command() == null && List.of("CREATED", "PREVIEWED").contains(current.status())) {
            return view(current.operationNo(), State.WAIT_AUTH);
        }
        return advance(orders.stage(ctx, entity, store, c));
    }
    @Override public HoldView query(EntitlementContext ctx, String entity, String operation) {
        var order = orders.findOperation(ctx.tenantNo(), entity, operation);
        if (order == null) return view(operation, State.NOT_FOUND);
        if (order.command() == null && List.of("CREATED", "PREVIEWED").contains(order.status())) {
            return view(operation, State.WAIT_AUTH);
        }
        return pay.query(order.context(), entity, operation);
    }
    @Override public HoldView recover(EntitlementContext ctx, String entity, String operation) {
        var order = orders.findOperation(ctx.tenantNo(), entity, operation);
        return order == null ? view(operation, State.NOT_FOUND) : advance(order);
    }
    @Override public HoldView cancel(EntitlementContext ctx, String entity, String store, String no, String reason) {
        return advance(orders.cancel(ctx, entity, store, no, reason));
    }
    @Override public ServiceOrderRefund refund(EntitlementContext ctx, String entity, String store, String no) {
        var order = orders.refundOrder(ctx, entity, store, no);
        if (order.refundCommand() == null) {
            if (!"COMMITTED".equals(order.status()) || order.command().assetKind() != AssetKind.STORED_VALUE) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            var committed = facts.query(order.context(), entity, order.operationNo());
            order = orders.decideRefund(ctx, entity, store, no, committed);
        }
        return completeRefund(order);
    }

    @Override public ServiceOrderRefund recoverRefund(EntitlementContext ctx, String entity, String operation) {
        var order = orders.findOperation(ctx.tenantNo(), entity, operation);
        if (order == null || order.refundCommand() == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return completeRefund(order);
    }

    private ServiceOrderRefund completeRefund(ServiceOrderSnapshot order) {
        var reverse = order.refundCommand();
        if ("REFUND_PENDING".equals(order.refundStatus())) {
            var ctx = new EntitlementContext(order.context().tenantNo(), order.refundActorNo(), reverse.reverseNo(),
                    order.fact().orderSnapshotHash());
            var receipt = pay.reverse(ctx, reverse);
            if (!reverse.reverseNo().equals(receipt.operationNo())) throw BizException.of(ErrorCode.CONFLICT);
            if (receipt.status() == State.COMMITTED) {
                if (!reverse.usageNo().equals(receipt.usageNo())) throw BizException.of(ErrorCode.CONFLICT);
                order = orders.acknowledgeRefund(ctx, order.fact().entityNo(), order.serviceOrderNo(), reverse.reverseNo());
            }
        }
        return new ServiceOrderRefund(reverse.reverseNo(), order.refundStatus(), reverse.amountMinor());
    }

    private HoldView advance(ServiceOrderSnapshot order) {
        if (List.of("CREATED", "PREVIEWED", "AUTHORIZED").contains(order.status())) {
            return view(order.operationNo(), State.WAIT_AUTH);
        }
        try {
            if (List.of("CANCEL_DECIDED", "RELEASED").contains(order.status())) {
                var released = pay.release(order.context(), new CancelUse(order.operationNo(), order.fact().source(),
                        order.decision()));
                orders.acknowledge(order.context(), order.fact().entityNo(), released); return released;
            }
            if ("PENDING".equals(order.status())) {
                var held = pay.prepare(order.context(), order.command());
                if (held.status() != State.HELD && held.status() != State.COMMITTED) return processing(order);
                var fact = facts.query(order.context(), order.fact().entityNo(), order.operationNo());
                if (fact.operation().status() != State.HELD && fact.operation().status() != State.COMMITTED) {
                    return processing(order);
                }
                order = orders.accept(order.context(), order.fact().entityNo(), fact);
            }
            if ("COMMIT_DECIDED".equals(order.status())) {
                pay.commit(order.context(), new UseDecision(order.operationNo(), order.fact().source(),
                        order.decision()));
            }
            var result = pay.query(order.context(), order.fact().entityNo(), order.operationNo());
            if (result.status() != State.COMMITTED) return processing(order);
            orders.acknowledge(order.context(), order.fact().entityNo(), result); return result;
        } catch (BizException failure) {
            if ("PENDING".equals(order.status()) && definitive(failure)) {
                var stopped = orders.cancel(order.context(), order.fact().entityNo(), order.fact().storeNo(),
                        order.serviceOrderNo(), "PREPARE_REJECTED");
                return advance(stopped);
            }
            return processing(order);
        } catch (RuntimeException unknown) { return processing(order); }
    }
    private static boolean definitive(BizException failure) {
        return switch (failure.errorCode()) {
            case BAD_REQUEST, FORBIDDEN, NOT_FOUND, CONFLICT -> true;
            default -> false;
        };
    }
    private static HoldView processing(ServiceOrderSnapshot order) { return view(order.operationNo(), State.PROCESSING);
    }
    private static HoldView view(String no, State state) { return new HoldView(no, state, null, null, null); }
}
