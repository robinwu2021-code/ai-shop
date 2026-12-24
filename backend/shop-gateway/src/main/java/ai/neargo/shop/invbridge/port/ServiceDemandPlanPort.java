package ai.neargo.shop.invbridge.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanInternalApi.Change;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanInternalApi.Reference;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanInternalApi.Reserve;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanInternalApi.Reverse;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanInternalApi.Withdraw;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.Scope;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 远程形态的精确需求计划（§2.32）：服务 {@code POST /demand-plans/{action}}，请求体与内部接口
 * {@code InventoryDemandPlanInternalApi} 相同。幂等在服务（按 operationRef），这里不另存。
 */
@Service
@ConditionalOnInventoryService
public class ServiceDemandPlanPort implements InventoryDemandPlanPort {

    private final ServiceExactCalls calls;

    public ServiceDemandPlanPort(ServiceExactCalls calls) {
        this.calls = calls;
    }

    @Override
    public WithdrawalReceipt withdraw(Plan plan, String operationRef, int lifecycleVersion) {
        return calls.call(entity(plan == null ? null : plan.scope()), WithdrawalReceipt.class,
                s -> s.demandPlan("withdraw", new Withdraw(plan, operationRef, lifecycleVersion)));
    }

    @Override
    public Receipt reserve(Plan plan, long ttlSeconds, int lifecycleVersion) {
        String entityNo = entity(plan == null ? null : plan.scope());
        return calls.callAt(entityNo, plan.branches().stream().map(Branch::storeNo).toList(), Receipt.class,
                s -> s.demandPlan("reserve", new Reserve(plan, ttlSeconds, lifecycleVersion)));
    }

    @Override
    public Receipt query(Scope scope) {
        return send(scope, "query", new Reference(scope));
    }

    @Override
    public Receipt acceptUnpaid(Scope scope) {
        return send(scope, "accept-unpaid", new Reference(scope));
    }

    @Override
    public Receipt allocatePaid(Scope scope) {
        return send(scope, "allocate-paid", new Reference(scope));
    }

    @Override
    public Receipt issue(Scope scope, String operationRef, String planHash, String phase, List<Target> quantities) {
        return send(scope, "issue-delta", new Change(scope, operationRef, planHash, phase, quantities));
    }

    @Override
    public Receipt issueTo(Scope scope, String operationRef, String planHash, String phase, List<Target> targets) {
        return send(scope, "issue", new Change(scope, operationRef, planHash, phase, targets));
    }

    @Override
    public Receipt releaseTo(Scope scope, String operationRef, String planHash, List<Target> targets) {
        return send(scope, "release", new Change(scope, operationRef, planHash, "RELEASE", targets));
    }

    @Override
    public Receipt supplement(Scope scope, String operationRef, String planHash, List<Target> quantities) {
        return send(scope, "supplement", new Change(scope, operationRef, planHash, null, quantities));
    }

    @Override
    public Receipt reverse(Scope scope, String operationRef, String originalOperationRef, String planHash) {
        return send(scope, "reverse", new Reverse(scope, operationRef, originalOperationRef, planHash));
    }

    private Receipt send(Scope scope, String action, Object body) {
        return calls.call(entity(scope), Receipt.class, s -> s.demandPlan(action, body));
    }

    /** 与内嵌同：只认主租户 */
    private static String entity(Scope scope) {
        if (scope == null || !"MAIN".equals(scope.tenantNo())) throw BizException.of(ErrorCode.BAD_REQUEST);
        return scope.entityNo();
    }
}
